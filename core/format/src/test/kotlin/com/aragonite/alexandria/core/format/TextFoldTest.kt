package com.aragonite.alexandria.core.format

import org.junit.Assert.assertEquals
import org.junit.Test

class TextFoldTest {
    @Test fun foldsAccentsCaseAndCompatibilityForms() {
        assertEquals("cafe noel", TextFold.fold("Café NOËL"))
        assertEquals("office", TextFold.fold("Oﬃce"))
        assertEquals("abc", TextFold.fold("ＡＢＣ"))
        assertEquals("istanbul", TextFold.fold("İstanbul"))
    }

    @Test fun termsDropBlanks() {
        assertEquals(listOf("tête", "a").map(TextFold::fold), TextFold.terms("  Tête \t A  "))
        assertEquals(emptyList<String>(), TextFold.terms("   "))
    }
}
