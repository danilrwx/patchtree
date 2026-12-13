package dev.inkpatch

import org.junit.Assert.*
import org.junit.Test

class GoImportTest {
    @Test
    fun resolvesLocalAndSiblingModules() {
        val modules =
            mapOf(
                "test/e2e/go.mod" to "module example.org/p/test/e2e",
                "api/go.mod" to "module example.org/p/api",
            )
        fun dir(dep: String) =
            moduleDirectory("test/e2e/vm/use.go", dep) { modules[it] ?: error("missing") }
        assertEquals(
            "test/e2e/internal/framework",
            dir("example.org/p/test/e2e/internal/framework"),
        )
        assertEquals("api/core/v1", dir("example.org/p/api/core/v1"))
        assertNull(dir("example.org/other/pkg"))
    }

    @Test
    fun selectsAliasAndRejectsTraversal() {
        fun find(path: String) =
            goImport(listOf("import fw \"$path\""), "var f fw.Framework", 9, "Framework")
        assertEquals(
            GoImport("example.org/p/framework", "Framework"),
            find("example.org/p/framework"),
        )
        assertNull(find("example.org/../framework"))
    }
}
