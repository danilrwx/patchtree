package dev.inkpatch

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import org.json.JSONObject as J

internal data class Approvals(
    val names: List<String>,
    val account: Long,
    val mine: Boolean,
    val allowed: Boolean,
    val reviewId: Long = 0,
    val changesRequested: Boolean = false,
    val remaining: Int = 0,
)

internal fun Api.approvals(e: Entry): Approvals {
    val me = obj("/user").getLong("id")
    if (!gh) {
        val data = obj(request(e) + "/approvals")
        val users = data.getJSONArray("approved_by").objects().map { it.getJSONObject("user") }
        return Approvals(
            users.map { it.str("username") },
            me,
            users.any { it.getLong("id") == me },
            data.optBoolean("user_can_approve"),
            remaining = data.optInt("approvals_left"),
        )
    }
    // A GitHub review can contain a long body. Retain only the latest decision per user.
    data class Vote(val id: Long, val login: String, val state: String)
    val votes = mutableMapOf<Long, Vote>()
    var number = 1
    do {
        val batch = org.json.JSONArray(get(page(request(e) + "/reviews", number++, 100))).objects()
        for (review in batch) {
            val user = review.optJSONObject("user") ?: continue
            when (val state = review.str("state")) {
                "APPROVED",
                "DISMISSED",
                "CHANGES_REQUESTED" ->
                    votes[user.getLong("id")] = Vote(review.getLong("id"), user.str("login"), state)
            }
        }
        check(number <= 100 || batch.size < 100) { "Incomplete review history." }
    } while (batch.size == 100)
    val own = votes[me]
    return Approvals(
        votes.values.filter { it.state == "APPROVED" }.map { it.login },
        me,
        own?.state == "APPROVED",
        true,
        own?.id ?: 0,
        own?.state == "CHANGES_REQUESTED",
    )
}

internal fun Api.changeApproval(
    e: Entry,
    r: Review,
    previous: Approvals,
    reason: String = "",
): Approvals {
    val latest = approvals(e)
    check(
        previous.account == latest.account &&
            previous.mine == latest.mine &&
            previous.reviewId == latest.reviewId
    ) {
        "Approval changed. Refresh the overview."
    }
    val current = obj(request(e))
    check(head(current) == r.head && current.str("state") == (if (gh) "open" else "opened")) {
        "Request changed. Refresh the overview."
    }
    if (latest.mine) {
        check("Comment" in r.actions || "Approve" in r.actions)
        if (gh) {
            check(latest.reviewId > 0)
            http.call(
                request(e) + "/reviews/" + latest.reviewId + "/dismissals",
                J().put("message", reason.ifBlank { "Withdrawing my approval." }),
                "PUT",
            )
        } else http.call(prefix + request(e) + "/unapprove", null, "POST")
    } else {
        check(latest.allowed && ("Approve" in r.actions || !gh && "Comment" in r.actions))
        if (gh) send(e, r, Draft(r.head, body = reason), "Approve")
        else http.call(prefix + request(e) + "/approve", J().put("sha", r.head), "POST")
    }
    val saved = approvals(e)
    check(saved.account == latest.account && saved.mine != latest.mine) {
        "Could not verify approval. Check the request on the server."
    }
    return saved
}

@Composable
internal fun Reader.ApprovalRow(r: Review, locked: Boolean) {
    val api = source as? Api ?: return
    if (offlineReview) return
    val e = entry
    val writeKey = "write:" + account
    var state by remember(key, r) { mutableStateOf<Approvals?>(null) }
    var error by remember(key, r) { mutableStateOf("") }
    var attempt by remember(key) { mutableIntStateOf(0) }
    var confirm by remember(key, r) { mutableStateOf(false) }
    LaunchedEffect(key, reviewGeneration, attempt) {
        state = null
        confirm = false
        error = ""
        try {
            state = withContext(Dispatchers.IO) { api.approvals(e) }
        } catch (ex: CancellationException) {
            throw ex
        } catch (_: Exception) {
            error = "Approvals unavailable"
        }
    }
    OutlinedCard(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
        shape = RoundedCornerShape(8.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val row = state
            if (row == null) {
                Text(
                    error.ifBlank { "Checking approvals…" },
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.bodySmall,
                )
                if (error.isNotBlank()) Btn("Retry") { attempt++ }
            } else {
                Column(Modifier.weight(1f)) {
                    Text(
                        when {
                            row.mine -> "✓ Approved by you"
                            row.changesRequested -> "You requested changes"
                            else -> "Approvals"
                        },
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        row.names.joinToString { "@$it" }.ifBlank { "No approvals yet" } +
                            if (row.remaining > 0) " · ${row.remaining} required" else "",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                val action = if (row.mine) "Revoke approval" else "Approve"
                if (
                    !locked &&
                        prefs.getBoolean(writeKey, false) &&
                        (if (row.mine) "Comment" in r.actions || "Approve" in r.actions
                        else
                            row.allowed &&
                                ("Approve" in r.actions || !api.gh && "Comment" in r.actions))
                )
                    TextButton(enabled = !busy, onClick = { confirm = true }) { Text(action) }
                if (confirm)
                    AlertDialog(
                        onDismissRequest = { confirm = false },
                        title = { Text("$action?") },
                        text = { Text(r.title) },
                        dismissButton = { Btn("Cancel") { confirm = false } },
                        confirmButton = {
                            TextButton(
                                enabled = !busy,
                                onClick = {
                                    confirm = false
                                    task({
                                        check(prefs.getBoolean(writeKey, false)) {
                                            "Write access required"
                                        }
                                        runCatching {
                                            val saved = api.changeApproval(e, r, row)
                                            saved to if (saved.mine) api.joinReview(e) else null
                                        }
                                    }) { result ->
                                        val saved = result.getOrNull()
                                        state = saved?.first
                                        val assignment = saved?.second
                                        if (assignment?.isFailure == true) message = reviewerWarning
                                        assignment?.getOrNull()?.let { users ->
                                            if (
                                                review === r &&
                                                    r.meta != null &&
                                                    users != r.meta.reviewers
                                            )
                                                review =
                                                    r.copy(meta = r.meta.copy(reviewers = users))
                                        }
                                        error =
                                            result
                                                .exceptionOrNull()
                                                ?.let {
                                                    (it as? IllegalStateException)?.message
                                                        ?: "Could not verify approval. Check permissions and reload."
                                                }
                                                .orEmpty()
                                    }
                                },
                            ) {
                                Text(action)
                            }
                        },
                    )
            }
        }
    }
}
