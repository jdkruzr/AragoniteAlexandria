package com.aragonite.alexandria.app.notes

import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.text.Editable
import android.text.TextWatcher
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.*
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.aragonite.alexandria.core.reader.BookSnapshot
import com.aragonite.alexandria.core.format.FolderCard
import com.aragonite.alexandria.core.format.NotebookCard
import com.aragonite.alexandria.core.format.NotebookMeta
import com.aragonite.alexandria.core.format.NotebookSearchScope
import kotlinx.coroutines.*
import java.util.UUID

/** Native, reusable overlay. Both shelves borrow the same store; this View owns no data. */
internal class SharedLibraryView(
    context:Context,private val store:NotebookStore,private val books:ReaderLibraryAccess,
    private val onOpenBook:(String,Boolean)->Unit,private val onImport:()->Unit,
    private val onClose:()->Unit,private val notebookCallbacks:LibraryView.Callbacks?=null,
    private val onBookChanged:(String,Boolean,String?)->Unit={_,_,_->},
    private val onOpenNotebook:((String)->Unit)?=null,
    private val onCreateNotebook:((String,String?)->Unit)?=null,
    private val onExportNotebooks:((Set<String>,ExportFormat)->Unit)?=null,
    private val onOpenSettings:(()->Unit)?=null,
    private val onSearchEverywhere:((com.aragonite.alexandria.app.notes.search.GlobalSearchLogic.Preset)->Unit)?=null,
    private val onOpenAnnotation:((String,String)->Unit)?=null,
    private val onExportDigest:((com.aragonite.alexandria.core.format.search.SearchQuery,String,com.aragonite.alexandria.app.notes.search.DigestFormat)->Unit)?=null,
):LinearLayout(context) {
    private val state=books.libraryUi
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    private val densityPreference=DeviceUiDensityPreference(context)
    private var densityMode=UiDensity.AUTO
    private var densityChoiceVersion=0
    private var compact=false
    private var bookView=LibraryShelfView.LIST
    private var bookViewChoiceVersion=0
    private var notebookView=LibraryShelfView.TILES
    private var notebookViewChoiceVersion=0
    private val notebooks=LibraryView()
    private val notebookPanel=LinearLayout(context).apply {orientation=VERTICAL}
    private val notebookHost=FrameLayout(context)
    private val notebookManagement=NotebookManagementUi(notebookPanel,store,notebooks,{anchor,choices,heading->menu(anchor,choices,heading)},onExportNotebooks)
    private val notebookActions=button(context.getString(R.string.shared_library_filter,context.getString(R.string.library_manage_notebooks))) {
        notebookManagement.actions(notebookActionsAnchor())
    }.apply {tag="notebookActions"}
    private val notebookSelection=button("") {notebookManagement.selection(notebookSelectionAnchor())}.apply {tag="notebookSelection";visibility=GONE}
    private val bookHost=LinearLayout(context).apply {orientation=VERTICAL}
    private val covers=BookCoverLoader(context.cacheDir,books::coverBytes)
    private val bookLayout=GridLayoutManager(context,1)
    private val bookAdapter=BookShelfAdapter({bookRow(it)},{view -> view.findViewById<ImageView>(R.id.book_cover_thumbnail)?.let(covers::cancel)})
    private val rows=RecyclerView(context).apply {layoutManager=bookLayout;adapter=bookAdapter;itemAnimator=null}
    private val status=TextView(context)
    /** Search Everywhere → Show on Shelf: a banner with the match count and Clear, one per shelf. */
    private fun matchBanner(tag:String,clear:()->Unit):Pair<LinearLayout,TextView> {
        val label=TextView(context).apply {EinkUiStyle.text(this,R.dimen.eink_ui_meta_text)}
        val row=LinearLayout(context).apply {
            this.tag=tag;gravity=Gravity.CENTER_VERTICAL;visibility=GONE
            addView(label,LayoutParams(0,-2,1f))
            addView(button(context.getString(R.string.search_clear_matches)) {clear()}.apply {this.tag="$tag:clear"})
        }
        return row to label
    }
    private val notebookMatches=matchBanner("notebookMatches") {notebooks.clearMatches()}
    private val bookMatchesBanner=matchBanner("bookMatches") {clearBookMatches()}
    private var bookMatches:Set<String>?=null
    private val chrome=LibraryChromeView(context,state.shelf,onCreateNotebook!=null && notebookCallbacks==null,
        {select(it)},onClose,{newNotebook()},{newFolder()},{densityMenu()},{openSettings()},
        onSearchEverywhere?.let {search -> {search(searchPreset())}})
    private val filter=button("") {}
    private val viewChoice=button("") {bookViewMenu()}.apply {tag="bookView";contentDescription=context.getString(R.string.library_book_view)}
    private val notebookViewChoice=button("") {notebookViewMenu()}.apply {tag="notebookView";contentDescription=context.getString(R.string.library_notebook_view)}
    private val importButton=button(context.getString(R.string.shared_library_import)) {onImport()}
    private var selectingBooks=false
    private val selectedBooks=linkedSetOf<String>()
    private val bookSelection=button("") {bookSelectionMenu()}.apply {tag="bookSelection";visibility=GONE}
    private val more=button(context.getString(R.string.shared_library_more)) {load(false)}
    private var fetch:Job?=null
    private var generation=0L
    private var after:String?=null
    private var scanned=0
    private var shown=0
    private var popup:PopupWindow?=null
    private var prompt:AlertDialog?=null
    private var loadingNotebookPrompt=false
    private var notebookPromptGeneration=0L
    private var restoreScroll=true
    private var annotationsView=false
    private var digest:com.aragonite.alexandria.app.notes.search.DigestView?=null
    private val dp get()=resources.displayMetrics.density
    private fun pixels(value:Int)=(value*dp).toInt()
    private fun frame()=LibrarySurfaceStyle.surface(context)
    private val inset get()=LibrarySurfaceStyle.px(context,if(compact) R.dimen.library_compact_inset else R.dimen.library_surface_inset)
    private val gap get()=LibrarySurfaceStyle.px(context,if(compact) R.dimen.library_compact_gap else R.dimen.library_surface_gap)
    private val controlHeight get()=resources.getDimensionPixelSize(R.dimen.eink_ui_control_height)
    private fun button(label:String,action:()->Unit)=Button(context).apply {
        text=label;LibrarySurfaceStyle.action(this,compact=compact);setOnClickListener {action()}
    }
    init {
        orientation=VERTICAL;setBackgroundColor(Color.WHITE);isClickable=true;isFocusable=true
        addView(chrome,LayoutParams(-1,-2))
        addView(notebookPanel,LayoutParams(-1,0,1f));addView(bookHost,LayoutParams(-1,0,1f))
        bookHost.setPadding(inset,0,inset,0)
        val actions=LinearLayout(context).apply {gravity=Gravity.CENTER_VERTICAL}
        actions.addView(importButton.apply {
            LibrarySurfaceStyle.action(this,primary=true,icon=R.drawable.ic_add)
        },LayoutParams(-2,-2).apply {marginEnd=gap})
        filter.tag="bookFilter";filter.setOnClickListener {menu(filter,listOf(
            context.getString(R.string.shared_library_books) to {showBookList();clearBookMatches(reload=false);state.trash=false;load(true)},
            context.getString(R.string.library_annotations_view) to {showAnnotations()},
            context.getString(R.string.shared_library_trash) to {showBookList();clearBookMatches(reload=false);state.trash=true;load(true)}),R.string.library_filter_menu_heading)}
        actions.addView(filter)
        actions.addView(viewChoice,LayoutParams(-2,-2).apply {marginStart=gap})
        actions.addView(bookSelection,LayoutParams(-2,-2).apply {marginStart=gap})
        updateBookViewLabel()
        bookHost.addView(HorizontalScrollView(context).apply {isHorizontalScrollBarEnabled=false;addView(actions)},LayoutParams(-1,-2).apply {topMargin=gap/2;bottomMargin=gap/2})
        bookHost.addView(bookMatchesBanner.first,LayoutParams(-1,-2))
        if(onCreateNotebook!=null && notebookCallbacks==null) {
            val actionsRow=LinearLayout(context).apply {
                gravity=Gravity.CENTER_VERTICAL;setPadding(inset,0,inset,0)
                addView(notebookActions,LayoutParams(-2,-2).apply {marginEnd=gap})
                addView(notebookSelection,LayoutParams(-2,-2))
            }
            notebookPanel.addView(HorizontalScrollView(context).apply {
                isHorizontalScrollBarEnabled=false;addView(actionsRow)
            },LayoutParams(-1,-2))
        }
        notebookPanel.addView(notebookMatches.first,LayoutParams(-1,-2).apply {marginStart=inset;marginEnd=inset;topMargin=gap/2})
        notebookPanel.addView(notebookHost,LayoutParams(-1,0,1f))
        notebooks.onMatches={count ->
            notebookMatches.first.visibility=if(count==null) GONE else VISIBLE
            if(count!=null) notebookMatches.second.text=resources.getQuantityString(R.plurals.search_matches_on_shelf,count,count)
        }
        notebooks.setShelfView(notebookView)
        updateNotebookViewLabel()
        EinkUiStyle.text(status,R.dimen.eink_ui_meta_text);status.setPadding(pixels(8),pixels(3),pixels(8),pixels(3));status.tag="bookStatus"
        bookHost.addView(status);bookHost.addView(rows,LayoutParams(-1,0,1f))
        // Pagination belongs with the results, not beside Import and filtering.
        bookHost.addView(more,LayoutParams(-1,-2).apply {topMargin=gap/2;bottomMargin=gap/2})
        select(state.shelf);load(true,preserveScroll=true)
        val version=densityChoiceVersion
        densityPreference.load {mode ->
            if(scope.isActive && version==densityChoiceVersion) {densityMode=mode;applyDensity()}
        }
        val viewVersion=bookViewChoiceVersion
        densityPreference.loadBookView {mode ->
            if(scope.isActive && viewVersion==bookViewChoiceVersion) {bookView=mode;updateBookViewLabel();relayoutBooks()}
        }
        val notebookVersion=notebookViewChoiceVersion
        densityPreference.loadNotebookView {mode ->
            if(scope.isActive && notebookVersion==notebookViewChoiceVersion) {
                notebookView=mode;updateNotebookViewLabel();notebooks.setShelfView(mode)
            }
        }
    }
    private fun notebookActionsAnchor():View=notebookActions
    private fun notebookSelectionAnchor():View=notebookSelection
    override fun onSizeChanged(w:Int,h:Int,oldw:Int,oldh:Int) {
        super.onSizeChanged(w,h,oldw,oldh)
        if(w!=oldw) post {if(scope.isActive) {applyDensity();relayoutBooks()}}
    }

    private fun bookViewMenu() {
        shelfViewMenu(viewChoice,R.string.library_book_view_heading,bookView) {mode ->
            bookViewChoiceVersion++;bookView=mode;densityPreference.saveBookView(mode);updateBookViewLabel();relayoutBooks()
        }
    }
    private fun notebookViewMenu() {
        shelfViewMenu(notebookViewChoice,R.string.library_notebook_view_heading,notebookView) {mode ->
            notebookViewChoiceVersion++;notebookView=mode;densityPreference.saveNotebookView(mode)
            updateNotebookViewLabel();notebooks.setShelfView(mode)
        }
    }
    private fun shelfViewMenu(anchor:View,heading:Int,current:LibraryShelfView,choose:(LibraryShelfView)->Unit) {
        fun label(mode:LibraryShelfView)=context.getString(if(mode==LibraryShelfView.LIST) R.string.library_book_list else R.string.library_book_tiles)
        menu(anchor,LibraryShelfView.entries.map {mode -> label(mode) to {choose(mode)}},heading,label(current))
    }
    private fun updateNotebookViewLabel() {
        notebookViewChoice.text=context.getString(R.string.shared_library_filter,context.getString(
            if(notebookView==LibraryShelfView.LIST) R.string.library_book_list else R.string.library_book_tiles))
    }
    private fun updateBookViewLabel() {
        viewChoice.text=context.getString(R.string.shared_library_filter,context.getString(
            if(bookView==LibraryShelfView.LIST) R.string.library_book_list else R.string.library_book_tiles))
    }
    private fun relayoutBooks() {
        if(width<=0) return
        val first=bookLayout.findFirstVisibleItemPosition().coerceAtLeast(0)
        val offset=bookLayout.findViewByPosition(first)?.top ?: 0
        val columns=LibraryDensityPolicy.shelf(densityMode,
            (width-2*inset)/dp,resources.configuration.fontScale,bookView).columns
        bookLayout.spanCount=columns
        bookAdapter.restyle()
        bookLayout.scrollToPositionWithOffset(first,offset)
    }

    private fun densityMenu() {
        menu(chrome,UiDensity.entries.map {mode -> context.getString(LibraryChromeView.densityLabel(mode)) to {
            densityChoiceVersion++;densityMode=mode;densityPreference.save(mode);applyDensity()
        }},R.string.library_density_heading,context.getString(LibraryChromeView.densityLabel(densityMode)))
    }

    private fun applyDensity() {
        chrome.densityMode=densityMode
        notebooks.setDensityMode(densityMode)
        if(width<=0) return
        val next=LibraryDensityPolicy.resolve(densityMode,width/dp,resources.configuration.fontScale).compact
        chrome.compact=next
        if(next==compact) return
        compact=next
        bookHost.setPadding(inset,0,inset,0)
        LibrarySurfaceStyle.action(importButton,primary=true,icon=R.drawable.ic_add,compact=compact)
        LibrarySurfaceStyle.action(filter,compact=compact);LibrarySurfaceStyle.action(more,compact=compact)
        LibrarySurfaceStyle.action(viewChoice,compact=compact)
        LibrarySurfaceStyle.action(notebookViewChoice,compact=compact)
        LibrarySurfaceStyle.action(notebookActions,compact=compact);LibrarySurfaceStyle.action(notebookSelection,compact=compact)
        (notebookActions.parent as? View)?.setPadding(inset,0,inset,0)
        EinkUiStyle.text(status,if(compact) R.dimen.library_compact_meta_text else R.dimen.eink_ui_meta_text)
        // Resize already-loaded presentation only: no book query, renderer reload or sync.
        relayoutBooks()
    }
    private fun select(shelf:SharedLibraryState.Shelf) {
        if(state.shelf!=shelf) {dismissNotebookPrompt();notebooks.exitSelectMode();finishBookSelection();hideKeyboard()}
        state.shelf=shelf
        if(shelf==SharedLibraryState.Shelf.NOTEBOOKS) hideKeyboard()
        notebookPanel.visibility=if(shelf==SharedLibraryState.Shelf.NOTEBOOKS) VISIBLE else GONE
        bookHost.visibility=if(shelf==SharedLibraryState.Shelf.BOOKS) VISIBLE else GONE
        if(shelf==SharedLibraryState.Shelf.NOTEBOOKS) covers.pause() else bookAdapter.restyle()
        chrome.shelf=shelf
        if(shelf==SharedLibraryState.Shelf.BOOKS) restoreBookPosition(generation)
        if(shelf==SharedLibraryState.Shelf.NOTEBOOKS && !notebooks.isShowing) {
            fun notice() {Toast.makeText(context,if(onOpenNotebook==null) R.string.shared_library_writer_pending else R.string.shared_writer_management_pending,Toast.LENGTH_LONG).show()}
            val callbacks=notebookCallbacks ?: LibraryView.Callbacks(
                onOpenNotebook={card->onOpenNotebook?.invoke(card.id) ?: notice()},
                onNotebookProperties={if(onCreateNotebook!=null) notebookOptions(it) else notice()},
                onNewNotebook={if(onCreateNotebook!=null) newNotebook() else notice()},
                onNewFolder={if(onCreateNotebook!=null) newFolder() else notice()},
                onFolderProperties={if(onCreateNotebook!=null) folderProperties(it) else notice()},
                onOpenSettings={notice()},onOpenRecycleBin={notice()},onSyncNow={notice()},
                onOpenSearch={notice()},onBulkMove={notice()},onBulkExport={notice()},onBulkDelete={notice()})
            if(notebookCallbacks==null) {
                val content=LinearLayout(context).apply {orientation=VERTICAL}
                if(onOpenNotebook==null) content.addView(TextView(context).apply {text=context.getString(R.string.shared_library_writer_pending);EinkUiStyle.text(this,R.dimen.eink_ui_meta_text);setPadding(pixels(8),pixels(4),pixels(8),pixels(4))})
                val shelfHost=FrameLayout(context);content.addView(shelfHost,LayoutParams(-1,0,1f));notebookHost.addView(content)
                notebooks.show(shelfHost,store,callbacks,state.notebooks,readOnly=true,sharedSurfaces=true,
                    onSelectionChanged={selecting,ids ->
                        notebookSelection.visibility=if(selecting) VISIBLE else GONE
                        notebookSelection.text=context.getString(R.string.library_manage_selection,ids.size)
                    })
            } else notebooks.show(notebookHost,store,callbacks,state.notebooks,sharedSurfaces=true)
            notebooks.attachShelfViewControl(notebookViewChoice)
        }
    }
    fun changed() {load(true)}
    fun notebookChanged() {if(notebooks.isShowing) notebooks.reload()}
    fun notebooksExported() {notebooks.exitSelectMode()}
    private fun canPromptNotebook() = scope.isActive && isAttachedToWindow && visibility==VISIBLE &&
        state.shelf==SharedLibraryState.Shelf.NOTEBOOKS && !loadingNotebookPrompt && prompt==null
    private fun trackNotebookPrompt(dialog:AlertDialog) {
        prompt=dialog
        dialog.setOnDismissListener {if(prompt===dialog) prompt=null}
    }
    private fun dismissNotebookPrompt() {
        notebookManagement.dismiss()
        notebookPromptGeneration++;loadingNotebookPrompt=false
        prompt?.dismiss();prompt=null
    }
    private fun openSettings() {
        dismissNotebookPrompt();hideKeyboard()
        popup?.dismiss();onOpenSettings?.invoke()
    }
    private fun notebookMutationDone() {post {
        if(scope.isActive && isAttachedToWindow) notebooks.reload()
    }}
    private fun newFolder() {
        notebookManagement.dismiss()
        if(!canPromptNotebook()) return
        val parent=notebooks.currentFolderId
        trackNotebookPrompt(NotebookLibraryDialogs.newFolder(context) {name ->
            store.createFolder(name,parent) {id -> post {
                if(scope.isActive && isAttachedToWindow) {
                    if(id.isBlank()) Toast.makeText(context,R.string.library_folder_create_failed,Toast.LENGTH_LONG).show()
                    notebooks.reload()
                }
            }}
        })
    }
    private fun folderProperties(folder:FolderCard) {
        notebookManagement.dismiss()
        if(!canPromptNotebook()) return
        trackNotebookPrompt(NotebookLibraryDialogs.folder(context,folder,onSave={name ->
            if(name!=folder.name) store.renameFolder(folder.id,name) {notebookMutationDone()}
        }))
    }
    /** Card ⋯: properties plus the synced star and tags for the whole notebook. */
    private fun notebookOptions(card:NotebookCard) {
        notebookManagement.dismiss()
        if(!canPromptNotebook()) return
        scope.launch {
            val target=com.aragonite.alexandria.core.reader.ReaderCollections.Target(com.aragonite.alexandria.core.reader.ReaderCollections.Kind.NOTEBOOK,card.id)
            val starred=runCatching {books.memberships(listOf(target))[target]?.starred==true}.getOrDefault(false)
            if(!canPromptNotebook()) return@launch
            val choices=listOf<Pair<String,()->Unit>>(
                context.getString(R.string.library_notebook_properties) to {notebookProperties(card)},
                context.getString(if(starred) R.string.tags_unstar_item else R.string.tags_star_item) to {mutate {books.setStarred(UUID.randomUUID().toString(),target,!starred)}},
                context.getString(R.string.tags_title) to {com.aragonite.alexandria.app.notes.search.TagDialogs.pick(context,scope,books,target) {}})
            trackNotebookPrompt(AlertDialog.Builder(context).setTitle(card.name)
                // Release this menu as the tracked prompt first: Properties opens the next one.
                .setItems(choices.map {it.first}.toTypedArray()) {dialog,which -> prompt=null;dialog.dismiss();choices[which].second()}
                .setNegativeButton(R.string.shared_library_cancel,null).show().also {NotebookLibraryDialogs.style(it)})
        }
    }
    private fun notebookProperties(card:NotebookCard) {
        notebookManagement.dismiss()
        if(!canPromptNotebook()) return
        trackNotebookPrompt(NotebookLibraryDialogs.notebook(context,
            NotebookMeta(card.id,card.name,card.createdAt,card.modifiedAt),
            loadPages={store.countPages(card.id,it)},onSave={name ->
                if(name!=card.name) store.renameNotebook(card.id,name) {notebookMutationDone()}
            }))
    }
    private fun newNotebook() {
        notebookManagement.dismiss()
        if(loadingNotebookPrompt || prompt!=null || onCreateNotebook==null) return
        loadingNotebookPrompt=true
        val epoch=++notebookPromptGeneration
        val folder=notebooks.currentFolderId
        store.loadSettings {settings -> post {
            if(epoch!=notebookPromptGeneration) return@post
            loadingNotebookPrompt=false
            if(!scope.isActive || !isAttachedToWindow || visibility!=VISIBLE || state.shelf!=SharedLibraryState.Shelf.NOTEBOOKS || folder!=notebooks.currentFolderId) return@post
            trackNotebookPrompt(NewNotebookDialog.show(context,settings) {name -> onCreateNotebook.invoke(name,folder)})
        }}
    }
    /** Books shelf → Annotations: the cross-book view replaces the list until Books or Trash is chosen. */
    private fun showAnnotations() {
        finishBookSelection();fetch?.cancel();generation++
        annotationsView=true
        clearBookMatches(reload=false)
        for(part in listOfNotNull(status,rows,more)) part.visibility=GONE
        filter.text=context.getString(R.string.shared_library_filter,context.getString(R.string.library_annotations_view))
        val view=digest ?: com.aragonite.alexandria.app.notes.search.DigestView(context,scope,{store.searchIndexer(context)},books,
            {book,annotation -> onOpenAnnotation?.invoke(book,annotation)},
            {anchor,choices,selected -> menu(anchor,choices,R.string.library_filter_menu_heading,selected)},onExportDigest).also {
            digest=it;bookHost.addView(it,LayoutParams(-1,0,1f))
        }
        view.visibility=VISIBLE;view.show()
    }
    /** Where the header search should start: the Notebooks shelf's folder, or books and annotations. */
    private fun searchPreset()=if(state.shelf==SharedLibraryState.Shelf.BOOKS)
        com.aragonite.alexandria.app.notes.search.GlobalSearchLogic.Preset(com.aragonite.alexandria.app.notes.search.GlobalSearchLogic.Kind.READING)
        else com.aragonite.alexandria.app.notes.search.GlobalSearchLogic.Preset(com.aragonite.alexandria.app.notes.search.GlobalSearchLogic.Kind.NOTES,
            // At the root "This Folder" would mean "top level only"; start everywhere instead.
            folder=if(notebooks.showingMatches) null else notebooks.currentFolderId)
    fun showNotebookMatches(folders:Set<String>,ids:Set<String>) {select(SharedLibraryState.Shelf.NOTEBOOKS);notebooks.showMatches(folders,ids)}
    fun showBookMatches(ids:Set<String>) {
        select(SharedLibraryState.Shelf.BOOKS);if(annotationsView) showBookList()
        state.trash=false;bookMatches=ids
        bookMatchesBanner.first.visibility=VISIBLE
        bookMatchesBanner.second.text=resources.getQuantityString(R.plurals.search_matches_on_shelf,ids.size,ids.size)
        load(true)
    }
    private fun clearBookMatches(reload:Boolean=true) {
        if(bookMatches==null) return
        bookMatches=null;bookMatchesBanner.first.visibility=GONE;if(reload) load(true)
    }
    fun openFolder(folder:String?) {select(SharedLibraryState.Shelf.NOTEBOOKS);notebooks.navigateToFolder(folder)}
    private fun showBookList() {
        annotationsView=false;digest?.visibility=GONE
        for(part in listOfNotNull(status,rows)) part.visibility=VISIBLE
    }
    private fun load(reset:Boolean,delayMillis:Long=0,preserveScroll:Boolean=false) {
        if(annotationsView) {digest?.show();return}
        fetch?.cancel();val epoch=++generation
        if(reset)finishBookSelection()
        if(reset) {after=null;scanned=0;shown=0;bookAdapter.clear();if(!preserveScroll) {restoreScroll=false;state.bookScroll=0;state.bookItem=0;bookLayout.scrollToPositionWithOffset(0,0)}}
        filter.text=context.getString(R.string.shared_library_filter,context.getString(if(state.trash) R.string.shared_library_trash else R.string.shared_library_books))
        more.visibility=GONE;more.setText(R.string.shared_library_more);status.setText(R.string.shared_library_loading)
        val only=bookMatches;val trash=state.trash
        fetch=scope.launch {
            try {
                delay(delayMillis)
                var added=0
                do {
                    val page=books.list(after,32,includeDeleted=trash)
                    ensureActive();if(epoch!=generation) return@launch
                    scanned+=page.books.size
                    val matches=withContext(Dispatchers.Default) {page.books.filter {it.deleted==trash && (only==null || it.book.id in only)}}
                    for(book in matches) {bookAdapter.append(book);added++;shown++}
                    after=page.next
                    if(scanned>=4096 || shown>=256) {
                        status.text=context.getString(R.string.shared_library_limit,shown);more.visibility=GONE;return@launch
                    }
                    yield()
                } while(after!=null && added<(if(preserveScroll) state.bookRows.coerceIn(32,256) else 32))
                showCount(only,trash)
                restoreBookPosition(epoch)
            } catch(e:CancellationException) {throw e}
            catch(_:Exception) {if(epoch==generation) {status.setText(R.string.shared_library_failed);more.text=context.getString(R.string.shared_library_retry);more.visibility=VISIBLE}}
        }
    }
    /** Immediate feedback for a tap: opening a large book takes a moment, and e-ink shows no ripple. */
    fun showOpening(title:String) {status.text=context.getString(R.string.shared_library_opening,title)}
    fun openingFinished() {showCount(bookMatches,state.trash)}
    private fun showCount(only:Set<String>?,trash:Boolean) {
        status.text=if(shown==0) context.getString(when {
            only!=null -> R.string.shared_library_empty
            trash -> R.string.shared_library_trash_empty
            else -> R.string.shared_library_none
        }) else resources.getQuantityString(R.plurals.shared_library_count,shown,shown)
        more.visibility=if(after!=null) VISIBLE else GONE
    }
    /** Another device's rows landed. Re-query the rows already shown and update them in place,
     * keeping scroll position, instead of [changed]'s blank-and-refill. While books are being
     * selected the shelf stays as it is; the next change or reload catches up. */
    fun remoteChanged() {
        if(annotationsView || fetch?.isActive==true) {changed();return}
        if(selectingBooks) return
        val epoch=++generation
        val want=shown.coerceIn(32,256);val only=bookMatches;val trash=state.trash
        fetch=scope.launch {
            try {
                val rows=ArrayList<BookSnapshot>();var cursor:String?=null;var seen=0
                do {
                    val page=books.list(cursor,32,includeDeleted=trash)
                    ensureActive();if(epoch!=generation) return@launch
                    seen+=page.books.size
                    rows+=withContext(Dispatchers.Default) {page.books.filter {it.deleted==trash && (only==null || it.book.id in only)}}
                    cursor=page.next
                } while(cursor!=null && rows.size<want && seen<4096)
                bookAdapter.replace(rows);after=cursor;scanned=seen;shown=rows.size
                if(seen>=4096 || shown>=256) {status.text=context.getString(R.string.shared_library_limit,shown);more.visibility=GONE}
                else showCount(only,trash)
            } catch(e:CancellationException) {throw e}
            catch(_:Exception) {} // Keep the rows on screen; the next change or reload retries.
        }
    }
    private fun restoreBookPosition(epoch:Long) {
        if(restoreScroll && shown>0 && bookHost.visibility==VISIBLE) rows.post {
            if(epoch==generation && restoreScroll && bookHost.visibility==VISIBLE) {bookLayout.scrollToPositionWithOffset(state.bookItem,state.bookScroll);restoreScroll=false}
        }
    }
    private fun bookRow(book:BookSnapshot):View {
        val tiles=bookView==LibraryShelfView.TILES
        val row=LinearLayout(context).apply {
            orientation=if(tiles) VERTICAL else HORIZONTAL
            gravity=Gravity.CENTER_VERTICAL;background=frame();setPadding(inset,inset,inset,inset)
            layoutParams=FrameLayout.LayoutParams(-1,-2).apply {
                setMargins(if(tiles) gap/2 else 0,gap/2,if(tiles) gap/2 else 0,gap/2)
            }
        }
        val artwork=ImageView(context).apply {
            setImageResource(R.drawable.ic_notebook);setColorFilter(Color.BLACK)
            importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
            scaleType=ImageView.ScaleType.CENTER_INSIDE
        }
        if(tiles) {
            artwork.id=R.id.book_cover_thumbnail
            artwork.clearColorFilter()
            artwork.isEnabled=selectingBooks || book.contentReady && !book.deleted
            artwork.setOnClickListener {if(selectingBooks)toggleBookSelection(book.book.id) else if(artwork.isEnabled) {showOpening(SharedBookPresentation.title(book));onOpenBook(book.book.id,false)}}
            row.addView(artwork,LayoutParams(-1,pixels(if(compact) 128 else 200)))
            if(book.contentReady) covers.load(book.book.id,artwork)
        } else row.addView(artwork,LayoutParams(pixels(28),pixels(36)).apply {marginEnd=inset})
        val open=button(SharedBookPresentation.title(book)) {if(selectingBooks)toggleBookSelection(book.book.id) else {showOpening(SharedBookPresentation.title(book));onOpenBook(book.book.id,false)}}.apply {
            gravity=Gravity.START or Gravity.CENTER_VERTICAL;maxLines=3;ellipsize=TextUtils.TruncateAt.END
            isEnabled=selectingBooks || book.contentReady && !book.deleted;tag="book:${book.book.id}"
            LibrarySurfaceStyle.action(this,outlined=false,compact=compact)
            gravity=Gravity.START or Gravity.CENTER_VERTICAL
            setPadding(0,0,0,0)
            contentDescription=SharedBookPresentation.title(book)
        }
        val details=LinearLayout(context).apply {orientation=VERTICAL}
        val metadata=TextView(context).apply {
            val format=when(book.book.mediaType) {"application/epub+zip"->"EPUB";"application/pdf"->"PDF";else->"MOBI"}
            text=context.getString(if(book.deleted) R.string.shared_library_trashed else if(book.contentReady) R.string.shared_library_available else R.string.shared_library_pending,
                format,android.text.format.Formatter.formatShortFileSize(context,book.book.byteLength))
            EinkUiStyle.text(this,if(compact) R.dimen.library_compact_meta_text else R.dimen.eink_ui_meta_text);setPadding(0,0,0,pixels(3))
        }
        if(tiles) row.addView(open,LayoutParams(-1,-2))
        else {details.addView(open,LayoutParams(-1,-2));details.addView(metadata);row.addView(details,LayoutParams(0,-2,1f))}
        val options=button("⋯") {}.apply {contentDescription=context.getString(R.string.library_options_for,SharedBookPresentation.title(book));tag="actions:${book.book.id}"}
        if(selectingBooks) {
            options.text=if(book.book.id in selectedBooks) "✓" else "□"
            options.contentDescription=context.getString(R.string.library_select_book,SharedBookPresentation.title(book))
            options.isSelected=book.book.id in selectedBooks
        }
        options.setOnClickListener {
            if(selectingBooks) {toggleBookSelection(book.book.id);return@setOnClickListener}
            scope.launch {
            val target=com.aragonite.alexandria.core.reader.ReaderCollections.Target(com.aragonite.alexandria.core.reader.ReaderCollections.Kind.READER_BOOK,book.book.id)
            val starred=runCatching {books.memberships(listOf(target))[target]?.starred==true}.getOrDefault(false)
            val choices=mutableListOf<Pair<String,()->Unit>>()
            if(book.deleted) choices+=context.getString(R.string.shared_library_restore) to {mutate {books.setDeleted(UUID.randomUUID().toString(),book.book.id,false)}}
            else {
                if(book.contentReady) choices+=context.getString(R.string.shared_library_annotations) to {onOpenBook(book.book.id,true)}
                choices+=context.getString(R.string.shared_library_rename) to {rename(book)}
                choices+=context.getString(if(starred) R.string.tags_unstar_item else R.string.tags_star_item) to {
                    mutate {books.setStarred(UUID.randomUUID().toString(),target,!starred)}
                }
                choices+=context.getString(R.string.tags_title) to {com.aragonite.alexandria.app.notes.search.TagDialogs.pick(context,scope,books,target) {}}
                choices+=context.getString(R.string.shared_library_move_trash) to {
                    prompt=AlertDialog.Builder(context).setTitle(R.string.shared_library_move_trash).setMessage(SharedBookPresentation.title(book))
                        .setNegativeButton(R.string.shared_library_cancel,null).setPositiveButton(R.string.shared_library_move_trash) {_,_->
                            mutate {books.setDeleted(UUID.randomUUID().toString(),book.book.id,true);onBookChanged(book.book.id,true,null)}
                        }.show().also {NotebookLibraryDialogs.style(it)}
                }
            }
            menu(options,choices)
            }
        }
        if(tiles) {
            val footer=LinearLayout(context).apply {gravity=Gravity.CENTER_VERTICAL}
            footer.addView(metadata,LayoutParams(0,-2,1f));footer.addView(options,LayoutParams(pixels(44),controlHeight).apply {marginStart=gap})
            row.addView(footer,LayoutParams(-1,-2))
        } else row.addView(options,LayoutParams(pixels(44),controlHeight).apply {marginStart=gap})
        val select=View.OnLongClickListener {selectingBooks=true;toggleBookSelection(book.book.id);true}
        row.setOnLongClickListener(select);open.setOnLongClickListener(select);artwork.setOnLongClickListener(select)
        if(selectingBooks)row.setOnClickListener {toggleBookSelection(book.book.id)}
        return row
    }
    private fun toggleBookSelection(id:String) {
        if(!selectedBooks.add(id))selectedBooks.remove(id)
        bookSelection.visibility=VISIBLE
        bookSelection.text=context.getString(R.string.library_books_selected,selectedBooks.size)
        bookAdapter.restyle()
    }
    private fun finishBookSelection() {
        selectingBooks=false;selectedBooks.clear();bookSelection.visibility=GONE;bookAdapter.restyle()
    }
    private fun bookSelectionMenu() {
        val choices=mutableListOf<Pair<String,()->Unit>>()
        if(selectedBooks.isNotEmpty()) {
            val ids=selectedBooks.toSet();val deleted=!state.trash
            fun change() {mutate {
                books.setBooksDeleted(UUID.randomUUID().toString(),ids,deleted)
                ids.forEach {onBookChanged(it,deleted,null)}
            }}
            choices+=context.getString(if(deleted) R.string.shared_library_move_trash else R.string.shared_library_restore) to {
                if(!deleted)change() else {
                    prompt=AlertDialog.Builder(context).setTitle(R.string.shared_library_move_trash)
                        .setMessage(context.getString(R.string.library_selection_trash_warning,ids.size))
                        .setNegativeButton(R.string.shared_library_cancel,null)
                        .setPositiveButton(R.string.shared_library_move_trash) {_,_->change()}.show().also {NotebookLibraryDialogs.style(it)}
                }
            }
        }
        choices+=context.getString(R.string.library_finish_selection) to {finishBookSelection()}
        menu(bookSelection,choices)
    }
    private fun menu(anchor:View,choices:List<Pair<String,()->Unit>>,heading:Int=R.string.library_book_menu_heading,selectedLabel:String?=null) {
        popup?.dismiss();val content=LinearLayout(context).apply {orientation=VERTICAL;setPadding(gap,gap,gap,gap)}
        val panel=ScrollView(context).apply {addView(content)}
        val window=PopupWindow(LibrarySurfaceStyle.popupFrame(panel),pixels(320).coerceAtMost(width-inset*2),-2,true).apply {
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));isOutsideTouchable=true;elevation=0f;inputMethodMode=PopupWindow.INPUT_METHOD_NOT_NEEDED
        }
        content.addView(TextView(context).apply {
            setText(heading);EinkUiStyle.text(this,R.dimen.eink_ui_meta_text,medium=true)
            setPadding(gap,0,gap,gap/2)
        })
        content.addView(View(context).apply {setBackgroundColor(Color.BLACK)},LayoutParams(-1,EinkUiStyle.borderPixels(context)))
        for((label,action) in choices) content.addView(button(label) {window.dismiss();action()}.apply {
            LibrarySurfaceStyle.action(this,outlined=false,compact=compact,
                icon=if(label==selectedLabel) R.drawable.ic_check_circle else null)
            isSelected=label==selectedLabel
            gravity=Gravity.START or Gravity.CENTER_VERTICAL
        },LayoutParams(-1,-2))
        popup=window;window.showAsDropDown(anchor,0,0,Gravity.END)
    }
    private fun rename(book:BookSnapshot) {
        val input=EditText(context).apply {setSingleLine(true);setText(SharedBookPresentation.title(book));filters=arrayOf(android.text.InputFilter.LengthFilter(4096));LibrarySurfaceStyle.input(this)}
        val dialog=AlertDialog.Builder(context).setTitle(R.string.shared_library_rename).setView(input)
            .setNegativeButton(R.string.shared_library_cancel,null).setPositiveButton(R.string.shared_library_apply,null).create()
        prompt=dialog;dialog.setOnShowListener {dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val title=input.text.toString().trim();if(title.isEmpty()) {input.error=context.getString(R.string.shared_library_name_required);return@setOnClickListener}
            dialog.dismiss();mutate {books.rename(UUID.randomUUID().toString(),book.book.id,title);onBookChanged(book.book.id,false,title)}
        }};dialog.show();NotebookLibraryDialogs.style(dialog)
    }
    private fun mutate(action:suspend ()->Unit) {scope.launch {
        try {action();load(true)} catch(e:CancellationException) {throw e}
        catch(_:Exception) {status.setText(R.string.shared_library_failed)}
    }}
    fun remember() {
        dismissNotebookPrompt()
        hideKeyboard()
        if(!restoreScroll) {
            state.bookItem=bookLayout.findFirstVisibleItemPosition().coerceAtLeast(0)
            state.bookScroll=bookLayout.findViewByPosition(state.bookItem)?.top ?: 0;state.bookRows=shown
        }
        if(notebooks.isShowing) state.notebooks=notebooks.browsePosition()
        popup?.dismiss();prompt?.dismiss()
    }
    private fun hideKeyboard() {
        (context.getSystemService(Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager)
            ?.hideSoftInputFromWindow(windowToken,0)
    }
    fun close() {remember();generation++;scope.cancel();covers.close();notebooks.hide()}
}
