package dev.inkpatch

import org.junit.Assert.*
import org.junit.Test

class ReviewApiTest {
    private val entry = Entry("a/b", 2, "test")
    private val mr =
        """{"sha":"abc","state":"opened","source_branch":"work","author":{"username":"alice"},"reviewers":[{"id":10,"username":"old"}]}"""

    @Test
    fun threadContextStopsAtHunkAndUsesCorrectSide() {
        val lines =
            listOf(
                Line(1, 1, ' ', "a"),
                Line(null, null, '@', "@@"),
                Line(10, null, '-', "old"),
                Line(null, 10, '+', "new"),
            )
        assertEquals(listOf("old"), lines.threadContext(Anchor("x", 10, true)).map { it.text })
        assertEquals(
            listOf("old", "new"),
            lines.threadContext(Anchor("x", 10, false)).map { it.text },
        )
        assertTrue(lines.threadContext(Anchor("x", 5, true)).isEmpty())
    }

    @Test
    fun hideMetadataExceptInCode() {
        val marker = "<!-- ai-review sha=abcd -->"
        assertEquals("ok", markdown("ok$marker").text)
        assertEquals(marker, markdown("`$marker`").text)
        assertEquals("ok", summary("bot · $marker\n\nok").text)
    }

    @Test
    fun expandedContextStaysInsideHunk() {
        val lines =
            (1..18).map { Line(it, it, ' ', "row") } +
                Line(null, null, '@', "@@") +
                Line(30, 30, ' ', "other")
        val anchor = Anchor("x", 14, false, start = 2)
        assertEquals(10, lines.threadContext(anchor).size)
        assertEquals((1..18).toList(), lines.threadContext(anchor, 10).map { it.new })
    }

    @Test
    fun lookupByNumberAndManageStars() {
        for (gh in listOf(false, true)) {
            val writes = mutableListOf<String>()
            val api =
                Api(
                    gh,
                    Transport { path, _, method ->
                        when {
                            method != "GET" -> {
                                writes += "$method $path"
                                ""
                            }
                            path.startsWith("/user/starred/") -> throw MissingResource()
                            path.contains("?starred=true") -> """[{"path_with_namespace":"a/b"}]"""
                            else -> {
                                assertEquals(
                                    if (gh) "/repos/a/b/pulls/42"
                                    else "/api/v4/projects/a%2Fb/merge_requests/42",
                                    path,
                                )
                                """{"title":"test","state":"closed"}"""
                            }
                        }
                    },
                )
            for (q in listOf("42", "!42", "#42")) assertEquals(
                42,
                api.requests(1, "a/b", false, q).single().number,
            )
            assertEquals(!gh, api.starred("a/b"))
            api.star("a/b", true)
            api.star("a/b", false)
            assertEquals(
                if (gh) listOf("PUT /user/starred/a/b", "DELETE /user/starred/a/b")
                else
                    listOf(
                        "POST /api/v4/projects/a%2Fb/star",
                        "POST /api/v4/projects/a%2Fb/unstar",
                    ),
                writes,
            )
        }
    }

    @Test
    fun milestoneEdits() {
        for (gh in listOf(false, true)) {
            var writes = 0
            val api =
                Api(
                    gh,
                    Transport { path, body, method ->
                        when {
                            path.contains("/milestones?") ->
                                """[{"number":4,"id":18,"title":"v1"}]"""
                            method == "GET" ->
                                """{"head":{"sha":"abc"},"sha":"abc","milestone":null}"""
                            else -> {
                                writes++
                                assertEquals(if (gh) "PATCH" else "PUT", method)
                                if (gh) assertTrue(path.endsWith("/issues/2"))
                                assertEquals(
                                    if (gh) 4 else 18,
                                    body!!.getInt(if (gh) "milestone" else "milestone_id"),
                                )
                                """{"milestone":{"id":18,"number":4,"title":"v1"}}"""
                            }
                        }
                    },
                )
            val tools = ReviewApi(api, entry, "abc")
            val version = tools.milestones(1).single()
            assertEquals("v1", tools.setMilestone("", version))
            assertTrue(runCatching { tools.setMilestone("changed", null) }.isFailure)
            assertEquals(1, writes)
        }
    }

    @Test
    fun mineUsesAuthorScope() {
        val api =
            Api(
                false,
                Transport { path, _, method ->
                    assertEquals("GET", method)
                    assertTrue(path.contains("scope=created_by_me&state=opened&page=2"))
                    "[]"
                },
            )
        assertTrue(api.requests(2, "", true).isEmpty())
    }

