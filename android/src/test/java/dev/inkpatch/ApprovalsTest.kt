package dev.inkpatch

import org.junit.Assert.*
import org.junit.Test

class ApprovalsTest {
    @Test
    fun onlyMyActiveApprovalCanBeRevoked() {
        for (github in listOf(true, false)) {
            val entry = Entry("org/repo", 1, "Example")
            val review =
                Review(
                    "Example",
                    "",
                    "",
                    "",
                    "abc",
                    "",
                    emptyList(),
                    emptyList(),
                    listOf("Comment", "Approve"),
                )
            var approved = false
            var sha = "abc"
            val writes = mutableListOf<String>()
            val api =
                Api(github) { path, body, method ->
                    when {
                        method != "GET" -> {
                            writes.add(method + " " + path)
                            if (!approved)
                                assertEquals(
                                    "abc",
                                    body!!.getString(if (github) "commit_id" else "sha"),
                                )
                            approved = !approved
                            "{}"
                        }
                        path.endsWith("/user") -> """{"id":7}"""
                        path.endsWith("/approvals") -> {
                            val extra =
                                if (approved) """,{"user":{"id":7,"username":"me"}}""" else ""
                            """{"user_can_approve":true,"approved_by":[{"user":{"id":8,"username":"pat"}}$extra]}"""
                        }
                        path.contains("/reviews?") ->
                            """[
                        {"id":22,"state":"APPROVED","user":{"id":7,"login":"me"}},
                        {"id":23,"state":"APPROVED","user":{"id":8,"login":"pat"}},
                        {"id":24,"state":"${if(approved) "APPROVED" else "CHANGES_REQUESTED"}","user":{"id":7,"login":"me"}},
                        {"id":25,"state":"COMMENTED","user":{"id":7,"login":"me"}}
                    ]"""
                        github -> """{"state":"open","head":{"sha":"$sha"}}"""
                        else -> """{"state":"opened","sha":"$sha"}"""
                    }
                }
            val before = api.approvals(entry)
            assertEquals(listOf("pat"), before.names)
            assertEquals(github, before.changesRequested)
            val mine = api.changeApproval(entry, review, before)
            assertTrue(mine.mine)
            assertTrue(runCatching { api.changeApproval(entry, review, before) }.isFailure)
            val after = api.changeApproval(entry, review, mine)
            assertEquals(listOf("pat"), after.names)
            assertFalse(after.mine)
            assertTrue(
                writes.last().endsWith(if (github) "/reviews/24/dismissals" else "/unapprove")
            )
            sha = "new"
            assertTrue(runCatching { api.changeApproval(entry, review, after) }.isFailure)
            assertEquals(2, writes.size)
        }
    }
}
