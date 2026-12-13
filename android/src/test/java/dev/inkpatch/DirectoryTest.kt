package dev.inkpatch

import org.junit.Assert.*
import org.junit.Test

class DirectoryTest {
    @Test
    fun lookupStaysInSelectedDirectoryAndRevision() {
        for (gh in listOf(false, true)) {
            val api =
                Api(
                    gh,
                    Transport { url, _, method ->
                        assertEquals("GET", method)
                        assertTrue(url.contains("ref=base123"))
                        assertTrue(url.contains(if (gh) "/contents/pkg" else "path=pkg"))
                        val type = if (gh) "file" else "blob"
                        listOf(
                                "pkg/current.go",
                                "pkg/b.go",
                                "other/c.go",
                                "pkg/sub/d.go",
                                "pkg/a_test.go",
                                "pkg/a.md",
                            )
                            .joinToString(",", "[", "]") { """{"type":"$type","path":"$it"}""" }
                    },
                )
            assertEquals(
                listOf("pkg/b.go"),
                api.siblings(Entry("team/repo", 7, "title"), "base123", "pkg/current.go"),
            )
        }
    }
}
