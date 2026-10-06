package com.aragonite.alexandria.core.format

import java.text.Normalizer
import java.util.Locale

// pattern: Functional Core
/**
 * Accent- and case-insensitive text key shared by every library search path (shelf titles,
 * reader annotations, the global index and tag names): NFKD, strip combining marks, lowercase
 * in the root locale. Compatibility decomposition also folds ligatures and full-width forms.
 */
object TextFold {
    private val marks = Regex("\\p{M}+")
    private val spaces = Regex("\\s+")

    fun fold(text: String): String =
        Normalizer.normalize(text, Normalizer.Form.NFKD).replace(marks, "").lowercase(Locale.ROOT)

    /** Folded, whitespace-separated query terms with blanks dropped. */
    fun terms(query: String): List<String> = fold(query).trim().split(spaces).filter { it.isNotEmpty() }
}
