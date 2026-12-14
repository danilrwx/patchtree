package dev.inkpatch

import org.json.JSONObject as J

internal const val reviewerWarning = "Review sent, but reviewer assignment could not be verified."

// Never replace the reviewer list from a cached snapshot. APPEND also preserves
// people added by someone else between the read and the mutation.
internal fun Api.joinReview(e: Entry): Result<List<String>?> = runCatching {
    if (gh) return@runCatching null
    val me = obj("/user")
    val id = me.getLong("id")
    val login = me.getString("username")
    val path = request(e)
    val latest = obj(path)
    if (latest.str("state") != "opened" || latest.getJSONObject("author").getLong("id") == id)
        return@runCatching null
    if (latest.getJSONArray("reviewers").objects().any { it.getLong("id") == id })
        return@runCatching metadata(latest).reviewers
    val query =
        """
        mutation JoinReview(${'$'}project: ID!, ${'$'}iid: String!, ${'$'}username: String!) {
            mergeRequestSetReviewers(input: {
                projectPath: ${'$'}project, iid: ${'$'}iid, reviewerUsernames: [${'$'}username], operationMode: APPEND
            }) { errors }
        }
    """
            .trimIndent()
    val variables =
        J().put("project", e.repo).put("iid", e.number.toString()).put("username", login)
    val result =
        J(http.call("/api/graphql", J().put("query", query).put("variables", variables), "POST"))
    check(
        !result.has("errors") &&
            result
                .getJSONObject("data")
                .getJSONObject("mergeRequestSetReviewers")
                .getJSONArray("errors")
                .length() == 0
    )
    metadata(obj(path)).reviewers.also { check(login in it) }
}
