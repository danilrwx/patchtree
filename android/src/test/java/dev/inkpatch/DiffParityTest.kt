package dev.inkpatch

import org.junit.Assert.*
import org.junit.Test

class DiffParityTest {
    @Test
    fun wordMarksFromExtension() {
        val marks = wordDiff("const x = 1", "const x = 2")!!
        assertEquals(listOf(10..10), marks.removed)
        assertEquals(listOf(10..10), marks.added)
        assertNull(wordDiff("aaaa", "zzzz zzzz zzzz"))
        assertNull(wordDiff("a ".repeat(110), "b ".repeat(110)))
        val unicode = wordDiff("\tval x = 🌿", "\tval x = 🌱")!!
        assertEquals("🌱", "\tval x = 🌱".substring(unicode.added.single()))
        assertEquals(listOf(4..7), wordDiff("run(old1)", "run(new1)")!!.added)
    }

    @Test
    fun noNewlineAndMixedChanges() {
        val text = "@@ -1,2 +1,2 @@\n-a\n\\ No newline at end of file\n+b\n-c\n+d"
        val part = DiffPart(Patch("x", "x", text))
        assertEquals(3, part.pairs.size)
        assertEquals(1, part.pairs.sourceAt(1))
        assertEquals(3, part.pairs.sourceAt(1, true))
        assertEquals(4, part.pairs.sourceAt(2))
        assertEquals(5, part.pairs.sourceAt(2, true))
        assertFalse(part.fullWidth)
        assertTrue(DiffPart(Patch("x", "x", "@@ -0,0 +1 @@\n+x")).fullWidth)
        assertTrue(DiffPart(Patch("x", "x", "@@ -1 +0,0 @@\n-x")).fullWidth)
    }

    @Test
    fun findInFoldedFileKeepsNewSideInBothLayouts() {
        val p = Patch("x", "x", "@@ -1 +1 @@ func target\n-old\n+\tcall(target)")
        val parts = listOf(DiffPart(p), DiffPart(p))
        val layout = DiffLayout(parts, setOf(1)).columns(true).setClosed(1, false)
        val hit = layout.parsed(1).firstMatch("TARGET")!!
        assertEquals(2, hit.first)
        assertEquals(6..11, hit.second)
        val visual = layout.row(1, hit.first) - layout.starts[1] - 1
        assertEquals(2, layout.sourceAt(1, visual, true))
        assertEquals(1, layout.sourceAt(1, visual, false))
        assertEquals(325, readingAnchor(1000, 100))
        assertEquals(0f, revealX(10f, 40f, 500), 0f)
        assertEquals(775f, revealX(1000f, 1050f, 500), 0f)
    }
}
