package dev.inkpatch

import org.junit.Assert.*
import org.junit.Test

class ContextTest {
    private val patch = Patch("a", "b", "@@ -2 +2,2 @@\n-b\n+B\n+C\n@@ -4 +5 @@\n-d\n+D")
    private val raw = "a\nB\nC\nc\nD\ne\n"

    @Test
    fun fullKeepsBothCoordinatesAndStats() {
        val part = DiffPart(patch, patch.expand(raw, emptySet(), true))
        val layout = DiffLayout(listOf(part), emptySet(), split = true)
        val rows = layout.parsed(0).lines
        assertEquals(6, layout.count(0))
        assertEquals(Line(3, 4, ' ', "c"), rows[layout.sourceAt(0, 3)])
        assertEquals(Line(5, 6, ' ', "e"), rows.last())
        assertEquals(patch.fingerprint, part.fingerprint)
        assertEquals(LineStats(3, 2), part.stats)
        assertTrue(layout.parsed(0).sections.isEmpty())
    }

    @Test
    fun individualGapsKeepOriginalHeaders() {
        val rows = patch.expand(raw, setOf(1), false).rows
        assertEquals(listOf("c"), rows.lines.filter { it.sign == ' ' }.map { it.text })
        assertEquals(2, rows.sections.size)
        assertEquals("e", patch.expand(raw, setOf(2), false).rows.lines.last().text)
    }

    @Test
    fun zeroLengthRangesAndNoFinalNewline() {
        val p = Patch("a", "a", "@@ -1,0 +2 @@\n+X\n@@ -3 +3,0 @@\n-c")
        val rows = p.expand("a\nX\nb\nd", emptySet(), true).rows.lines
        assertEquals(Line(4, 4, ' ', "d"), rows.last())
        assertEquals(Line(2, 3, ' ', "b"), rows[2])
    }

    @Test(expected = IllegalStateException::class)
    fun staleFileRejected() {
        patch.expand(raw.replace("B", "old"), emptySet(), true)
    }

    @Test
    fun demoContext() {
        val demo = Demo()
        val entry = demo.inbox(1).first()
        val review = demo.read(entry)
        val patch = review.files.first()
        assertTrue(
            patch
                .expand(demo.file(entry, review.head, patch.path), emptySet(), true)
                .rows
                .lines
                .any { it.text == "type A struct{}" }
        )
    }
}
