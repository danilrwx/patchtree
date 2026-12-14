package dev.inkpatch

import java.util.Base64
import org.json.JSONObject as J

internal fun Api.githubThreads(e: Entry, pull: J, inline: List<Discussion>): List<Discussion> {
    val result = inline.toMutableList()
    if (pull.str("node_id").isEmpty()) return result
    if (inline.isNotEmpty())
        runCatching {
            val query =
                "query(\$id:ID!,\$after:String){node(id:\$id){... on PullRequest{reviewThreads(first:100,after:\$after){pageInfo{hasNextPage endCursor} nodes{id isResolved comments(first:1){nodes{databaseId}}}}}}}"
            val vars = J().put("id", pull.str("node_id"))
            var pages = 0
            do {
                val reply =
                    J(http.call("/graphql", J().put("query", query).put("variables", vars), "POST"))
                val threads =
                    reply.getJSONObject("data").getJSONObject("node").getJSONObject("reviewThreads")
                for (node in threads.getJSONArray("nodes").objects()) {
                    val root =
                        node
                            .getJSONObject("comments")
                            .getJSONArray("nodes")
                            .optJSONObject(0)
                            ?.str("databaseId") ?: continue
                    val i = result.indexOfFirst { it.id == root }
                    if (i < 0) continue
                    val done = node.getBoolean("isResolved")
                    result[i] =
                        result[i].copy(
                            done = done,
                            resolve = true,
                            githubThread = node.getString("id"),
                        )
                }
                val info = threads.getJSONObject("pageInfo")
                vars.put("after", info.str("endCursor"))
            } while (info.optBoolean("hasNextPage") && ++pages < 100)
        }
    val issue =
        runCatching { all(project(e.repo) + "/issues/" + e.number + "/comments") }
            .getOrDefault(emptyList())
    if (issue.isNotEmpty())
        result.add(
            Discussion(
                "__issue",
                null,
                issue.map { it.getJSONObject("user").str("login") + " · " + it.str("body") },
                metadata = issue.map { noteInfo(it, true) },
            )
        )
    return result
}

internal fun Api.resolveGithub(t: Discussion, done: Boolean) {
    val op = if (done) "resolveReviewThread" else "unresolveReviewThread"
    val q = "mutation(\$id:ID!){$op(input:{threadId:\$id}){thread{isResolved}}}"
    val data =
        J(
            http.call(
                "/graphql",
                J().put("query", q).put("variables", J().put("id", requireNotNull(t.githubThread))),
                "POST",
            )
        )
    check(
        data.optJSONObject("data")?.optJSONObject(op)?.optJSONObject("thread")?.opt("isResolved") ==
            done
    ) {
        "GitHub did not update the discussion status"
    }
}

internal fun Api.githubChecks(repo: String, sha: String): String {
    val path = project(repo) + "/commits/" + sha
    val states = mutableListOf<String>()
    runCatching {
        val status = J(http.call("$path/status", null, "GET"))
        if (status.optInt("total_count", 1) > 0) states += status.str("state")
    }
    runCatching {
        val checks = J(http.call("$path/check-runs?per_page=100", null, "GET"))
        checks.getJSONArray("check_runs").objects().forEach {
            states += it.str("conclusion").ifBlank { it.str("status") }
        }
    }
    return when {
        states.isEmpty() -> "?"
        states.any {
            it in
                listOf(
                    "failure",
                    "error",
                    "cancelled",
                    "timed_out",
                    "action_required",
                    "startup_failure",
                )
        } -> "failed"
        states.all { it in listOf("success", "neutral", "skipped") } -> "success"
        else -> "pending"
    }
}

internal fun replacement(content: String, anchor: Anchor, change: Suggestion): String {
    require(!anchor.left)
    val start = anchor.start.takeIf { it > 0 } ?: anchor.number
    val lines = content.split('\n').toMutableList()
    require(start > 0 && start <= anchor.number && anchor.number <= lines.size)
    val selected = lines.subList(start - 1, anchor.number)
    val ending = if (selected.first().endsWith('\r')) "\r" else ""
    selected.clear()
    if (change.after.isNotEmpty())
        selected.addAll(change.after.removeSuffix("\n").lines().map { it + ending })
    return lines.joinToString("\n")
}

internal fun Api.commitSuggestion(e: Entry, r: Review, t: Discussion, change: Suggestion) {
    val anchor = requireNotNull(t.anchor)
    val pull = J(http.call(request(e), null, "GET")).getJSONObject("head")
    check(pull.str("sha") == r.head) { "HEAD changed" }
    val repo = pull.getJSONObject("repo").getString("full_name")
    val branch = pull.getString("ref")
    val url = project(repo) + "/contents/" + anchor.path.split('/').joinToString("/") { enc(it) }
    val file = J(http.call(url + "?ref=" + enc(r.head), null, "GET"))
    check(file.str("encoding") == "base64")
    val raw =
        Base64.getMimeDecoder()
            .decode(file.getString("content"))
            .decodeToString(throwOnInvalidSequence = true)
    val edited = replacement(raw, anchor, change)
    check(edited != raw) { "Change already applied" }
    val payload =
        J().put("message", "Apply suggestion to " + anchor.path)
            .put("branch", branch)
            .put("sha", file.getString("sha"))
            .put("content", Base64.getEncoder().encodeToString(edited.toByteArray()))
    check(J(http.call(request(e), null, "GET")).getJSONObject("head").str("sha") == r.head) {
        "HEAD changed"
    }
    http.call(url, payload, "PUT")
}
