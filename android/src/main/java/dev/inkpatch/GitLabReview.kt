package dev.inkpatch

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

internal data class ServerDraft(
    val id: Long,
    val body: String,
    val path: String,
    val head: String,
    val number: Int = 0,
    val left: Boolean = false,
    val reply: String = "",
)

internal enum class NoteOperation(val label: String) {
    Edit("Edit comment"),
    Delete("Delete comment"),
    Apply("Apply change"),
}

internal fun Reader.gitlabWriter() =
    (source as? Api)?.takeIf { !it.gh && "Comment" in review.actions }

private fun Reader.submitChange(
    join: Boolean = false,
    onSuccess: () -> Unit = {},
    work: () -> Unit,
) {
    if (busy) return
    val lock = key + "pending"
    if (prefs.getBoolean(lock, false)) {
        message = "Check the previous submission first"
        return
    }
    prefs.edit().putBoolean(lock, true).commit()
    val request = entry
    val api = source as? Api
    task({
        work()
        if (join) api?.joinReview(request) else null
    }) { assignment ->
        onSuccess()
        prefs.edit().remove(lock).apply()
        while (screen != "Overview" && stack.isNotEmpty()) screen = stack.removeAt(stack.lastIndex)
        busy = false
        read(entry, true)
        if (assignment?.isFailure == true) message = reviewerWarning
    }
}

@Composable
internal fun Reader.FinishReview(close: () -> Unit) {
    val gitlab = gitlabWriter()
    val e = entry
    val r = review
    val adapter = source
    val lock = key + "pending"
    var attempt by remember { mutableIntStateOf(0) }
    var rows by remember { mutableStateOf(emptyList<ServerDraft>()) }
    var approval by remember { mutableStateOf<Approvals?>(null) }
    var loading by remember { mutableStateOf(adapter is Api) }
    var error by remember { mutableStateOf("") }
    var body by remember { mutableStateOf(reviewSummary) }
    var choice by remember {
        mutableStateOf(if ("Comment" in r.actions) "Comment" else r.actions.first())
    }
    LaunchedEffect(attempt) {
        if (adapter !is Api) return@LaunchedEffect
        loading = true
        error = ""
        try {
            if (gitlab != null) {
                rows = withContext(Dispatchers.IO) { gitlab.serverDrafts(e) }
                remoteDrafts = rows
            }
            approval = withContext(Dispatchers.IO) { adapter.approvals(e) }
        } catch (ex: CancellationException) {
            throw ex
        } catch (ex: Exception) {
            error = "Could not verify review"
        } finally {
            loading = false
        }
    }
    val choices = buildList {
        if ("Comment" in r.actions) add("Comment" to "Comment")
        if (approval?.mine == true) add("Unapprove" to "Revoke approval")
        else if ("Approve" in r.actions) add("Approve" to "Approve")
        if ("Request changes" in r.actions || gitlab != null)
            add("Request changes" to "Request changes")
    }
    val stale = rows.any { it.head.isNotBlank() && it.head != r.head }
    val allowed =
        !loading &&
            !stale &&
            error.isBlank() &&
            choices.any { it.first == choice } &&
            (body.isNotBlank() ||
                rows.isNotEmpty() ||
                choice !in listOf("Comment", "Request changes") ||
                gitlab != null && choice == "Request changes")
    AlertDialog(
        onDismissRequest = close,
        title = { Text("Finish review") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    e.key + " · " + r.head.take(8) + " · CI " + r.ci,
                    style = MaterialTheme.typography.labelSmall,
                )
                if (loading) Text("Loading drafts…")
                if (error.isNotBlank()) {
                    Text(error)
                    Btn("Retry") { attempt++ }
                }
                if (stale) Text("Some drafts belong to an earlier revision. Check them on GitLab.")
                if (rows.isNotEmpty()) {
                    Section("To publish on GitLab · " + rows.size)
                    rows.forEach { row ->
                        key(row.id) {
                            DraftCard(row) { replacement ->
                                rows = rows.mapNotNull { if (it.id == row.id) replacement else it }
                                remoteDrafts = rows
                            }
                        }
                        HorizontalDivider()
                    }
                }
                if (drafts.isNotEmpty())
                    Text(
                        "Will remain on this device · " + drafts.size,
                        style = MaterialTheme.typography.labelMedium,
                    )
                OutlinedTextField(
                    body,
                    {
                        body = it
                        reviewSummary = it
                    },
                    Modifier.fillMaxWidth(),
                    label = { Text("Review summary") },
                    minLines = 2,
                    maxLines = 5,
                )
                choices.forEach { (value, label) ->
                    Row(
                        Modifier.fillMaxWidth().selectable(
                            choice == value,
                            role = Role.RadioButton,
                        ) {
                            choice = value
                        },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(choice == value, null, Modifier.padding(10.dp))
                        Text(label)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = allowed,
                onClick = {
                    val summary = body.trim()
                    val action = choice
                    val confirmed = rows
                    close()
                    if (!prefs.getBoolean(lock, false)) {
                        submitChange(
                            join =
                                action != "Unapprove" ||
                                    confirmed.isNotEmpty() ||
                                    summary.isNotEmpty(),
                            onSuccess = { reviewSummary = "" },
                        ) {
                            if (gitlab != null)
                                gitlab.finishReview(e, r, confirmed, summary, action)
                            else if (adapter is Api && action in listOf("Approve", "Unapprove"))
                                adapter.changeApproval(e, r, checkNotNull(approval), summary)
                            else adapter.send(e, r, Draft(r.head, body = summary), action)
                        }
                    } else message = "Check the previous submission first"
                },
            ) {
                Text(if (rows.isEmpty()) "Send" else "Submit review")
            }
        },
        dismissButton = { Btn("Cancel", close) },
    )
}

