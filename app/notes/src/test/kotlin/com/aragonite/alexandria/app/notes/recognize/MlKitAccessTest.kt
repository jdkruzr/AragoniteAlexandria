package com.aragonite.alexandria.app.notes.recognize

import android.Manifest
import com.aragonite.alexandria.core.ink.Stroke
import com.aragonite.alexandria.core.ink.StrokePoint
import kotlinx.coroutines.runBlocking
import org.junit.Test
import kotlin.test.*

class MlKitAccessTest {
    private val permissions = setOf(Manifest.permission.INTERNET, Manifest.permission.ACCESS_NETWORK_STATE)
    private val message = "Recognition unavailable in this build"
    private fun access(granted: Set<String>) = MlKitAccess({ it in granted }, { message })
    private val ink = listOf(Stroke(points = listOf(StrokePoint(10, 20, 500, 1L))))

    @Test fun `either missing permission rejects SDK access`() {
        for (missing in permissions) {
            assertEquals(message, assertFailsWith<IllegalStateException> {
                access(permissions - missing).requireAvailable()
            }.message)
        }
        assertFailsWith<IllegalStateException> { access(emptySet()).requireAvailable() }
    }

    @Test fun `declared permissions suffice without any connectivity check`() {
        val checked = mutableSetOf<String>()
        MlKitAccess({ checked += it; true }, { error("Available") }).requireAvailable()
        assertEquals(permissions, checked)
    }

    @Test fun `model manager construction is SDK free even in an enabled build`() {
        RecognitionModelManager(access(permissions)) { error("Must remain lazy") }.requireAvailable()
    }

    @Test fun `all model operations reject restricted builds before SDK initialization`() = runBlocking {
        for (missing in permissions) {
            var sdkCalls = 0
            val manager = RecognitionModelManager(access(permissions - missing)) {
                sdkCalls++
                error("SDK must not start")
            }
            assertFalse(manager.isDownloaded("en-US"))
            var progressCalls = 0
            val download = manager.download("en-US") { progressCalls++ }
            assertIs<IllegalStateException>(download.exceptionOrNull())
            assertEquals(message, download.exceptionOrNull()?.message)
            assertEquals(0, progressCalls)
            val delete = manager.delete("en-US")
            assertIs<IllegalStateException>(delete.exceptionOrNull())
            assertEquals(message, delete.exceptionOrNull()?.message)
            assertEquals(emptyList(), manager.installedLanguages())
            assertEquals(0, sdkCalls)
        }
    }

    @Test fun `nonempty handwriting returns permission failure before SDK creation`() = runBlocking {
        for (missing in permissions) {
            val recognizer = MlKitRecognizer(access(permissions - missing))
            try {
                val error = recognizer.recognize(ink, "en-US").exceptionOrNull()
                assertIs<RecognizerError.Unknown>(error)
                assertEquals(message, error.message)
            } finally { recognizer.close() }
        }
    }

    @Test fun `empty handwriting remains a successful no-op without permissions`() = runBlocking {
        val recognizer = MlKitRecognizer(access(emptySet()))
        try {
            assertEquals("", recognizer.recognize(emptyList(), "en-US").getOrThrow().text)
        } finally { recognizer.close() }
    }
}
