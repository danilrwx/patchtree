package dev.inkpatch

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CatalogTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun homeUsesLastSavedConnectionOrFirstAvailable() {
        val keys = setOf("account:GitLab b", "account:GitHub a", "write:test")
        assertEquals("GitLab b", homeAccount(keys, "GitLab b"))
        assertEquals("GitHub a", homeAccount(keys, null))
        assertEquals("GitHub a", homeAccount(keys, "deleted"))
        assertNull(homeAccount(setOf("write:test"), "GitLab b"))
    }

    @Test
    fun projectSearchOnlyListsStarsByDefault() {
        assertEquals("/user/starred", projectEndpoint(true, " "))
        assertTrue(projectEndpoint(false, "").contains("starred=true"))
        assertEquals("/search/repositories?q=a%2Fb", projectEndpoint(true, "a/b"))
        assertEquals(
            "/projects?search_namespaces=true&search=x%26y",
            projectEndpoint(false, " x&y "),
        )
    }

    @Test
    fun usesDiskAndRefreshesOnlyOnDemand() = runBlocking {
        val dir = folder.newFolder()
        var count = 0
        val ids = mutableListOf<Int>()
        suspend fun read(key: String, force: Boolean = false) =
            Disk(dir).catalog(
                key,
                Entry::class.java,
                force,
                { listOf(Entry("team/repo", ++count, "review")) },
            ) {
                ids += it.single().number
            }
        read("a")
        read("a")
        read("b")
        read("a", true)
        assertEquals(listOf(1, 1, 2, 1, 3), ids)
    }

    @Test
    fun cachedReviewSupportsRefreshOfflineAndLegacyData() {
        val disk = Disk(folder.newFolder())
        val demo = Demo()
        val e = demo.inbox(1).first()
        val original = demo.read(e)
        assertFalse(disk.reviewSnapshot("missing", true, false) { original }.third)
        assertTrue(disk.reviewSnapshot("missing", true, false) { error("network") }.third)
        disk.save("old", original)
        assertTrue(disk.reviewSnapshot("old", true, false) { error("network") }.third)
        var calls = 0
        fun read(force: Boolean = false) =
            disk.reviewSnapshot("review", false, force) {
                calls++
                demo.read(e)
            }
        read()
        read()
        assertEquals(1, calls)
        read(true)
        assertEquals(2, calls)
        disk.save("review", SavedReview(original, 0))
        assertTrue(
            disk.reviewSnapshot("review", false, false) { throw java.io.IOException() }.third
        )
    }
}
