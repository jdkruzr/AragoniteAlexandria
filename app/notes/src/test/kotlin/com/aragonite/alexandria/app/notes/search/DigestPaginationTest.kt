package com.aragonite.alexandria.app.notes.search

import com.aragonite.alexandria.app.notes.search.DigestPagination.Slice
import org.junit.Assert.assertEquals
import org.junit.Test

class DigestPaginationTest {
    @Test fun blocksFlowSpillAndTallOnesSlice() {
        assertEquals(listOf(Slice(0, 0, 0, 0, 40), Slice(1, 0, 50, 0, 40), Slice(2, 1, 0, 0, 30)),
            DigestPagination.place(listOf(40, 40, 30), 100, 10))
        // A 250-tall block after a short one starts a fresh page and spans three.
        assertEquals(listOf(Slice(0, 0, 0, 0, 20), Slice(1, 1, 0, 0, 100), Slice(1, 2, 0, 100, 200), Slice(1, 3, 0, 200, 250)),
            DigestPagination.place(listOf(20, 250), 100, 10))
    }
}
