package dev.inkpatch

import org.junit.Assert.*
import org.junit.Test

class MarkdownTest {
    @Test
    fun previewStopsAtFirstParagraph() {
        val text = summary("Ada · **Read** returns an error.\n\n> Next block")
        assertEquals("Read returns an error.", text.text)
        assertTrue(text.spanStyles.isNotEmpty())
    }

    @Test
    fun codeAndLinksAreLocal() {
        val tick = 96.toChar()
        val content =
            markdown(
                "${tick}load()${tick} [source](https://example.invalid) ![alt](https://invalid.invalid/pixel)"
            )
        assertTrue(content.text.contains("load()"))
        assertTrue(content.text.contains("source (https://example.invalid)"))
        assertFalse(content.text.contains("pixel"))
        assertTrue(content.spanStyles.size >= 2)
    }
}
