package dev.inkpatch

import java.net.*
import org.json.JSONObject as J

internal fun Api.serverDrafts(e: Entry): List<ServerDraft> {
    require(!gh)
    return all(request(e) + "/draft_notes").map {
        val pos = it.optJSONObject("position")
        ServerDraft(
            it.getLong("id"),
            it.getString("note"),
            pos?.str(if (pos.isNull("new_line")) "old_path" else "new_path").orEmpty(),
            pos?.str("head_sha").orEmpty(),
            pos?.optInt(if (pos.isNull("new_line")) "old_line" else "new_line") ?: 0,
            pos != null && pos.isNull("new_line"),
            it.str("discussion_id").ifBlank { it.str("in_reply_to_discussion_id") },
        )
    }
}

internal fun Api.changeDraft(e: Entry, r: Review, row: ServerDraft, body: String?): ServerDraft? {
    require(!gh && "Comment" in r.actions && (body == null || body.isNotBlank()))
    check(row in serverDrafts(e)) { "Draft changed. Reopen the review" }
    val path = prefix + request(e) + "/draft_notes/" + row.id
    if (body == null) http.call(path, null, "DELETE")
    else {
        check((row.head.isBlank() || row.head == r.head) && head(obj(request(e))) == r.head) {
            "HEAD changed"
        }
        http.call(path, J().put("note", body), "PUT")
    }
    return body?.let { row.copy(body = it) }
}

internal fun Api.approvedBy(e: Entry, login: String): Boolean {
    require(!gh)
    return obj(request(e) + "/approvals").optJSONArray("approved_by")?.objects().orEmpty().any {
        it.optJSONObject("user")?.str("username") == login
    }
}

internal fun Api.finishReview(
    e: Entry,
    r: Review,
    rows: List<ServerDraft>,
    summary: String,
    action: String,
) {
    require(!gh && "Comment" in r.actions)
    require(
        action in listOf("Comment", "Unapprove", "Request changes") ||
            action == "Approve" && action in r.actions
    )
    require(action != "Comment" || rows.isNotEmpty() || summary.isNotBlank())
    if (rows.isNotEmpty()) publish(e, r, rows)
    if (summary.isNotBlank()) {
        check(head(obj(request(e))) == r.head) { "HEAD changed. Check the review on GitLab" }
        http.call(prefix + request(e) + "/notes", J().put("body", summary), "POST")
    }
    if (action != "Comment") send(e, r, Draft(r.head), action)
}

internal fun Api.publish(e: Entry, r: Review, expected: List<ServerDraft>) {
    require(!gh && expected.isNotEmpty() && "Comment" in r.actions)
    check(expected.all { it.head.isBlank() || it.head == r.head }) {
        "This review contains outdated drafts"
    }
    check(serverDrafts(e) == expected && head(obj(request(e))) == r.head) {
        "Review changed. Refresh the list"
    }
    http.call(prefix + request(e) + "/draft_notes/bulk_publish", null, "POST")
}

internal fun Api.noteAction(
    e: Entry,
    r: Review,
    info: NoteInfo,
    op: NoteOperation,
    body: String,
    suggestion: Long?,
) {
    require("Comment" in r.actions)
    val note = requireNotNull(info.noteId)
    require(r.threads.any { it.metadata?.contains(info) == true })
    if (op != NoteOperation.Apply) require(info.login == identity())
    check(head(obj(request(e))) == r.head) { "HEAD changed" }
    val thread = r.threads.first { it.metadata?.contains(info) == true }
    val url =
        if (gh)
            project(e.repo) +
                (if (thread.id == "__issue") "/issues/comments/" else "/pulls/comments/") +
                note
        else prefix + request(e) + "/notes/" + note
    when (op) {
        NoteOperation.Edit -> {
            require(body.isNotBlank())
            http.call(url, J().put("body", body), if (gh) "PATCH" else "PUT")
        }
        NoteOperation.Delete -> http.call(url, null, "DELETE")
        NoteOperation.Apply -> {
            require(
                suggestion != null &&
                    info.suggestions.any {
                        it.id == suggestion && !it.applied && it.applicable == true
                    }
            )
            if (gh) {
                commitSuggestion(e, r, thread, info.suggestions.single { it.id == suggestion })
                return
            }
            http.call(prefix + project(e.repo) + "/suggestions/$suggestion/apply", null, "PUT")
        }
    }
}

// GitLab line codes use both running counters even for a one-sided change.
internal fun Patch.gitlabRange(anchor: Anchor): J {
    val sha =
        java.security.MessageDigest.getInstance("SHA-1").digest(path.toByteArray()).joinToString(
            ""
        ) {
            "%02x".format(it)
        }
    val header = Regex("^@@ -(\\d+)(?:,\\d+)? \\+(\\d+)")
    var oldNo = 0
    var newNo = 0
    var first: J? = null
    for (row in diff.lineSequence()) {
        val sign = row.firstOrNull() ?: continue
        if (sign == '@') {
            val match = header.find(row) ?: continue
            oldNo = match.groupValues[1].toInt()
            newNo = match.groupValues[2].toInt()
            first = null
            continue
        }
        if (sign !in " +-") continue
        val number = if (anchor.left) oldNo else newNo
        if (
            sign != (if (anchor.left) '+' else '-') &&
                (number == anchor.start || number == anchor.number)
        ) {
            val point =
                J().put("line_code", sha + "_" + oldNo + "_" + newNo)
                    .put(
                        "type",
                        when (sign) {
                            '+' -> "new"
                            '-' -> "old"
                            else -> J.NULL
                        },
                    )
            if (number == anchor.start) first = point
            else if (first != null) return J().put("start", first).put("end", point)
        }
        if (sign != '+') oldNo++
        if (sign != '-') newNo++
    }
    error("Line range changed")
}
