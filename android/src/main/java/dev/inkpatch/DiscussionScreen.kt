package dev.inkpatch

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import kotlinx.coroutines.*

internal fun Reader.ordered() =
    review.threads.sortedWith(
        compareBy(
            { t ->
                review.files
                    .indexOfFirst { it.path == t.anchor?.path || it.old == t.anchor?.path }
                    .let { if (it < 0) Int.MAX_VALUE else it }
            },
            { it.anchor?.number },
        )
    )

internal fun Reader.discussionFile(a: Anchor) =
    review.files.indexOfFirst { it.path == a.path || (a.left && it.old == a.path) }

internal fun Reader.jumpToDiscussion(t: Discussion) {
    val a = t.anchor ?: return
    val i = discussionFile(a)
    val n = if (i < 0) -1 else feed.parsed(i).lines.indexOfFirst { matches(review.files[i], it, a) }
    if (n < 0) {
        message = "Line unavailable in current diff"
        return
    }
    if (t.done) resolved = true
    if (screen == "Thread" && stack.lastOrNull() == "Diff") back()
    jump(i, n)
    opened = t.id
}

@Composable
private fun Reader.ThreadContext(t: Discussion) {
    val a = t.anchor ?: return
    val idx = remember(review.files, a) { discussionFile(a) }
    if (idx < 0) return
    var extra by remember(a) { mutableIntStateOf(0) }
    val lines = remember(feed, idx) { feed.parsed(idx).lines }
    val rows = remember(lines, a, extra) { lines.threadContext(a, extra) }
    if (rows.isEmpty()) return
    val style = LocalCode.current
    val colors = style.palette
    val tokens = syntaxRows(a.path, diff = rows)
    val shape = RoundedCornerShape(6.dp)
    val digits = rows.maxOf { maxOf(it.old ?: 0, it.new ?: 0) }.toString().length
    Column(
        Modifier.fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
            .clickable { jumpToDiscussion(t) }
            .padding(4.dp)
            .horizontalScroll(rememberScrollState())
            .width(IntrinsicSize.Max)
    ) {
        for ((index, row) in rows.withIndex()) {
            val n = row.number(a.left)
            val target = n != null && n in (a.start.takeIf { it > 0 } ?: a.number)..a.number
            val bg =
                when {
                    mode != 2 -> Color.Transparent
                    row.sign == '+' -> colors.add
                    row.sign == '-' -> colors.del
                    target -> colors.hunk
                    else -> Color.Transparent
                }
            val old = row.old?.toString().orEmpty().padStart(digits)
            val new = row.new?.toString().orEmpty().padStart(digits)
            val marker = if (mode == 2) " " else row.sign.toString()
            val code = remember(row.text, tabWidth) { CodeLine(row.text, tabWidth) }
            val text = buildAnnotatedString {
                append(if (target) "›" else " ")
                append("$old $new $marker ")
                val offset = length
                append(code.text)
                paint(tokens[index], style, code, offset)
            }
            Text(
                text,
                Modifier.fillMaxWidth().background(bg).padding(vertical = 2.dp),
                fontFamily = FontFamily.Monospace,
                fontWeight = if (target) FontWeight.Bold else FontWeight.Normal,
                fontSize = (if (size > 0) size.coerceAtMost(14) else 13).sp,
                softWrap = false,
            )
        }
    }
    Row {
        if (remember(rows, extra, lines) { lines.threadContext(a, extra + 10).size > rows.size })
            Btn("More lines") { extra += 10 }
        if (extra > 0) Btn("Collapse code") { extra = 0 }
    }
}

