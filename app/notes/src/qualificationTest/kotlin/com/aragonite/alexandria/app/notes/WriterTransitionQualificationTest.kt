package com.aragonite.alexandria.app.notes

import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.view.View
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.aragonite.alexandria.core.format.NotebookRepository
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID
import java.util.concurrent.Executors

class WriterTransitionQualificationTest {
    @Test fun pageBrowserRefreshesOnceWhenReadyAndNeverAfterReturningToInk()=runBlocking<Unit> {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val main=Handler(Looper.getMainLooper())
        val store=NotebookStore(repoProvider={NotebookRepository.openIsolatedQualification(context,"writer-transitions-${UUID.randomUUID()}")},
            executor=Executors.newSingleThreadExecutor(),poster={main.post(it)},qualifyReaderStorage=true)
        var scenario:ActivityScenario<WriterHostQualificationActivity>?=null
        suspend fun waitFor(test:()->Boolean)=withTimeout(15000) {while(!withContext(Dispatchers.Main) {test()}) delay(30)}
        try {
            store.readerIdentity();val notebook=store.syncCurrentNotebookId()
            ReaderHostQualificationSession.store=store
            scenario=ActivityScenario.launch(Intent(context,WriterHostQualificationActivity::class.java)
                .putExtra(WriterHostQualificationActivity.NOTEBOOK,notebook))
            lateinit var writer:WriterHostQualificationActivity
            scenario.onActivity {writer=it}
            waitFor {writer.hasWindowFocus() && writer.findViewById<View>(R.id.page_indicator)?.isShown==true}
            // Open/close twice: no duplicate cleanup from ordinary invalidations or old loaders.
            repeat(2) {
                val before=withContext(Dispatchers.Main) {writer.completedUiTransitionRefreshes}
                withContext(Dispatchers.Main) {writer.findViewById<View>(R.id.page_indicator).performClick()}
                waitFor {writer.completedUiTransitionRefreshes==before+1}
                withContext(Dispatchers.Main) {repeat(4) {writer.findViewById<View>(android.R.id.content).invalidate()}}
                delay(300)
                withContext(Dispatchers.Main) {
                    assertEquals(before+1,writer.completedUiTransitionRefreshes)
                    @Suppress("DEPRECATION")
                    writer.onBackPressed()
                }
                delay(400)
                withContext(Dispatchers.Main) {assertEquals("Ink return must use reconciliation, not overlay GC",before+1,writer.completedUiTransitionRefreshes)}
            }
            val before=withContext(Dispatchers.Main) {writer.completedUiTransitionRefreshes}
            withContext(Dispatchers.Main) {
                writer.findViewById<View>(R.id.page_indicator).performClick()
                @Suppress("DEPRECATION")
                writer.onBackPressed()
            }
            delay(500)
            withContext(Dispatchers.Main) {assertEquals("An abandoned Pages load must not refresh the Writer",before,writer.completedUiTransitionRefreshes)}
        } finally {scenario?.close();ReaderHostQualificationSession.store=null;store.shutdown()}
    }
}
