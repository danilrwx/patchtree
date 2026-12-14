package dev.inkpatch

import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*
import org.junit.rules.TemporaryFolder

class ContractTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun originGuard() {
        for (s in
            listOf("https://a@b", "http://a", "https://a?redirect=b", "https://a/b")) assertTrue(
            runCatching { origin(s) }.isFailure
        )
        var accessed = false
        val h =
            Http("https://example.invalid") {
                accessed = true
                error("unexpected")
            }
        for (path in
            listOf("//other.invalid", "https://other.invalid", "/\\other.invalid")) assertTrue(
            runCatching { h.call(path, null, "GET") }.isFailure
        )
        assertFalse(accessed)
    }

    @Test
    fun sides() {
        val demo = Demo()
        val e = demo.inbox(1).single()
        val r = demo.read(e)
        val f = r.files.first()
        assertEquals(
            2,
            tags(f.path, demo.file(e, r.head, f.path).lines()).count { it.name == "Run" },
        )
        assertTrue(f.lines()[2].new == null)
        assertTrue(f.lines()[3].old == null)
        assertTrue(demo.file(e, r.base, f.old).contains("func Old("))
        assertTrue(demo.file(e, r.head, f.path).contains("func Read("))
        assertEquals(
            2,
            demo.file(e, r.head, f.path).lines().count { it.startsWith("func (") && "Run()" in it },
        )
        assertTrue("🌿" in f.lines()[3].text)
    }

    @Test
    fun stats() {
        val demo = Demo()
        val entry = demo.inbox(1).single()
        assertEquals(LineStats(6, 4), entry.stats)
        assertNull(Patch("x", "x", "", true).lineStats())
        for (gh in listOf(false, true)) {
            val api =
                Api(
                    gh,
                    Transport { path, body, method ->
                        assertEquals(if (gh) "/graphql" else "/api/graphql", path)
                        assertEquals("POST", method)
                        assertTrue(body!!.getString("query").contains("p1:"))
                        val counts = """{"additions":123,"deletions":0}"""
                        val mr = if (gh) counts else """{"diffStatsSummary":$counts}"""
                        """{"data":{"p0":{"mr":$mr},"p1":null}}"""
                    },
                )
            val rows = api.withStats(listOf(entry, entry.copy(number = 8, stats = null)))
            assertEquals(LineStats(123, 0), rows.first().stats)
            assertNull(rows.last().stats)
        }
    }

    @Test fun gitlab() = exercise(false)

    @Test fun github() = exercise(true)

    private fun exercise(gh: Boolean) {
        var sha = "one"
        var writes = 0
        var allowed = true
        var payload = JSONObject()
        val api =
            Api(
                gh,
                Transport { url, body, method ->
                    when {
                        method == "POST" -> {
                            writes++
                            payload = body!!
                            "{}"
                        }
                        url.endsWith("/user") -> """{"login":"me","username":"me"}"""
                        "page=2&" in url -> if (gh) """{"items":[]}""" else "[]"
                        "review-requested:" in url ->
                            """{"items":[{"repository_url":"https://api.github.com/repos/a/b","title":"Test","user":{"login":"alice"},"number":2}]}"""
                        "reviewer_username=me" in url ->
                            """[{"references":{"full":"a/b!2"},"title":"Test","author":{"username":"alice"},"iid":2}]"""
                        "compare/" in url -> """{"merge_base_commit":{"sha":"base"}}"""
                        "/files?" in url || "/diffs?" in url ->
                            """[{"filename":"new","previous_filename":"old","new_path":"new","old_path":"old","changes":2,"diff":"@@ -4 +5 @@\n-a\n+b","patch":"@@ -4 +5 @@\n-a\n+b"},{"filename":"bin","new_path":"bin","too_large":true}]"""
                        "/comments?" in url ->
                            """[{"id":1,"path":"new","side":"RIGHT","line":5,"user":{"login":"A"},"body":"Hi"}]"""
                        "/discussions?" in url ->
                            """[{"id":"1","notes":[{"author":{"username":"A"},"body":"Hi","position":{"head_sha":"$sha","new_path":"new","new_line":5}}]}]"""
                        url.endsWith("/approvals") -> """{"user_can_approve":$allowed}"""
                        url.endsWith("/status") -> """{"state":"success"}"""
                        url == "/repos/a/b" -> """{"permissions":{"push":$allowed}}"""
                        url.endsWith("/2") ->
                            """{"sha":"$sha","state":"${if(gh)"open" else "opened"}","discussion_locked":${!allowed},"head":{"sha":"$sha"},"user":{"login":"author"},"base":{"sha":"start"},"diff_refs":{"base_sha":"base","start_sha":"start","head_sha":"$sha"},"changed_files":2,"changes_count":"2"}"""
                        else -> error(url)
                    }
                },
            )
        val e = api.inbox(1).single()
        assertEquals("alice", e.author)
        assertEquals("a/b#2", e.key)
        assertTrue(api.inbox(2).isEmpty())
        val r = api.read(e)
        assertEquals("base", r.base)
        assertEquals(gh, "Request changes" in r.actions)
        assertTrue("Approve" in r.actions)
        assertTrue(r.files.last().incomplete)
        assertEquals(5, r.threads.single().anchor!!.number)
        val work = folder.newFolder()
        val cache = Disk(folder.newFolder())
        cache.save("review", r)
        val d = Draft(sha, Anchor("new", 5, false), body = "test", cursor = 2)
        Disk(work).save(hash("A"), d)
        cache.clear()
        assertNull(cache.load("review"))
        assertNull(Disk(work).load(hash("B")))
        val saved = Disk(work).load(hash("A")) as Draft
        assertEquals(d, saved)
        sha = "two"
        assertTrue(runCatching { api.send(e, r, saved, "Comment") }.isFailure)
        assertEquals(0, writes)
        val next = api.read(e)
        assertEquals(next.files.first().fingerprint, r.files.first().fingerprint)
        api.send(e, next, saved.copy(sha = sha, anchor = Anchor("old", 4, true)), "Comment")
        assertEquals(1, writes)
        if (gh) {
            assertEquals("LEFT", payload.getString("side"))
            assertEquals("new", payload.getString("path"))
            assertEquals(4, payload.getInt("line"))
        } else {
            val p = payload.getJSONObject("position")
            assertEquals("old", p.getString("old_path"))
            assertEquals(4, p.getInt("old_line"))
            assertEquals("two", p.getString("head_sha"))
        }
        val patch =
            Patch(
                "old",
                "new",
                "@@ -4,3 +5,3 @@\n before\n-old\n+new\n after\n@@ -12 +13 @@\n next",
            )
        val lines = patch.lines()
        assertNull(patch.commentRange(lines, 1, 6, false))
        assertNull(patch.commentRange(lines, 2, 4, false))
        for (left in listOf(false, true)) {
            val range = patch.commentRange(lines, 4, 1, left)!!
            assertEquals(range, patch.commentRange(lines, 1, 4, left))
            assertEquals(if (left) "before\nold\nafter" else "before\nnew\nafter", range.quote)
            api.send(
                e,
                next.copy(files = listOf(patch)),
                saved.copy(sha = sha, anchor = range),
                "Comment",
            )
            if (gh) {
                assertEquals(if (left) 4 else 5, payload.getInt("start_line"))
                assertEquals(if (left) "LEFT" else "RIGHT", payload.getString("start_side"))
            } else {
                val pos = payload.getJSONObject("position").getJSONObject("line_range")
                assertTrue(pos.getJSONObject("start").getString("line_code").endsWith("_4_5"))
                assertTrue(pos.getJSONObject("end").getString("line_code").endsWith("_6_7"))
                val changed =
                    patch
                        .gitlabRange(patch.commentRange(lines, 1, if (left) 2 else 3, left)!!)
                        .getJSONObject("end")
                assertEquals(if (left) "old" else "new", changed.getString("type"))
                assertTrue(changed.getString("line_code").endsWith(if (left) "_5_6" else "_6_6"))
            }
        }
        allowed = false
        assertTrue(api.read(e).actions.isEmpty())
    }
}
