package com.aragonite.alexandria.app.notes.search

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.*
import com.aragonite.alexandria.app.notes.EinkUiStyle
import com.aragonite.alexandria.app.notes.LibrarySurfaceStyle
import com.aragonite.alexandria.app.notes.R
import com.aragonite.alexandria.app.notes.ReaderLibraryAccess
import com.aragonite.alexandria.core.format.search.SearchDoc
import com.aragonite.alexandria.core.format.search.SearchDocKind
import com.aragonite.alexandria.core.format.search.SearchIndexStore
import com.aragonite.alexandria.core.format.search.SearchQuery
import com.aragonite.alexandria.core.reader.ReaderCollections
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.UUID

/**
 * The Books shelf's Annotations view (C2c, "Digest"): every book annotation from the local index,
 * grouped by book in reading order or newest first, filtered by kind, tag (or Untagged) and star.
 * Entries show the passage, a width-fit handwriting preview, the transcription, tags and star,
 * with Star / Tags / Go To. A view over existing annotations; nothing is captured separately.
 */
internal class DigestView(
    context: Context,
    private val scope: CoroutineScope,
    private val indexer: suspend () -> SearchIndexer,
    private val library: ReaderLibraryAccess,
    private val onGoTo: (book: String, annotation: String) -> Unit,
    private val menu: (View, List<Pair<String, () -> Unit>>, String?) -> Unit,
    private val onExport: ((SearchQuery, String, DigestFormat) -> Unit)? = null,
) : LinearLayout(context) {
    enum class Group { BY_BOOK, RECENT }
    enum class Kind { ALL, NOTES, HIGHLIGHTS, STICKY }
    /** Tag filter: null = any; [UNTAGGED] = none. */
    private companion object { const val UNTAGGED = "\u0000untagged" }

    private var group = Group.BY_BOOK
    private var kind = Kind.ALL
    private var tagFilter: String? = null
    private var starred = false
    private var tagNames = emptyMap<String, String>()
    private var cursor: String? = null
    private var lastBook: String? = null
    private var generation = 0L
    private val previews = Semaphore(2)
    private val gap = LibrarySurfaceStyle.px(context, R.dimen.library_surface_gap)

    private fun button(label: String, action: () -> Unit) = Button(context).apply {
        text = label; LibrarySurfaceStyle.action(this); setOnClickListener { action() }
    }
    private val groupChoice = button("") {}.apply { tag = "digestGroup" }
    private val kindChoice = button("") {}.apply { tag = "digestKind" }
    private val tagChoice = button("") { tagMenu() }.apply { tag = "digestTag" }
    private val starredChoice = button(context.getString(R.string.search_starred_only)) { starred = !starred; reload() }.apply { tag = "digestStarred" }
    private val manage = button(context.getString(R.string.tags_manage)) {
        TagDialogs.manage(context, scope, library) { reloadTags(); reload() }
    }.apply { tag = "digestManageTags" }
    private val export = button(context.getString(R.string.digest_export)) {}.apply { tag = "digestExport"; visibility = if (onExport == null) GONE else VISIBLE }
    private val status = TextView(context).apply { tag = "digestStatus"; EinkUiStyle.text(this, R.dimen.eink_ui_meta_text) }
    private val rows = LinearLayout(context).apply { orientation = VERTICAL }
    private val more = button(context.getString(R.string.shared_library_more)) { page(append = true) }.apply { tag = "digestMore"; visibility = GONE }

    init {
        orientation = VERTICAL; tag = "digest"
        // Two short rows rather than one that runs off a portrait e-ink screen.
        for (group in listOf(listOf(groupChoice, kindChoice, tagChoice), listOf(starredChoice, manage, export))) addView(HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            addView(LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                for (b in group) addView(b, LayoutParams(-2, -2).apply { marginEnd = gap })
            })
        }, LayoutParams(-1, -2).apply { topMargin = gap / 2 })
        addView(status, LayoutParams(-1, -2))
        addView(ScrollView(context).apply {
            tag = "digestScroll"
            addView(LinearLayout(context).apply { orientation = VERTICAL; addView(rows, LayoutParams(-1, -2)); addView(more, LayoutParams(-1, -2).apply { topMargin = gap }) })
        }, LayoutParams(-1, 0, 1f))
    }

    // Menus anchor to their own buttons, so bind them once both exist.
    init {
        groupChoice.setOnClickListener { menu(groupChoice, Group.entries.map { g -> label(g) to { group = g; reload() } }, label(group)) }
        export.setOnClickListener {
            val title = when { tagFilter != null && tagFilter != UNTAGGED -> tagNames[tagFilter] ?: context.getString(R.string.digest_title_all)
                starred -> context.getString(R.string.digest_title_starred); else -> context.getString(R.string.digest_title_all) }
            menu(export, listOf(R.string.digest_export_markdown to DigestFormat.MARKDOWN, R.string.digest_export_zip to DigestFormat.MARKDOWN_ZIP,
                R.string.digest_export_pdf to DigestFormat.PDF).map { (label, format) -> context.getString(label) to { onExport?.invoke(query(), title, format); Unit } }, null)
        }
        kindChoice.setOnClickListener { menu(kindChoice, Kind.entries.map { k -> label(k) to { kind = k; reload() } }, label(kind)) }
    }

    fun show() { reloadTags(); reload() }

    private fun reloadTags() {
        scope.launch { tagNames = runCatching { library.tags() }.getOrDefault(emptyList()).associate { it.id to it.name }; paint(); repaintRows() }
    }

    private fun label(g: Group) = context.getString(if (g == Group.BY_BOOK) R.string.digest_by_book else R.string.digest_recent)
    private fun label(k: Kind) = context.getString(when (k) {
        Kind.ALL -> R.string.digest_all_kinds; Kind.NOTES -> R.string.digest_notes
        Kind.HIGHLIGHTS -> R.string.search_filter_highlights; Kind.STICKY -> R.string.digest_sticky
    })
    private fun tagLabel() = when (tagFilter) {
        null -> context.getString(R.string.search_all_tags)
        UNTAGGED -> context.getString(R.string.digest_untagged)
        else -> tagNames[tagFilter] ?: context.getString(R.string.search_all_tags)
    }

    private fun paint() {
        groupChoice.text = context.getString(R.string.shared_library_filter, label(group))
        kindChoice.text = context.getString(R.string.shared_library_filter, label(kind))
        tagChoice.text = context.getString(R.string.shared_library_filter, tagLabel())
        LibrarySurfaceStyle.action(starredChoice, primary = starred); starredChoice.isSelected = starred
    }

    private fun tagMenu(): Unit = menu(tagChoice, listOf(context.getString(R.string.search_all_tags) to { tagFilter = null; reload() },
        context.getString(R.string.digest_untagged) to { tagFilter = UNTAGGED; reload() }) +
        tagNames.entries.sortedBy { it.value.lowercase() }.map { (id, name) -> name to { tagFilter = id; reload() } }, tagLabel())

    private fun query() = SearchQuery(kinds = setOf(SearchDocKind.ANNOTATION),
        subkinds = when (kind) { Kind.ALL -> emptySet(); Kind.NOTES -> setOf("note"); Kind.HIGHLIGHTS -> setOf("highlight"); Kind.STICKY -> setOf("sticky") },
        tag = tagFilter?.takeIf { it != UNTAGGED }, untagged = tagFilter == UNTAGGED, starredOnly = starred)

    private fun reload() { paint(); rows.removeAllViews(); cursor = null; lastBook = null; page(append = false) }

    private fun page(append: Boolean) {
        val ticket = ++generation
        scope.launch {
            status.setText(R.string.search_searching)
            val index = runCatching { indexer() }.getOrElse { status.setText(R.string.search_failed); return@launch }
            val result = runCatching {
                index.list(query(), if (group == Group.BY_BOOK) SearchIndexStore.Order.BY_CONTAINER else SearchIndexStore.Order.RECENT,
                    if (append) cursor else null, 30)
            }
            if (ticket != generation) return@launch
            val page = result.getOrElse { status.setText(R.string.search_failed); return@launch }
            for (r in page.results) {
                if (group == Group.BY_BOOK && r.doc.containerId != lastBook) {
                    lastBook = r.doc.containerId
                    rows.addView(TextView(context).apply {
                        text = r.doc.containerTitle; EinkUiStyle.text(this, R.dimen.eink_ui_title_text, medium = true); setPadding(0, gap, 0, gap / 2)
                    })
                }
                rows.addView(entry(r.doc), LayoutParams(-1, -2).apply { bottomMargin = gap / 2 })
            }
            cursor = page.next; more.visibility = if (page.next != null) VISIBLE else GONE
            val shown = rows.childCount
            val ready = index.status.value.ready
            status.text = when {
                shown == 0 && !ready -> context.resources.getQuantityString(R.plurals.search_indexing, index.status.value.pending.toInt(), index.status.value.pending)
                shown == 0 -> context.getString(R.string.digest_empty)
                else -> ""
            }
            status.visibility = if (status.text.isNullOrEmpty()) GONE else VISIBLE
        }
    }

    private fun repaintRows() { for (i in 0 until rows.childCount) (rows.getChildAt(i).getTag(R.id.digest_repaint) as? (() -> Unit))?.invoke() }

    private fun entry(d: SearchDoc): View {
        var starredNow = d.starred
        var tagsNow = d.tags
        val target = ReaderCollections.Target(ReaderCollections.Kind.READER_ANNOTATION, d.itemId)
        val box = LinearLayout(context).apply {
            orientation = VERTICAL; tag = "digestEntry:${d.itemId}"
            background = LibrarySurfaceStyle.surface(context); setPadding(gap, gap / 2, gap, gap / 2)
        }
        val kindLabel = context.getString(when (d.subkind) { "highlight" -> R.string.search_kind_highlight; "sticky" -> R.string.search_kind_sticky; else -> R.string.search_kind_note })
        box.addView(TextView(context).apply {
            text = listOf(if (group == Group.RECENT) d.containerTitle else "", d.locationLabel, kindLabel).filter { it.isNotBlank() }.joinToString(" · ")
            EinkUiStyle.text(this, R.dimen.eink_ui_meta_text)
        })
        if (d.quote.isNotBlank()) box.addView(TextView(context).apply {
            text = context.getString(R.string.search_quote, d.quote); EinkUiStyle.text(this, R.dimen.eink_ui_body_text); maxLines = 6
            setTypeface(typeface, Typeface.ITALIC)
        })
        if (d.subkind != "highlight") {
            val ink = ImageView(context).apply { adjustViewBounds = true; scaleType = ImageView.ScaleType.FIT_START; visibility = GONE }
            val showMore = TextView(context).apply { setText(R.string.digest_preview_continues); EinkUiStyle.text(this, R.dimen.eink_ui_meta_text); visibility = GONE }
            box.addView(ink, LayoutParams(-1, -2)); box.addView(showMore)
            scope.launch {
                val maxHeight = (240 * resources.displayMetrics.density).toInt()
                val width = (resources.displayMetrics.widthPixels - 4 * gap).coerceIn(64, 2048)
                val preview = previews.withPermit { runCatching { library.annotationPreview(d.itemId, width, maxHeight) }.getOrNull() } ?: return@launch
                ink.setImageBitmap(preview.first); ink.visibility = VISIBLE; showMore.visibility = if (preview.second) GONE else VISIBLE
            }
            box.addView(TextView(context).apply {
                text = d.body.ifBlank { context.getString(R.string.digest_not_recognized) }
                EinkUiStyle.text(this, R.dimen.eink_ui_body_text); maxLines = 8
                if (d.body.isBlank()) setTypeface(typeface, Typeface.ITALIC)
            })
        }
        val meta = TextView(context).apply { EinkUiStyle.text(this, R.dimen.eink_ui_meta_text) }
        val star = button("") {}
        fun repaint() {
            val names = tagsNow.mapNotNull(tagNames::get).sorted()
            meta.text = listOfNotNull(if (starredNow) "★" else null, names.takeIf { it.isNotEmpty() }?.joinToString(", ") { "#$it" },
                if (d.createdAt > 0) android.text.format.DateFormat.getDateFormat(context).format(java.util.Date(d.createdAt)) else null).joinToString(" · ")
            star.text = context.getString(if (starredNow) R.string.digest_unstar else R.string.digest_star)
        }
        repaint(); box.setTag(R.id.digest_repaint, ::repaint as () -> Unit)
        box.addView(meta)
        star.setOnClickListener {
            val next = !starredNow
            scope.launch {
                runCatching { library.setStarred(UUID.randomUUID().toString(), target, next) }
                    .onSuccess { starredNow = next; repaint() }
                    .onFailure { Toast.makeText(context, R.string.tags_failed, Toast.LENGTH_LONG).show() }
            }
        }
        val tags = button(context.getString(R.string.tags_title)) { TagDialogs.pick(context, scope, library, target) { tagsNow = it; reloadTags() } }
        val goTo = button(context.getString(R.string.digest_go_to)) { d.containerId?.let { onGoTo(it, d.itemId) } }
        box.addView(HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            addView(LinearLayout(context).apply {
                for (b in listOf(star, tags, goTo)) addView(b, LayoutParams(-2, -2).apply { marginEnd = gap })
            })
        }, LayoutParams(-1, -2).apply { topMargin = gap / 2 })
        return box
    }
}
