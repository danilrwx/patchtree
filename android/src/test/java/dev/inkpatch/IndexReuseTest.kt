package dev.inkpatch

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class IndexReuseTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun reuseAcrossNavigationAndRestart() = runBlocking {
        val disk = Disk(folder.newFolder())
        val adapter =
            object : Source by Demo() {
                override fun siblings(e: Entry, sha: String, path: String) =
                    List(40) { "file$it.go" }
            }
        var pool = IndexPool(this, disk)
        var calls = 0
        var reads = 0
        fun open(
            prefix: String = hash("account/repo"),
            sha: String = "head",
            path: String = "main.go",
        ): FileIndex =
            pool.obtain(prefix, sha, path) {
                FileIndex(
                    sha,
                    path,
                    disk,
                    { _, sources, _ ->
                        calls++
                        listOf(Usage(2, 5, 9, Destination(sources.keys.last(), 2, 5, true)))
                    },
                    prefix,
                    adapter,
                    Entry("repo", 1, "test"),
                ) {
                    reads++
                    "package p\nfunc test() {}"
                }
            }
        val first = open()
        val firstJob = pool.start(first)
        assertSame(firstJob, pool.start(open()))
        firstJob.join()
        assertEquals(1, calls)
        assertEquals(1, reads)
        pool.start(open(), packageFiles = true).join()
        assertEquals(2, calls)
        assertTrue(first.failure.contains("32"))
        val previousReads = reads
        repeat(5) { pool.start(open(), packageFiles = true).join() }
        assertEquals(previousReads, reads)
        assertEquals(2, calls)
        pool = IndexPool(this, disk)
        val restored = open()
        pool.start(restored).join()
        pool.start(restored, packageFiles = true).join()
        assertTrue(restored.restored)
        assertTrue(restored.symbols!!.expanded)
        assertEquals(first.symbols, restored.symbols)
        assertEquals(first.failure, restored.failure)
        assertEquals(2, calls)
        pool.start(open(sha = "new")).join()
        pool.start(open(prefix = "other")).join()
        pool.start(open(path = "old.go")).join()
        assertEquals(5, calls)
        pool.start(restored, force = true).join()
        assertEquals(6, calls)
        assertTrue(restored.symbols!!.expanded)
        pool.clear()
        pool.start(open()).join()
        assertEquals(7, calls)
    }
}
