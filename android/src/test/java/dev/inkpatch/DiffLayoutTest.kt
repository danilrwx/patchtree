package dev.inkpatch

import org.junit.Assert.*
import org.junit.Test

class DiffLayoutTest {
    @Test
    fun splitMapsUnequalReplacementsAndKeepsCoordinates() {
        val patch =
            Patch(
                "old.go",
                "new.go",
                "@@ -1,3 +1,4 @@\n before\n-old\n+new\n+extra\n after\n@@ -10,2 +11 @@\n-a\n-b\n+c",
            )
        val flat = DiffLayout(listOf(DiffPart(patch)), emptySet())
        val split = flat.columns(true)
        assertEquals(8, split.count(0))
        assertEquals(listOf(0, 1, 2, 4, 5, 6, 7, 8), (0 until 8).map { split.sourceAt(0, it) })
        assertEquals(
            listOf(0, 1, 3, 4, 5, 6, 9, 8),
            (0 until 8).map { split.sourceAt(0, it, true) },
        )
        assertEquals(split.row(0, 2), split.row(0, 3))
        assertEquals(split.row(0, 7), flat.remap(flat.row(0, 9), split))
        assertEquals(flat.row(0, 8), split.remap(split.row(0, 8), flat))
        assertTrue(split.showing(0).toggle(0).split)
    }

    @Test
    fun changedSignatureUsesSelectedRevision() {
        val patch = Patch("old.go", "new.go", "@@ -1 +1 @@\n-func run() {}\n+func run(arg int) {}")
        val review = Demo().read(Entry("demo", 1, "test")).copy(files = listOf(patch))
        val lines = patch.lines()
        val base = review.pointAt("demo", patch.commentRange(lines, 1, 1, true)!!, 5)
        val head = review.pointAt("demo", patch.commentRange(lines, 2, 2, false)!!, 5)
        assertEquals(review.base, base.sha)
        assertEquals(review.head, head.sha)
        assertEquals("new.go", head.path)
        assertTrue(patch.matchesRevision(listOf("func run(arg int) {}"), false))
        assertFalse(patch.matchesRevision(listOf("func run() {}"), false))
        assertTrue(patch.matchesRevision(listOf("func run() {}"), true))
    }

    @Test
    fun singleFilePreservesLocationAndFolds() {
        val parts = List(4) { DiffPart(Patch("a", "a", "@@ -1 +1 @@\n-old\n+new")) }
        val all = DiffLayout(parts, setOf(0))
        val one = all.showing(2)
        assertEquals(2..2, one.visibleFiles)
        assertEquals(2, one.fileAt(0))
        assertEquals(3, all.remap(all.row(2, 2), one))
        assertEquals(all.row(2, 2), one.remap(3, one.showing(null)))
        assertSame(all.parsed(2), one.parsed(2))
        val folded = one.toggle(2)
        assertEquals(0, one.remap(3, folded))
        assertEquals(setOf(0, 2), folded.showing(3).showing(null).closed)
        assertEquals(3, folded.showing(3).fileAt(1))
    }

    @Test
    fun viewedFilesRestoreAndKeepReadingPosition() {
        val parts =
            listOf("go.sum", "a.go", "b.go").map {
                DiffPart(Patch(it, it, "@@ -1 +1 @@\n-old\n+new"))
            }
        val open = DiffLayout(parts, emptySet()).withViewed(emptySet())
        val viewed = open.withViewed(setOf(parts[1].fingerprint))
        assertEquals(setOf(0, 1), viewed.closed)
        assertEquals(setOf(0), open.withViewed(setOf(parts[1].fingerprint), false).closed)
        assertSame(viewed, viewed.setClosed(1, true))
        assertEquals(viewed.starts[1], open.remap(open.row(1, 2), viewed))
        assertEquals(viewed.row(2, 1), open.remap(open.row(2, 1), viewed))
        assertEquals(open.closed, viewed.setClosed(1, false).closed)
    }

    @Test
    fun largeReviewReleasesOldRowsAndReusesCurrentFile() {
        val parts = List(181) { DiffPart(Patch("a", "a", "@@ -1 +1 @@\n-old\n+new")) }
        val feed = DiffLayout(parts, emptySet())
        val first = feed.parsed(0)
        for (i in parts.indices) assertEquals(3, feed.parsed(i).lines.size)
        val current = feed.parsed(180)
        assertSame(current, feed.toggle(1).parsed(180))
        val again = feed.parsed(0)
        assertNotSame(first, again)
        assertEquals(first.lines, again.lines)
        val huge =
            DiffLayout(List(2) { DiffPart(Patch("b", "b", "+line\n".repeat(1700))) }, emptySet())
        val before = huge.parsed(0)
        huge.parsed(1)
        assertNotSame(before, huge.parsed(0))
    }

    @Test
    fun closedFilesKeepTheirHeadersAndShiftFollowingRows() {
        val raw = "@@ -1 +1 @@\n-old\n+new"
        val parts = listOf("go.sum", "src/a.go", "src/b.go").map { DiffPart(Patch(it, it, raw)) }
        assertTrue(parts.first().generated)
        assertFalse(parts.last().generated)
        val feed = DiffLayout(parts, setOf(0))
        assertArrayEquals(intArrayOf(0, 1, 5), feed.starts)
        assertEquals(2, feed.fileAt(feed.row(2, 1)))
        assertEquals(1, feed.fileAt(4))
        val closed = feed.toggle(1)
        assertEquals(2, closed.starts[2])
        assertEquals(1, closed.fileAt(1))
        assertEquals(2, closed.fileAt(2))
        assertArrayEquals(feed.starts, closed.toggle(1).starts)
    }
}
