package dev.inkpatch

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ParityTest {
    private val demo = Demo()
    private val e = demo.inbox(1).first()
    private val r = demo.read(e)
    private var sha = r.head
    private var notes = """[{"id":7,"note":"pending"}]"""
    private val writes = mutableListOf<Triple<String, String, JSONObject?>>()
    private val api =
        Api(
            false,
            Transport { url, body, method ->
                when {
                    method != "GET" -> {
                        writes.add(Triple(method, url, body))
                        """{"data":{"mergeRequestRequestChanges":{"errors":[]}}}"""
                    }
                    url.endsWith("/user") -> """{"username":"me"}"""
                    url.contains("/draft_notes") -> notes
                    url.contains("/commits?") ->
                        """[{"id":"${"a".repeat(40)}","title":"fix","parent_ids":["base"]}]"""
                    url.contains("/diff?") ->
                        """[{"old_path":"a","new_path":"b","diff":"@@ -1 +1 @@\n-a\n+b"}]"""
                    else -> """{"sha":"$sha"}"""
                }
            },
        )

    @Test
    fun combinedReviewPublishesOnceInOrder() {
        api.finishReview(e, r, api.serverDrafts(e), "summary", "Approve")
        assertEquals(
            listOf("bulk_publish", "notes", "approve"),
            writes.map { it.second.substringAfterLast('/') },
        )
        assertEquals("summary", writes[1].third!!.getString("body"))
        assertEquals(r.head, writes.last().third!!.getString("sha"))
    }

    @Test
    fun changedDraftsStopSummaryAndApproval() {
        val batch = api.serverDrafts(e)
        notes = "[]"
        assertThrows(IllegalStateException::class.java) {
            api.finishReview(e, r, batch, "summary", "Approve")
        }
        assertTrue(writes.isEmpty())
    }

    @Test
    fun draftsWithoutSummaryOnlyPublish() {
        api.finishReview(e, r, api.serverDrafts(e), "", "Comment")
        assertTrue(writes.single().second.endsWith("bulk_publish"))
    }

    @Test
    fun summaryAndRequestChanges() {
        api.finishReview(e, r, emptyList(), "please fix", "Request changes")
        assertEquals(listOf("notes", "graphql"), writes.map { it.second.substringAfterLast('/') })
    }

    @Test
    fun draftPositionAndReply() {
        api.send(e, r, Draft(r.head, Anchor("reader.go", 2, false), body = "a"), "Add to review")
        assertTrue(writes.single().second.endsWith("/draft_notes"))
        val json = writes.single().third!!
        assertEquals("a", json.getString("note"))
        assertEquals(2, json.getJSONObject("position").getInt("new_line"))
        api.send(e, r, Draft(r.head, reply = "1", body = "b"), "Add to review")
        assertEquals("1", writes.last().third!!.getString("in_reply_to_discussion_id"))
        api.send(e, r, Draft(r.head, reply = "1", body = "published"), "Comment")
        assertTrue(writes.last().second.endsWith("/discussions/1/notes"))
        assertEquals("published", writes.last().third!!.getString("body"))
    }

    @Test
    fun publishOnlyConfirmedSnapshot() {
        val batch = api.serverDrafts(e)
        api.publish(e, r, batch)
        assertTrue(writes.single().second.endsWith("/draft_notes/bulk_publish"))
        notes = "[]"
        assertThrows(IllegalStateException::class.java) { api.publish(e, r, batch) }
        assertEquals(1, writes.size)
    }

    @Test
    fun noteUpdatesAndSuggestion() {
        val meta =
            NoteInfo("me", "Me", false, listOf(Suggestion(1, 1, "a", "b", false, true, 11)), 10)
        val review = r.copy(threads = listOf(r.threads.first().copy(metadata = listOf(meta))))
        for (op in NoteOperation.entries) api.noteAction(e, review, meta, op, "edited", 11)
        assertEquals(listOf("PUT", "DELETE", "PUT"), writes.map { it.first })
        assertTrue(writes.last().second.endsWith("/suggestions/11/apply"))
        sha = "later"
        assertThrows(IllegalStateException::class.java) {
            api.noteAction(e, review, meta, NoteOperation.Delete, "", null)
        }
        assertEquals(3, writes.size)
    }

    @Test
    fun verdicts() {
        api.send(e, r, Draft(r.head), "Request changes")
        assertEquals("/api/graphql", writes.single().second)
        api.send(e, r, Draft(r.head), "Unapprove")
        assertTrue(writes.last().second.endsWith("/unapprove"))
    }

    @Test
    fun revisionAndTree() {
        val rev = api.revisions(e).single()
        assertEquals("base", rev.parent)
        assertEquals("b", api.commitFiles(e, rev).single().path)
        val review = r.copy(files = r.files.map { it.copy(path = "pkg/" + it.path) })
        assertEquals(1, review.fileTree("", setOf("pkg")).size)
        assertEquals(2, review.fileTree("Load", setOf("pkg")).size)
    }

    @Test
    fun themeAndSpaces() {
        val yaml = (0..15).joinToString("\n") { "  base%02X: \"#abcdef\"".format(it) }
        assertEquals(16, yamlColors(yaml).size)
        assertThrows(IllegalStateException::class.java) { yamlColors("base00: xxx") }
        val f = Patch("x", "x", "@@ -1,3 +1,3 @@\n-a b\n+a  b\n c\n-d\n+e")
        assertEquals(setOf(1, 2), ParsedPatch(f.lines()).spacing)
    }
}
