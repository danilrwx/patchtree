package dev.inkpatch

import org.junit.Assert.*
import org.junit.Test

class JoinReviewTest {
    @Test
    fun appendsOnlyOnceAndSkipsTheAuthor() {
        val request = Entry("group/project", 12, "Review")
        var author = 1
        var assigned = false
        var calls = 0
        val api =
            Api(false) { path, body, method ->
                when (path) {
                    "/api/v4/user" -> """{"username":"me","id":9}"""
                    "/api/graphql" -> {
                        assertEquals("POST", method)
                        assertTrue(body!!.getString("query").contains("operationMode: APPEND"))
                        assertEquals("me", body.getJSONObject("variables").getString("username"))
                        calls++
                        assigned = true
                        """{"data":{"mergeRequestSetReviewers":{"errors":[]}}}"""
                    }
                    else -> {
                        val added = if (assigned) """,{"id":9,"username":"me"}""" else ""
                        """{"state":"opened","author":{"id":$author},"reviewers":[{"id":8,"username":"alex"}$added]}"""
                    }
                }
            }
        repeat(2) { assertEquals(listOf("alex", "me"), api.joinReview(request).getOrThrow()) }
        assigned = false
        author = 9
        assertNull(api.joinReview(request).getOrThrow())
        assertEquals(1, calls)
        assertTrue(Api(false) { _, _, _ -> error("403") }.joinReview(request).isFailure)
        assertNull(
            Api(true) { _, _, _ -> error("Unexpected request") }.joinReview(request).getOrThrow()
        )
    }
}