    @Test
    fun preserveReviewersAndRejectChangedHead() {
        val writes = mutableListOf<String>()
        val api =
            Api(
                false,
                Transport { _, body, method ->
                    if (method == "GET") mr
                    else {
                        assertEquals("PUT", method)
                        writes += body!!.getJSONArray("reviewer_ids").toString()
                        if (writes.size == 1) """{"reviewers":[{"id":10},{"id":11}]}"""
                        else """{"reviewers":[]}"""
                    }
                },
            )
        val tools = ReviewApi(api, entry, "abc")
        val user = Reviewer(11, "new", "")
        tools.assign(user, true)
        tools.assign(Reviewer(10, "old", ""), false)
        assertTrue(runCatching { ReviewApi(api, entry, "stale").assign(user, true) }.isFailure)
        assertEquals(listOf("[10,11]", "[]"), writes)
    }

    @Test
    fun gitlabPipelineActions() {
        val writes = mutableListOf<String>()
        val api =
            Api(
                false,
                Transport { path, _, method ->
                    when {
                        method == "POST" -> {
                            writes += path.substringAfter("/projects/a%2Fb/")
                            "{}"
                        }
                        "/jobs?" in path -> """[{"id":7,"status":"manual"}]"""
                        "/pipelines?" in path ->
                            """[{"id":17,"status":"failed","sha":"abc"},{"id":18,"status":"running","sha":"abc"}]"""
                        else -> mr
                    }
                },
            )
        val tools = ReviewApi(api, entry, "abc")
        tools.start("work", null)
        val (failed, running) = tools.pipelines(1)
        tools.changeRun(failed, 1, true)
        tools.changeRun(running, 1, false)
        tools.changeJob(failed, 1, tools.jobs(failed, 1).single(), 1)
        assertTrue(
            runCatching { tools.changeRun(running.copy(status = "failed"), 1, true) }.isFailure
        )
        assertEquals(
            listOf(
                "merge_requests/2/pipelines",
                "pipelines/17/retry",
                "pipelines/18/cancel",
                "jobs/7/play",
            ),
            writes,
        )
    }

    @Test
    fun stageOrderAndOptionalJobs() {
        val build = Pipeline(1, "success", "", "", "", "build")
        val test = build.copy(id = 2, stage = "test", status = "failed")
        val optional = test.copy(id = 3, optional = true)
        assertEquals(listOf("build", "test"), stages(listOf(optional, test, build)).keys.toList())
        assertEquals("failed", stageStatus(listOf(test, optional)))
        assertEquals("warning", stageStatus(listOf(optional)))
        assertEquals(
            "success",
            stageStatus(listOf(build, build.copy(status = "manual", optional = true))),
        )
    }

    @Test
    fun pipelineJobsAcrossPages() =
        kotlinx.coroutines.runBlocking {
            val api =
                Api(
                    false,
                    Transport { path, _, method ->
                        assertEquals("GET", method)
                        val ids = if (path.endsWith("page=1")) 2..101 else 1..1
                        ids.joinToString(",", "[", "]") {
                            """{"id":$it,"name":"task","stage":"test","status":"success"}"""
                        }
                    },
                )
            val jobs = ReviewApi(api, entry, "abc").allJobs(Pipeline(5, "success", "", "abc", ""))
            assertEquals(101, jobs.size)
            assertEquals(2, jobs.last().sourcePage)
            assertEquals("test", jobs.first().stage)
        }

    @Test
    fun checklistSpans() {
        val raw = "~~~\r\n- [ ] same\r\n~~~\r\n\r\n- [ ] same\r\n  - [X] inner\r\n- [ ] **same**"
        val tasks = checklistDocument(raw).second.values.toList()
        assertEquals(3, tasks.size)
        assertEquals(raw.replace("[X]", "[ ]"), tasks[1].toggle(raw))
        assertEquals(raw.replace("[ ] **", "[x] **"), tasks[2].toggle(raw))
        assertEquals("same", tasks[2].label)
        assertEquals(
            "> - [x] item",
            checklistDocument("> - [ ] item").second.values.single().toggle("> - [ ] item"),
        )
    }

    @Test
    fun checklistSave() {
        for (gh in listOf(false, true)) {
            val field = if (gh) "body" else "description"
            var original = "- [ ] task"
            val item = checklistDocument(original).second.values.single()
            var writes = 0
            val api =
                Api(
                    gh,
                    Transport { _, body, method ->
                        if (method == "GET")
                            org.json
                                .JSONObject("""{"sha":"abc","head":{"sha":"abc"}}""")
                                .put(field, original)
                                .toString()
                        else {
                            writes++
                            assertEquals(if (gh) "PATCH" else "PUT", method)
                            assertEquals(1, body!!.length())
                            original = body.getString(field)
                            body.toString()
                        }
                    },
                )
            val tools = ReviewApi(api, entry, "abc")
            assertEquals("- [x] task", tools.toggleTask(original, item))
            assertTrue(runCatching { tools.toggleTask("- [ ] task", item) }.isFailure)
            assertEquals(1, writes)
        }
    }
}
