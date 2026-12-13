package dev.inkpatch

import org.junit.Assert.*
import org.junit.Test

class ReviewExtrasTest {
    private val request = Entry("group/app", 1, "Draft: title")

    @Test
    fun threadFiltersUseAllReplies() {
        val thread =
            Discussion(
                "d",
                null,
                listOf("bob · mail@me", "me · @alice. ok"),
                metadata = listOf(NoteInfo("bob", "Bob", true), NoteInfo("me", "Me", false)),
                resolvable = true,
            )
        assertTrue(thread.matchesScope("Мои", "me", false))
        assertTrue(thread.matchesScope("Боты", "me", false))
        assertTrue(thread.matchesScope("Упоминания", "Alice", false))
        assertFalse(thread.matchesScope("Упоминания", "me", false))
        assertTrue(thread.matchesScope("Нерешённые", "me", false))
        assertFalse(thread.copy(done = true).matchesScope("Нерешённые", "me", true))
    }

    @Test
    fun tracesKeepBoundedTail() {
        val raw = "x".repeat(300000) + "\u001b[33mfailed\u001b[0m\r\n"
        val text = logTail(raw.byteInputStream())
        assertTrue(text.length < 132000)
        assertTrue(text.endsWith("failed\n"))
    }

    @Test
    fun gitlabDraftAndConflicts() {
        val row = """{"state":"opened","sha":"abc","title":"Draft: title","draft":true}"""
        var writes = 0
        val api =
            Api(false) { _, body, method ->
                if (method == "GET") row
                else {
                    writes++
                    assertEquals("PUT", method)
                    assertEquals("title", body!!.getString("title"))
                    """{"draft":false}"""
                }
            }
        ReviewApi(api, request, "abc").update("draft", "", false)
        assertTrue(
            runCatching { ReviewApi(api, request, "other").update("draft", "", false) }.isFailure
        )
        assertTrue(
            runCatching {
                    ReviewApi(api, request.copy(title = "other"), "abc").update("draft", "", false)
                }
                .isFailure
        )
        assertEquals(1, writes)
    }

    @Test
    fun githubDraftMutation() {
        val api =
            Api(true) { path, body, method ->
                if (method == "GET")
                    """{"head":{"sha":"abc"},"state":"open","node_id":"id","draft":true}"""
                else {
                    assertEquals("/graphql", path)
                    assertEquals("id", body!!.getJSONObject("variables").getString("id"))
                    assertTrue(body.getString("query").contains("markPullRequestReadyForReview"))
                    """{"data":{"markPullRequestReadyForReview":{"pullRequest":{"isDraft":false}}}}"""
                }
            }
        ReviewApi(api, request, "abc").update("draft", "", false)
    }

    @Test
    fun reactionPaths() {
        for (gh in listOf(true, false)) {
            val api =
                Api(gh) { path, _, method ->
                    assertTrue(
                        path.contains(
                            if (gh) "/pulls/comments/12/reactions"
                            else "/merge_requests/1/notes/12/award_emoji"
                        )
                    )
                    if (method == "GET")
                        """[{"id":7,"name":"heart","content":"heart","user":{"login":"alice","username":"alice"}}]"""
                    else "{}"
                }
            val tools = ReviewApi(api, request, "abc")
            assertEquals(
                Reaction(7, "heart", "alice"),
                tools.reactions(12, false, "heart").single(),
            )
        }
    }
}
