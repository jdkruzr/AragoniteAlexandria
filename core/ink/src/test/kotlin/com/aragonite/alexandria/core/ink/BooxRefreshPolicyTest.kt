package com.aragonite.alexandria.core.ink

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BooxRefreshPolicyTest {
    @Test
    fun `gray-bearing marker tools require accurate color settling`() {
        assertTrue(BooxRefreshPolicy.needsAccurateColor(BrushKind.TRANSLUCENT_MARKER))
        assertTrue(BooxRefreshPolicy.needsAccurateColor(BrushKind.HIGHLIGHTER))
        assertFalse(BooxRefreshPolicy.needsAccurateColor(BrushKind.MARKER))
        assertFalse(BooxRefreshPolicy.needsAccurateColor(BrushKind.FOUNTAIN))
    }
}