@Composable
internal fun Reader.NoteActions(info: NoteInfo, original: String) {
    val api = (source as? Api)?.takeIf { "Comment" in review.actions } ?: return
    if (info.noteId == null) return
    val e = entry
    val r = review
    key(info, original) {
        var op by remember { mutableStateOf<NoteOperation?>(null) }
        var body by remember { mutableStateOf(original) }
        var change by remember { mutableStateOf<Suggestion?>(null) }
        if (info.login == id.substringAfterLast(' '))
            Row {
                Btn("Edit") {
                    body = original
                    op = NoteOperation.Edit
                }
                Btn("Delete") { op = NoteOperation.Delete }
            }
        info.suggestions
            .filter { it.id != null && it.applicable == true && !it.applied }
            .forEachIndexed { index, item ->
                Btn("Apply change ${index+1}") {
                    change = item
                    op = NoteOperation.Apply
                }
            }
        op?.let { action ->
            AlertDialog(
                onDismissRequest = { op = null },
                title = { Text(action.label) },
                text = {
                    when (action) {
                        NoteOperation.Edit -> OutlinedTextField(body, { body = it })
                        NoteOperation.Delete -> Text(original)
                        NoteOperation.Apply ->
                            Text("Change source branch MR?\n" + change?.after.orEmpty())
                    }
                },
                confirmButton = {
                    TextButton(
                        enabled = action != NoteOperation.Edit || body.isNotBlank(),
                        onClick = {
                            op = null
                            submitChange { api.noteAction(e, r, info, action, body, change?.id) }
                        },
                    ) {
                        Text("Confirm")
                    }
                },
                dismissButton = { Btn("Cancel") { op = null } },
            )
        }
    }
}

internal fun ServerDraft.anchorFor(review: Review): Anchor? {
    if (head.isNotBlank() && head != review.head) return null
    if (number > 0 && path.isNotBlank()) return Anchor(path, number, left)
    return review.threads.firstOrNull { it.id == reply }?.anchor
}

@Composable
internal fun Reader.DraftCard(row: ServerDraft, changed: (ServerDraft?) -> Unit) {
    val api = gitlabWriter() ?: return
    val e = entry
    val r = review
    var deleting by remember(row) { mutableStateOf<Boolean?>(null) }
    var text by remember(row) { mutableStateOf(row.body) }
    var saving by remember(row) { mutableStateOf(false) }
    var error by remember(row) { mutableStateOf("") }
    val jobScope = rememberCoroutineScope()
    Column(Modifier.fillMaxWidth().padding(8.dp)) {
        Text(
            "GitLab draft" + (row.anchorFor(r)?.let { " · " + it.label() } ?: ""),
            style = MaterialTheme.typography.labelMedium,
        )
        Markdown(row.body, context = suggestionContext(row.anchorFor(r)))
        Row {
            Btn("Edit") {
                text = row.body
                deleting = false
            }
            Btn("Delete") { deleting = true }
        }
    }
    deleting?.let { remove ->
        AlertDialog(
            onDismissRequest = { if (!saving) deleting = null },
            title = { Text(if (remove) "Delete draft from GitLab?" else "Edit GitLab draft") },
            text = {
                Column {
                    if (remove) Text(row.body, maxLines = 6)
                    else OutlinedTextField(text, { text = it }, enabled = !saving, maxLines = 8)
                    if (error.isNotBlank()) Text(error)
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !saving && (remove || text.isNotBlank() && text != row.body),
                    onClick = {
                        saving = true
                        jobScope.launch {
                            try {
                                val updated =
                                    withContext(Dispatchers.IO) {
                                        api.changeDraft(e, r, row, if (remove) null else text)
                                    }
                                deleting = null
                                changed(updated)
                            } catch (ex: CancellationException) {
                                throw ex
                            } catch (ex: Exception) {
                                error = ex.message ?: "Check the draft on GitLab"
                            } finally {
                                saving = false
                            }
                        }
                    },
                ) {
                    Text(if (remove) "Delete" else "Save")
                }
            },
            dismissButton = {
                TextButton(enabled = !saving, onClick = { deleting = null }) { Text("Cancel") }
            },
        )
    }
}
