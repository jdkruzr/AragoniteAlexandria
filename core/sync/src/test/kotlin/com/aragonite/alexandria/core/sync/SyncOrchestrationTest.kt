package com.aragonite.alexandria.core.sync

import org.junit.Test
import kotlin.test.assertEquals

/** Pure orchestration decisions used by the trigger layer: retry backoff. */
class SyncOrchestrationTest {

    @Test
    fun `backoff grows exponentially and is capped`() {
        assertEquals(1_000L, SyncBackoff.delayMillis(0, baseMs = 1_000, capMs = 60_000))
        assertEquals(2_000L, SyncBackoff.delayMillis(1, baseMs = 1_000, capMs = 60_000))
        assertEquals(4_000L, SyncBackoff.delayMillis(2, baseMs = 1_000, capMs = 60_000))
        assertEquals(60_000L, SyncBackoff.delayMillis(20, baseMs = 1_000, capMs = 60_000), "capped, no overflow")
    }
}
