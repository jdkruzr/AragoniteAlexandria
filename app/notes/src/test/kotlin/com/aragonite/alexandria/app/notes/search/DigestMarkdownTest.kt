package com.aragonite.alexandria.app.notes.search

import com.aragonite.alexandria.core.format.search.SearchDoc
import com.aragonite.alexandria.core.format.search.SearchDocKind
import org.junit.Assert.*
import org.junit.Test

class DigestMarkdownTest {
    private val book = "b".repeat(64)
    private val text = DigestText({ "Digest: $it" }, "Exported today · 2 annotations", "Starred", "Open in Alexandria", "Handwriting", "Not yet recognized")
    private fun doc(id: String, chapter: String, quote: String = "", body: String = "", sub: String = "note", starred: Boolean = false) =
        SearchDoc(SearchDocKind.ANNOTATION, id, book, "Margins", chapter, id, 86_400_000, "", body = body, quote = quote, subkind = sub, starred = starred)

    @Test fun goldenDigestGroupsByBookAndChapter() {
        val md = DigestMarkdown.build("Margins", text, listOf(
            DigestEntry(doc("h", "One", quote = "Write *here*.", sub = "highlight"), listOf("Field Work")),
            DigestEntry(doc("n", "One", starred = true), emptyList(), image = "n.png"),
            DigestEntry(doc("s", "Two", body = "#1 idea"), emptyList())), { "1970-01-02" })
        assertEquals("""
            # Digest: Margins

            _Exported today · 2 annotations_

            ## Margins

            ### One

            > Write \*here\*.

            #Field-Work · 1970-01-02 · [Open in Alexandria](alexandria://book/$book/annotation/h)

            ---

            ![Handwriting](images/n.png)

            _Not yet recognized_

            ★ Starred · 1970-01-02 · [Open in Alexandria](alexandria://book/$book/annotation/n)

            ---

            ### Two

            \#1 idea

            1970-01-02 · [Open in Alexandria](alexandria://book/$book/annotation/s)

            ---

        """.trimIndent() + "\n", md)
    }

    @Test fun fileStemsAreSafe() {
        assertEquals("A Book Part 2", DigestMarkdown.fileStem("A Book: Part/2"))
        assertEquals("Digest", DigestMarkdown.fileStem("///"))
    }
}
