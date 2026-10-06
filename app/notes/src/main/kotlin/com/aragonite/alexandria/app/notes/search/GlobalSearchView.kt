package com.aragonite.alexandria.app.notes.search

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.text.Editable
import android.text.SpannableString
import android.text.Spanned
import android.text.TextWatcher
import android.text.style.StyleSpan
import android.view.Gravity
import android.view.View
import android.widget.*
import com.aragonite.alexandria.app.notes.EinkUiStyle
import com.aragonite.alexandria.app.notes.LibrarySurfaceStyle
import com.aragonite.alexandria.app.notes.R
import com.aragonite.alexandria.core.format.search.SearchDoc
import com.aragonite.alexandria.core.format.search.SearchDocKind
import com.aragonite.alexandria.core.reader.ReaderCollections
import kotlinx.coroutines.*

/**
 * Full-screen Global Search over the Library (C2c): notebooks, pages, books and book annotations
 * from the local index. Explicit More instead of infinite scroll, and results never reorder
 * under the reader: index changes while it is open only offer Refresh.
 */
internal class GlobalSearchView(
    context: Context,
    private val indexer: suspend () -> SearchIndexer,
    private val tags: suspend () -> List<ReaderCollections.Tag>,
    private val onOpen: (SearchDoc) -> Unit,
    private val onClose: () -> Unit,
    private val onShowOnShelf: (GlobalSearchLogic.ShelfMatches) -> Unit = {},
) : LinearLayout(context) {
    /** The folder the dialog was opened in ("" = root), offered as "In: This Folder"; null = none. */
    private var presetFolder: String? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var filters = GlobalSearchLogic.Filters()
    private var tagNames = emptyMap<String, String>()
    private var generation = 0L
    private var cursor: String? = null
    private var debounce: Job? = null
    private var popup: PopupWindow? = null
    private val gap = LibrarySurfaceStyle.px(context, R.dimen.library_surface_gap)
    private val inset = LibrarySurfaceStyle.px(context, R.dimen.library_surface_inset)

    private fun button(label: String, primary: Boolean = false, action: () -> Unit) = Button(context).apply {
        text = label; LibrarySurfaceStyle.action(this, primary = primary); setOnClickListener { action() }
    }
    private val field = EditText(context).apply {
        tag = "globalSearchQuery"; setSingleLine(true); hint = context.getString(R.string.search_everywhere_hint)
        contentDescription = hint; filters = arrayOf(android.text.InputFilter.LengthFilter(256))
        LibrarySurfaceStyle.input(this, search = true)
    }
    private val kind = button("") { kindMenu() }.apply { tag = "globalSearchKind" }
    private val tagChoice = button("") { tagMenu() }.apply { tag = "globalSearchTag" }
    private val inChoice = button("") { inMenu() }.apply { tag = "globalSearchIn" }
    private val sourceChoice = button("") { sourceMenu() }.apply { tag = "globalSearchSource" }
    private val showOnShelf = button(context.getString(R.string.search_show_on_shelf)) { showOnShelf() }.apply { tag = "globalSearchShowOnShelf"; visibility = GONE }
    private val starred = button(context.getString(R.string.search_starred_only)) {
        filters = filters.copy(starred = !filters.starred); paintFilters(); search(0)
    }.apply { tag = "globalSearchStarred" }
    private val status = TextView(context).apply { tag = "globalSearchStatus"; EinkUiStyle.text(this, R.dimen.eink_ui_meta_text) }
    private val rows = LinearLayout(context).apply { orientation = VERTICAL }
    private val more = button(context.getString(R.string.shared_library_more)) { page(append = true) }.apply { tag = "globalSearchMore"; visibility = GONE }
    private val refresh = button(context.getString(R.string.search_refresh)) { search(0) }.apply { tag = "globalSearchRefresh"; visibility = GONE }

    init {
        orientation = VERTICAL; setBackgroundColor(Color.WHITE); isClickable = true; isFocusable = true; tag = "globalSearch"
        setPadding(inset, gap, inset, gap)
        addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(TextView(context).apply { setText(R.string.search_everywhere); EinkUiStyle.text(this, R.dimen.eink_ui_title_text, medium = true) },
                LayoutParams(0, -2, 1f))
            addView(showOnShelf, LayoutParams(-2, -2).apply { marginEnd = gap })
            addView(button(context.getString(R.string.search_close)) { close() }.apply { tag = "globalSearchClose" })
        }, LayoutParams(-1, -2))
        addView(field, LayoutParams(-1, -2).apply { topMargin = gap; bottomMargin = gap })
        addView(HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            addView(LinearLayout(context).apply {
                for (b in listOf(kind, inChoice, sourceChoice, tagChoice, starred)) addView(b, LayoutParams(-2, -2).apply { marginEnd = gap })
            })
        }, LayoutParams(-1, -2))
        addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(status, LayoutParams(0, -2, 1f)); addView(refresh)
        }, LayoutParams(-1, -2).apply { topMargin = gap / 2 })
        addView(ScrollView(context).apply {
            tag = "globalSearchScroll"
            addView(LinearLayout(context).apply { orientation = VERTICAL; addView(rows, LayoutParams(-1, -2)); addView(more, LayoutParams(-1, -2).apply { topMargin = gap }) })
        }, LayoutParams(-1, 0, 1f))
        field.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { filters = filters.copy(text = s.toString()); search(300) }
            override fun afterTextChanged(s: Editable?) {}
        })
        paintFilters()
        scope.launch {
            val index = runCatching { indexer() }.getOrNull() ?: return@launch
            index.status.collect { s ->
                if (!s.ready) status.text = context.resources.getQuantityString(R.plurals.search_indexing, s.pending.toInt().coerceAtLeast(0), s.pending)
                else if (rows.childCount > 0) refresh.visibility = VISIBLE
            }
        }
    }

    fun show(preset: GlobalSearchLogic.Preset, query: String = "") {
        presetFolder = preset.folder
        filters = GlobalSearchLogic.start(preset, query)
        visibility = VISIBLE; field.setText(query); field.setSelection(field.text.length); field.requestFocus()
        paintFilters()
        scope.launch { tagNames = runCatching { tags() }.getOrDefault(emptyList()).associate { it.id to it.name }; paintFilters() }
        search(0)
    }

    private fun close() { popup?.dismiss(); generation++; debounce?.cancel(); hideKeyboard(); onClose() }
    fun dispose() { popup?.dismiss(); scope.cancel() }

    private fun hideKeyboard() {
        (context.getSystemService(Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager)
            .hideSoftInputFromWindow(windowToken, 0)
    }

    private fun search(delayMillis: Long) {
        debounce?.cancel(); generation++
        debounce = scope.launch { delay(delayMillis); page(append = false) }
    }

    private fun page(append: Boolean) {
        val query = GlobalSearchLogic.query(filters)
        val ticket = ++generation
        refresh.visibility = GONE
        if (!append) { rows.removeAllViews(); cursor = null; showOnShelf.visibility = GONE }
        if (query == null) { more.visibility = GONE; status.setText(R.string.search_type_more); return }
        scope.launch {
            status.setText(R.string.search_searching)
            val result = runCatching { indexer().search(query, if (append) cursor else null) }
            if (ticket != generation) return@launch
            result.onFailure { status.setText(R.string.search_failed); return@launch }
            val page = result.getOrThrow()
            page.results.forEach { rows.addView(row(it.doc), LayoutParams(-1, -2).apply { bottomMargin = gap / 2 }) }
            cursor = page.next; more.visibility = if (page.next != null) VISIBLE else GONE
            showOnShelf.visibility = if (rows.childCount > 0) VISIBLE else GONE
            status.text = if (rows.childCount == 0) context.getString(R.string.search_no_results)
                else context.resources.getQuantityString(R.plurals.search_results_shown, rows.childCount, rows.childCount) +
                    if (page.truncated) " · " + context.getString(R.string.search_truncated) else ""
        }
    }

    private fun row(d: SearchDoc): View {
        val kindLabel = context.getString(when (d.kind) {
            SearchDocKind.FOLDER -> R.string.search_kind_folder
            SearchDocKind.NOTEBOOK -> R.string.search_kind_notebook
            SearchDocKind.PAGE -> R.string.search_kind_page
            SearchDocKind.BOOK -> R.string.search_kind_book
            SearchDocKind.ANNOTATION -> when (d.subkind) { "highlight" -> R.string.search_kind_highlight; "sticky" -> R.string.search_kind_sticky; else -> R.string.search_kind_note }
        })
        val heading = when (d.kind) { SearchDocKind.FOLDER, SearchDocKind.NOTEBOOK, SearchDocKind.BOOK -> d.title; else -> GlobalSearchLogic.place(d) }
        val snippet = GlobalSearchLogic.snippet(d, filters.text)
        val meta = listOfNotNull(kindLabel, if (d.starred) "★" else null,
            d.tags.mapNotNull(tagNames::get).sorted().takeIf { it.isNotEmpty() }?.joinToString(", ")).joinToString(" · ")
        return LinearLayout(context).apply {
            orientation = VERTICAL; tag = "globalSearchResult:${d.key}"; isClickable = true; isFocusable = true
            background = LibrarySurfaceStyle.surface(context); setPadding(gap, gap / 2, gap, gap / 2)
            contentDescription = "$heading. ${snippet.text}"
            addView(TextView(context).apply { text = heading; EinkUiStyle.text(this, R.dimen.eink_ui_body_text, medium = true); maxLines = 2 })
            if (snippet.text.isNotBlank() && snippet.text != heading) addView(TextView(context).apply {
                text = SpannableString(snippet.text).apply {
                    if (snippet.matchEnd > snippet.matchStart) setSpan(StyleSpan(Typeface.BOLD), snippet.matchStart, snippet.matchEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                EinkUiStyle.text(this, R.dimen.eink_ui_body_text); maxLines = 3
            })
            if (d.kind == SearchDocKind.ANNOTATION && d.quote.isNotBlank() && d.body.isNotBlank()) addView(TextView(context).apply {
                text = context.getString(R.string.search_quote, d.quote); EinkUiStyle.text(this, R.dimen.eink_ui_meta_text); maxLines = 2
                setTypeface(typeface, Typeface.ITALIC)
            })
            addView(TextView(context).apply { text = meta; EinkUiStyle.text(this, R.dimen.eink_ui_meta_text) })
            setOnClickListener { popup?.dismiss(); hideKeyboard(); onOpen(d) }
        }
    }

    private fun kindLabel(k: GlobalSearchLogic.Kind) = context.getString(when (k) {
        GlobalSearchLogic.Kind.ALL -> R.string.search_filter_all
        GlobalSearchLogic.Kind.NOTES -> R.string.search_filter_notes
        GlobalSearchLogic.Kind.READING -> R.string.search_filter_reading
        GlobalSearchLogic.Kind.ANNOTATIONS -> R.string.search_filter_annotations
        GlobalSearchLogic.Kind.HIGHLIGHTS -> R.string.search_filter_highlights
        GlobalSearchLogic.Kind.BOOKS -> R.string.search_filter_books
    })

    private fun paintFilters() {
        kind.text = context.getString(R.string.shared_library_filter, kindLabel(filters.kind))
        tagChoice.text = context.getString(R.string.shared_library_filter, filters.tag?.let(tagNames::get) ?: context.getString(R.string.search_all_tags))
        starred.isSelected = filters.starred
        inChoice.visibility = if (presetFolder != null) VISIBLE else GONE
        inChoice.text = context.getString(R.string.shared_library_filter, inLabel())
        sourceChoice.visibility = if (GlobalSearchLogic.sourceApplies(filters.kind)) VISIBLE else GONE
        sourceChoice.text = context.getString(R.string.shared_library_filter, sourceLabel(filters.source))
        LibrarySurfaceStyle.action(starred, primary = filters.starred)
    }

    private fun sourceLabel(source: com.aragonite.alexandria.core.format.search.SearchQuery.Source) = context.getString(when (source) {
        com.aragonite.alexandria.core.format.search.SearchQuery.Source.ALL -> R.string.search_source_all
        com.aragonite.alexandria.core.format.search.SearchQuery.Source.TYPED -> R.string.search_source_typed
        com.aragonite.alexandria.core.format.search.SearchQuery.Source.HANDWRITING -> R.string.search_source_handwriting
    })

    private fun inLabel() = context.getString(when {
        filters.folder == null -> R.string.search_in_everywhere
        filters.subfolders -> R.string.search_in_folder_tree
        else -> R.string.search_in_folder
    })

    private fun inMenu(): Unit = menu(inChoice, listOf(
        context.getString(R.string.search_in_everywhere) to { filters = filters.copy(folder = null, subfolders = false); paintFilters(); search(0) },
        context.getString(R.string.search_in_folder) to { filters = filters.copy(folder = presetFolder, subfolders = false); paintFilters(); search(0) },
        context.getString(R.string.search_in_folder_tree) to { filters = filters.copy(folder = presetFolder, subfolders = true); paintFilters(); search(0) }),
        inLabel())

    private fun sourceMenu(): Unit = menu(sourceChoice, com.aragonite.alexandria.core.format.search.SearchQuery.Source.entries.map { source ->
        sourceLabel(source) to { filters = filters.copy(source = source); paintFilters(); search(0) } }, sourceLabel(filters.source))

    /** Put every match (not just the loaded page) on the shelf, where selection and bulk actions live. */
    private fun showOnShelf() {
        val query = GlobalSearchLogic.query(filters) ?: return
        scope.launch {
            val docs = mutableListOf<SearchDoc>(); var next: String? = null
            runCatching {
                val index = indexer()
                do { val page = index.search(query, next, 100); docs += page.results.map { it.doc }; next = page.next } while (next != null && docs.size < 500)
            }.onFailure { status.setText(R.string.search_failed); return@launch }
            val matches = GlobalSearchLogic.shelfMatches(docs)
            fun go(m: GlobalSearchLogic.ShelfMatches) { popup?.dismiss(); hideKeyboard(); onShowOnShelf(m) }
            when {
                matches.hasNotebooks && matches.books.isNotEmpty() -> menu(showOnShelf, listOf(
                    context.getString(R.string.search_show_notebooks) to { go(matches.copy(books = emptySet())) },
                    context.getString(R.string.search_show_books) to { go(matches.copy(folders = emptySet(), notebooks = emptySet())) }), "")
                matches.hasNotebooks || matches.books.isNotEmpty() -> go(matches)
            }
        }
    }

    private fun kindMenu(): Unit = menu(kind, GlobalSearchLogic.Kind.entries.map { k -> kindLabel(k) to { filters = filters.copy(kind = k); paintFilters(); search(0) } },
        kindLabel(filters.kind))

    private fun tagMenu(): Unit = menu(tagChoice, listOf(context.getString(R.string.search_all_tags) to { filters = filters.copy(tag = null); paintFilters(); search(0) }) +
        tagNames.entries.sortedBy { it.value.lowercase() }.map { (id, name) -> name to { filters = filters.copy(tag = id); paintFilters(); search(0) } },
        filters.tag?.let(tagNames::get) ?: context.getString(R.string.search_all_tags))

    private fun menu(anchor: View, choices: List<Pair<String, () -> Unit>>, selected: String) {
        popup?.dismiss()
        val content = LinearLayout(context).apply { orientation = VERTICAL; setPadding(gap, gap, gap, gap) }
        val window = PopupWindow(LibrarySurfaceStyle.popupFrame(ScrollView(context).apply { addView(content) }),
            (320 * resources.displayMetrics.density).toInt().coerceAtMost(width - inset * 2), -2, true).apply {
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)); isOutsideTouchable = true; elevation = 0f
            inputMethodMode = PopupWindow.INPUT_METHOD_NOT_NEEDED
        }
        for ((label, action) in choices) content.addView(button(label) { window.dismiss(); action() }.apply {
            LibrarySurfaceStyle.action(this, outlined = false, icon = if (label == selected) R.drawable.ic_check_circle else null)
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
        }, LayoutParams(-1, -2))
        popup = window; window.showAsDropDown(anchor, 0, 0, Gravity.START)
    }
}
