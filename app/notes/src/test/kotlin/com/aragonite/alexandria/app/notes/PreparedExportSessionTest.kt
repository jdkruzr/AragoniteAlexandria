package com.aragonite.alexandria.app.notes

import com.aragonite.alexandria.core.format.NotebookMeta
import com.aragonite.alexandria.core.format.PageMeta
import com.aragonite.alexandria.core.format.PageTemplate
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PreparedExportSessionTest {
    @get:Rule val tmp=TemporaryFolder()
    private fun book()=ExportNotebookSnapshot(NotebookMeta("n","Round Things",1,1),10000,13000,
        listOf(ExportPageSnapshot(PageMeta("p",1),emptyList(),emptyList(),PageTemplate.BLANK,5)))
    private fun notebookJob(ids:Set<String>,format:ExportFormat,snapshots:suspend (Set<String>)->List<ExportNotebookSnapshot> = {listOf(book())},
        render:(ExportFormat,List<ExportNotebookSnapshot>,OutputStream)->Unit={_,_,out->out.write(1)}):ExportJob=notebookExportJob(ids,format,snapshots,render)
    private suspend fun ready(session:PreparedExportSession)=withTimeout(5000) {
        (session.state.first {it is PreparedExportSession.State.Ready} as PreparedExportSession.State.Ready).ticket
    }
    @Test fun `one frozen export survives a picker handoff and accepts its result only once`()=runBlocking {
        val directory=tmp.newFolder()
        var source="original"
        val session=PreparedExportSession(directory)
        try {
            assertTrue(session.start(notebookJob(setOf("n"),ExportFormat.PDF,render={_,_,out->out.write(source.toByteArray())})))
            assertFalse(session.start(notebookJob(setOf("n"),ExportFormat.SVG)))
            val ticket=ready(session)
            source="edited later"
            assertTrue(session.claim(ticket));assertFalse(session.claim(ticket))
            assertFalse(session.picked("foreign") {error("Must not open destination")})
            val output=ByteArrayOutputStream()
            assertTrue(session.picked(ticket.id) {output})
            assertFalse(session.picked(ticket.id) {error("Duplicate result")})
            val finished=withTimeout(5000) {session.state.first {it is PreparedExportSession.State.Finished}}
            assertEquals("original",output.toString())
            assertTrue(session.acknowledge(finished));assertFalse(session.acknowledge(finished))
        } finally {session.close()}
        assertTrue(directory.listFiles()!!.isEmpty())
    }
    @Test fun `picker cancel and owner shutdown clean private artifacts without writing`()=runBlocking {
        val directory=tmp.newFolder()
        val session=PreparedExportSession(directory)
        session.start(notebookJob(setOf("n"),ExportFormat.SVG))
        val ticket=ready(session);session.claim(ticket);session.picked(ticket.id,null)
        withTimeout(5000) {session.state.first {it==PreparedExportSession.State.Idle}}
        session.start(notebookJob(setOf("n"),ExportFormat.SVG));ready(session)
        session.close()
        assertTrue(directory.listFiles()!!.isEmpty())
        assertFalse(session.start(notebookJob(setOf("n"),ExportFormat.PDF)))
    }
    @Test fun `failed preparation never opens picker and partial writes are reported`()=runBlocking {
        val broken=PreparedExportSession(tmp.newFolder())
        try {
            broken.start(notebookJob(setOf("missing"),ExportFormat.PDF,{emptyList()}))
            val failed=withTimeout(5000) {broken.state.first {it is PreparedExportSession.State.Failed}} as PreparedExportSession.State.Failed
            assertFalse(failed.destinationMayBePartial)
            assertTrue(broken.acknowledge(failed))
            broken.start(notebookJob(emptySet(),ExportFormat.PDF))
            assertTrue(withTimeout(5000) {broken.state.first {it is PreparedExportSession.State.Failed}} is PreparedExportSession.State.Failed)
        } finally {broken.close()}
        val directory=tmp.newFolder()
        val session=PreparedExportSession(directory)
        try {
            session.start(notebookJob(setOf("n"),ExportFormat.PDF,render={_,_,out->out.write(ByteArray(128*1024))}))
            val ticket=ready(session);session.claim(ticket)
            session.picked(ticket.id) {object:OutputStream() {override fun write(b:Int) {throw IOException("Full destination")}}}
            val failed=withTimeout(5000) {session.state.first {it is PreparedExportSession.State.Failed}} as PreparedExportSession.State.Failed
            assertTrue(failed.destinationMayBePartial)
        } finally {session.close()}
        assertTrue(directory.listFiles()!!.isEmpty())
    }
}
