package com.aragonite.alexandria.app.notes

import androidx.test.platform.app.InstrumentationRegistry
import com.aragonite.alexandria.core.format.NotebookRepository
import com.aragonite.alexandria.core.format.search.SearchDocKind
import com.aragonite.alexandria.core.format.search.SearchQuery
import com.aragonite.alexandria.core.ink.TextBox
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID
import java.util.concurrent.Executors

/** Framework SQLite on the device under test: which FTS mode it gets, and that triggers keep it fresh. */
class SearchIndexQualificationTest {
    private val context get()=InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun deviceIndexFindsNewTextAndRecordsItsMode()=runBlocking<Unit> {
        val id="search-${UUID.randomUUID()}"
        val store=NotebookStore(repoProvider={NotebookRepository.openIsolatedQualification(context,id)},
            executor=Executors.newSingleThreadExecutor(),poster={it.run()},qualifyReaderStorage=true)
        try {
            val notebook=CompletableDeferred<String>().also {d->store.createNotebook("Quince Ledger",pageWidth=10000,pageHeight=13333) {d.complete(it)}}.await()
            CompletableDeferred<EditorPageSnapshot>().also {d->store.switchNotebook(notebook) {d.complete(it)}}.await()
            val indexer=store.searchIndexer(context)
            store.resumeReaderWork()
            val mode=indexer.status.value.mode
            android.util.Log.i("SearchIndexQualification","device=${android.os.Build.MODEL} sqlite mode=$mode")
            InstrumentationRegistry.getInstrumentation().sendStatus(0,android.os.Bundle().apply {putString("searchMode",mode.name)})
            withTimeout(20000) {indexer.status.first {it.ready && it.pending==0L}}
            assertEquals(listOf("notebook:$notebook"),indexer.search(SearchQuery("quince")).results.map {it.doc.key})

            store.saveTextBox(TextBox(id="box-$id",x=0,y=0,width=100,height=50,text="Persimmon café",fontName="Roboto-Regular.ttf",fontSize=32))
            val hit=withTimeout(20000) {
                var found=emptyList<String>()
                while(found.isEmpty()) {delay(200);found=indexer.search(SearchQuery("cafe persim",kinds=setOf(SearchDocKind.PAGE))).results.map {it.doc.containerTitle}}
                found
            }
            assertEquals(listOf("Quince Ledger"),hit)
        } finally {store.pauseReaderWork();store.shutdown()}
    }
}
