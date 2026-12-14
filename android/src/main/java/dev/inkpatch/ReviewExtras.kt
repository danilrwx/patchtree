package dev.inkpatch

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

internal data class Reaction(val id: Long, val name: String, val login: String)

internal fun readyTitle(title: String) =
    title.replaceFirst(
        Regex(
            """^(?:\[(?:draft|wip)]|\((?:draft|wip)\)|(?:draft|wip):)\s*""",
            RegexOption.IGNORE_CASE,
        ),
        "",
    )

internal fun Discussion.matchesScope(scope: String, login: String, resolved: Boolean) =
    when (scope) {
        "Mine" -> metadata.orEmpty().any { it.login.equals(login, true) }
        "Bots" -> metadata.orEmpty().any { it.bot }
        "Unresolved" -> unresolved
        "Mentions" ->
            notes.any {
                mentions.findAll(it.substringAfter(" · ")).any { m ->
                    m.groupValues[1].trimEnd('.').equals(login, true)
                }
            }
        else -> resolved || !done
    }

private val mentions = Regex("""(?:^|[^\w@])@([\w.-]+)""")

internal fun logTail(input: java.io.InputStream): String {
    val ring = ByteArray(128 * 1024)
    var size = 0
    while (true) {
        val offset = size % ring.size
        val read = input.read(ring, offset, ring.size - offset)
        if (read < 0) break
        size += read
        check(size <= 32 * 1024 * 1024) { "Log exceeds 32 MB. Open the job in a browser" }
    }
    val start = size % ring.size
    val text =
        if (size <= ring.size) ring.decodeToString(0, size)
        else "… last 128 KB\n" + ring.decodeToString(start) + ring.decodeToString(0, start)
    return text.replace(Regex("""\x1b\[[0-9;?]*[a-zA-Z]"""), "").replace("\r", "").ifBlank {
        "Log is empty"
    }
}

@Composable
internal fun Reader.Reactions(thread: Discussion, i: Int) {
    val api = source as? Api ?: return
    val note = thread.info(i).noteId ?: return
    if (offlineReview) return
    val tools = remember(api, entry, review.head) { ReviewApi(api, entry, review.head) }
    val writable = prefs.getBoolean("write:" + account, false)
    var rows by remember(note) { mutableStateOf<List<Reaction>?>(null) }
    val issue = thread.id == "__issue"
    Row(Modifier.horizontalScroll(rememberScrollState())) {
        Btn(if (rows == null) "☺＋" else "×") {
            if (rows != null) rows = null else task({ tools.reactions(note, issue) }) { rows = it }
        }
        rows?.let { data ->
            val names =
                if (api.gh) listOf("+1", "-1", "heart", "hooray", "eyes", "rocket", "laugh")
                else listOf("thumbsup", "thumbsdown", "heart", "tada", "eyes", "rocket", "laughing")
            names.zip(listOf("👍", "👎", "❤️", "🎉", "👀", "🚀", "😄")).forEach { (name, icon) ->
                val votes = data.filter { it.name == name }
                val own = votes.find { it.login == id.substringAfterLast(' ') }
                val label =
                    (if (own != null) "✓ " else "") +
                        icon +
                        if (votes.isEmpty()) "" else " ${votes.size}"
                if (writable)
                    Btn(label) {
                        task({ tools.reactions(note, issue, name, own?.id) }) { rows = it }
                    }
                else if (votes.isNotEmpty()) Text(label, Modifier.padding(6.dp))
            }
        }
    }
}

@Composable
internal fun Reader.ReviewEditors() {
    val api = source as? Api ?: return
    val current = review
    val meta = current.meta ?: return
    val writable =
        !offlineReview &&
            prefs.getBoolean("write:" + account, false) &&
            meta.state in listOf("open", "opened")
    val tools = remember(entry, current.head, api) { ReviewApi(api, entry, current.head) }
    var edit by remember(current) { mutableStateOf("") }
    var query by remember(edit) { mutableStateOf("") }
    var rows by remember(edit) { mutableStateOf(emptyList<String>()) }
    var page by remember(edit) { mutableIntStateOf(1) }
    var more by remember(edit) { mutableStateOf(false) }
    var operation by remember(current) { mutableStateOf<Triple<String, String, Boolean>?>(null) }
    fun load(n: Int) {
        if (edit == "labels")
            task({ tools.labels(n) }) {
                rows = it
                more = it.size == 30
                page = n
            }
        else
            task({ tools.candidates(query, n) }) {
                rows = it.first.map { user -> user.login }
                more = it.second
                page = n
            }
    }
    HorizontalDivider()
    Text("Assignees", style = MaterialTheme.typography.titleSmall)
    Text(
        current.assignees.orEmpty().joinToString { "@$it" }.ifBlank { "None" },
        style = MaterialTheme.typography.bodySmall,
    )
    if (!writable) return
    Row(Modifier.horizontalScroll(rememberScrollState())) {
        Btn("Assignees") { edit = "assignees" }
        Btn("Labels") { edit = "labels" }
        Btn(if (meta.draft) "Ready for review" else "Save draft") {
            operation =
                Triple("draft", if (meta.draft) "Ready for review" else "Save draft", !meta.draft)
        }
    }
    if (edit != "") {
        val selected = if (edit == "labels") meta.labels else current.assignees.orEmpty()
        LaunchedEffect(edit) { load(1) }
        AlertDialog(
            onDismissRequest = { edit = "" },
            title = { Text(if (edit == "labels") "Labels" else "Assignees") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    if (edit == "assignees") {
                        Field(query, "Username") { query = it }
                        Btn("Find") { load(1) }
                    }
                    (selected + rows).distinct().forEach { v ->
                        Btn((if (v in selected) "✓ " else "＋ ") + v) {
                            operation = Triple(edit, v, v !in selected)
                            edit = ""
                        }
                    }
                    if (page > 1) Btn("Back") { load(page - 1) }
                    if (more) Btn("Next") { load(page + 1) }
                }
            },
            confirmButton = { Btn("Close") { edit = "" } },
        )
    }
    operation?.let { (kind, value, add) ->
        val title = if (kind == "draft") value else (if (add) "Add " else "Remove ") + value
        val e = entry
        AlertDialog(
            onDismissRequest = { operation = null },
            title = { Text("$title?") },
            text = { Text(e.key) },
            confirmButton = {
                Btn("Confirm") {
                    operation = null
                    task({ tools.update(kind, value, add) }) {
                        scope.launch {
                            yield()
                            if (e == entry) read(e, refresh = true)
                        }
                    }
                }
            },
            dismissButton = { Btn("Cancel") { operation = null } },
        )
    }
}

@Composable
internal fun JobLog(tools: ReviewApi, job: Pipeline, close: () -> Unit) {
    var lines by remember(job) { mutableStateOf(listOf("Loading…")) }
    val state = rememberLazyListState()
    LaunchedEffect(job) {
        lines =
            withContext(Dispatchers.IO) {
                runCatching { tools.trace(job.id).lines() }
                    .getOrElse {
                        listOf("Log unavailable. Check permissions and retention period.")
                    }
            }
        state.scrollToItem((lines.size - 1).coerceAtLeast(0))
    }
    Row {
        Text(job.name, Modifier.weight(1f).padding(10.dp))
        Btn("Close", close)
    }
    SelectionContainer {
        LazyColumn(Modifier.fillMaxSize(), state = state) {
            items(lines) {
                Text(
                    it,
                    Modifier.padding(horizontal = 8.dp),
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}