@Composable
private fun Reader.InlineReply(t: Discussion, close: () -> Unit) {
    val existing = drafts.firstOrNull { it.sha == review.head && it.reply == t.id }
    val d = existing ?: Draft(review.head, t.anchor, t.id)
    val focus = remember { FocusRequester() }
    OutlinedTextField(
        value = d.body,
        onValueChange = { body ->
            val rest = drafts.filterNot { it.sha == review.head && it.reply == t.id }
            drafts = if (body.isEmpty()) rest else rest + d.copy(body = body, cursor = body.length)
            persistDrafts()
        },
        modifier = Modifier.fillMaxWidth().focusRequester(focus),
        placeholder = { Text(if ("Comment" in review.actions) "Reply…" else "Local draft") },
        minLines = 2,
        maxLines = 8,
    )
    LaunchedEffect(Unit) { focus.requestFocus() }
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (gitlabWriter() != null)
            TextButton(enabled = d.body.isNotBlank(), onClick = { confirm(d, "Add to review") }) {
                Text("Add to review")
            }
        if ("Comment" in review.actions)
            ActionButton("Send", primary = true, enabled = d.body.isNotBlank()) {
                confirm(d, "Comment")
            }
        Btn("Collapse", close)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun Reader.Threads() {
    var selection by remember(key) { mutableStateOf("All") }
    var events by remember(key) { mutableStateOf(true) }
    val rows =
        remember(review.threads, review.events, events, showAllThreads, selection) {
            (review.threads +
                    if (events && selection == "All") review.events.orEmpty() else emptyList())
                .filter { it.matchesScope(selection, id.substringAfterLast(' '), showAllThreads) }
                .sortedBy { it.metadata?.firstOrNull()?.createdAt.orEmpty() }
        }
    Section("Discussions")
    Row(Modifier.horizontalScroll(rememberScrollState())) {
        listOf("All", "Mine", "Unresolved", "Mentions", "Bots").forEach { label ->
            Btn(if (label == selection) "✓ $label" else label) { selection = label }
        }
    }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "Total ${review.threads.size} · Unresolved ${review.threads.count{it.unresolved}}",
            Modifier.weight(1f),
            style = MaterialTheme.typography.labelMedium,
        )
        Text("Events", style = MaterialTheme.typography.labelMedium)
        Checkbox(events, { events = it }, enabled = selection == "All")
        Text("Resolved", style = MaterialTheme.typography.labelMedium)
        Checkbox(showAllThreads, { showAllThreads = it }, enabled = selection == "All")
    }
    if (rows.isEmpty()) Text("No discussions yet", Modifier.padding(12.dp))
    for (t in rows.take(threadLimit)) {
        key(t.id) {
            HorizontalDivider()
            if (t.id.startsWith("event:")) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
                    Author(t.info(0))
                    Markdown(t.notes.first())
                }
            } else
                Column(
                    Modifier.fillMaxWidth()
                        .clickable {
                            thread = t
                            go("Thread")
                        }
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        (if (t.done) "✓ " else "○ ") +
                            (t.anchor?.label()
                                ?: t.outdated?.let { it.label() + " · Outdated" }
                                ?: "General comment"),
                        style = MaterialTheme.typography.labelMedium,
                    )
                    ThreadContext(t)
                    Author(t.info(0))
                    Reactions(t, 0)
                    Markdown(
                        t.notes.first().substringAfter(" · "),
                        context = suggestionContext(t.anchor, t.info(0)),
                    )
                    var expanded by remember { mutableStateOf(false) }
                    var replying by remember { mutableStateOf(false) }
                    if (expanded) for (i in 1 until t.notes.size) Note(t, i)
                    FlowRow(Modifier.fillMaxWidth()) {
                        if (t.notes.size > 1)
                            Btn(if (expanded) "Hide replies" else "Replies · ${t.notes.size-1}") {
                                expanded = !expanded
                            }
                        if (!replying)
                            Btn(
                                if (
                                    drafts.any {
                                        it.sha == review.head &&
                                            it.reply == t.id &&
                                            it.body.isNotBlank()
                                    }
                                )
                                    "Reply draft"
                                else "Reply"
                            ) {
                                replying = true
                            }
                        if (t.anchor != null) Btn("Go to line") { jumpToDiscussion(t) }
                        if (t.resolve)
                            Btn(if (t.done) "Reopen" else "Resolve") {
                                confirm(
                                    Draft(review.head, reply = t.id),
                                    if (t.done) "Reopen" else "Resolve",
                                )
                            }
                        Btn("Thread") {
                            thread = t
                            go("Thread")
                        }
                    }
                    if (replying) InlineReply(t) { replying = false }
                }
        }
    }
    if (rows.size > threadLimit) Btn("More discussions") { threadLimit += 10 }
    HorizontalDivider()
}

@Composable
internal fun Reader.Conversation(t: Discussion) {
    if (screen == "Thread") ThreadContext(t)
    t.notes.indices.forEach { Note(t, it) }
    drafts
        .firstOrNull { it.reply == t.id && it.sha == review.head && it.body.isNotBlank() }
        ?.let {
            Section("Reply draft")
            Markdown(it.body, Modifier.padding(10.dp), suggestionContext(t.anchor))
        }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (screen != "Thread") {
            ActionButton("Reply", Modifier.weight(1f)) { edit(t.anchor, t.id) }
            Btn("Open thread") {
                thread = t
                go("Thread")
            }
        } else {
            if (t.anchor != null)
                ActionButton("Go to line", Modifier.weight(1f)) { jumpToDiscussion(t) }
            if (t.resolve)
                ActionButton(if (t.done) "Reopen" else "Resolve", Modifier.weight(1f)) {
                    confirm(Draft(review.head, reply = t.id), if (t.done) "Reopen" else "Resolve")
                }
        }
    }
}

@Composable
internal fun Reader.ThreadScreen(t: Discussion) {
    val active = ordered().filter { it.unresolved }
    val i = active.indexOf(t)
    Column(Modifier.fillMaxSize()) {
        key(t.id) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) { Conversation(t) }
        }
        HorizontalDivider(color = LocalContentColor.current)
        Row(
            Modifier.fillMaxWidth().padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (i > 0) Btn("‹ Prev.") { thread = active[i - 1] }
            ActionButton("Reply", Modifier.weight(1f), primary = true) { edit(t.anchor, t.id) }
            if (i >= 0 && i < active.lastIndex) Btn("Next. ›") { thread = active[i + 1] }
        }
    }
}
