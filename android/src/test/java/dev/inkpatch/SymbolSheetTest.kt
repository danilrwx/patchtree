package dev.inkpatch

import org.junit.Assert.*
import org.junit.Test

class SymbolSheetTest {
    @Test
    fun exactWinsOverSameNameCandidates() {
        val tags = listOf(Tag("Run", 4), Tag("Run", 5))
        val exact = listOf(Destination("other.go", 8, 5, true))
        assertEquals(exact, symbolTargets(exact, tags, "reader.go", "Run"))
        val options = symbolTargets(emptyList(), tags, "reader.go", "Run")
        assertEquals(listOf(4, 5), options.map { it.line })
        assertTrue(options.none { it.exact })
        assertTrue(symbolTargets(emptyList(), tags, "reader.go", "Missing").isEmpty())
    }

    @Test
    fun searchPreservesRenameAndWholeIdentifiers() {
        val patch =
            Patch("before.go", "after.go", "@@ -4,2 +6,2 @@\n-旧.Run()\n+🌿 Run()\n Runner()")
        val results = findName(listOf(patch), "Run")
        assertEquals(
            listOf("before.go:4  ·  base", "after.go:6  ·  head"),
            results.map { it.location },
        )
        results.forEach { assertEquals("Run", it.text.substring(it.range)) }
    }
}
