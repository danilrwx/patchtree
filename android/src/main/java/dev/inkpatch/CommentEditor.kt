package dev.inkpatch

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.*

@Composable
internal fun Reader.Editor() {
    val d = draft ?: return
    val focus = remember { FocusRequester() }
    var preview by remember { mutableStateOf(false) }
    var remote by remember { mutableStateOf(false) }
    var quote by remember { mutableStateOf(false) }
    var discard by remember { mutableStateOf(false) }
    val history = remember { mutableListOf<TextFieldValue>() }
    fun change(value: TextFieldValue) {
        if (value.text != editing.text) {
            if (history.size >= 50) history.removeAt(0)
            history.add(editing)
        }
        editing = value
        save()
    }
    d.anchor?.let { a ->
        val discussion = review.threads.firstOrNull { it.id == d.reply }
        val parent = discussion?.notes?.lastOrNull()
        Cell(
            (if (quote) "▾ " else "▸ ") +
                a.label() +
                if (parent != null) " · " + discussion.info(discussion.notes.lastIndex).name else ""
        ) {
            quote = !quote
        }
        if (quote)
            Column(
                Modifier.heightIn(max = 140.dp).verticalScroll(rememberScrollState()).padding(8.dp)
            ) {
                if (parent != null)
                    Markdown(
                        parent.substringAfter(" · "),
                        context = suggestionContext(a, discussion.info(discussion.notes.lastIndex)),
                    )
                else
                    Text(
                        a.quote.lines().joinToString("\n") { CodeLine(it, tabWidth).text },
                        fontFamily = FontFamily.Monospace,
                    )
            }
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Btn(if (preview) "Edit" else "View") {
                preview = !preview
                remote = false
            }
            if (preview && source is Api)
                Btn(if (remote) "Local" else if ((source as Api).gh) "On GitHub" else "On GitLab") {
                    remote = !remote
                }
            Spacer(Modifier.weight(1f))
            if (!preview && history.isNotEmpty())
                Btn("Discard input") {
                    history.removeLastOrNull()?.let {
                        editing = it
                        save()
                    }
                }
            Options { item("Delete draft") { discard = true } }
        }
        HorizontalDivider()
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (preview && remote) RemoteMarkdown(editing.text, suggestionContext(d.anchor))
            else if (preview)
                Markdown(
                    editing.text,
                    Modifier.verticalScroll(rememberScrollState()).padding(12.dp),
                    suggestionContext(d.anchor),
                )
            else {
                BasicTextField(
                    editing,
                    ::change,
                    Modifier.fillMaxSize().padding(12.dp).focusRequester(focus),
                    textStyle =
                        MaterialTheme.typography.bodyLarge.copy(color = LocalContentColor.current),
                    cursorBrush = SolidColor(LocalContentColor.current),
                    decorationBox = { inner ->
                        if (editing.text.isEmpty())
                            Text(
                                "Write a comment…",
                                color = LocalContentColor.current.copy(alpha = .65f),
                            )
                        inner()
                    },
                )
                LaunchedEffect(Unit) { focus.requestFocus() }
            }
        }
        HorizontalDivider()
        if (!preview && !shortWindow()) {
            Bar {
                val tick = 96.toChar().toString()
                val anchor = d.anchor
                if (anchor != null && !anchor.left && d.reply.isEmpty())
                    Btn("Edit") {
                        val fence =
                            tick.repeat(
                                maxOf(
                                    3,
                                    (Regex("`+").findAll(anchor.quote).maxOfOrNull {
                                        it.value.length
                                    } ?: 0) + 1,
                                )
                            )
                        val range =
                            if (source is Api && !(source as Api).gh && anchor.start > 0)
                                ":-${anchor.number - anchor.start}+0"
                            else ""
                        val prefix =
                            editing.text.trimEnd().let { if (it.isEmpty()) "" else it + "\n\n" } +
                                fence +
                                "suggestion" +
                                range +
                                "\n"
                        change(
                            TextFieldValue(
                                prefix + anchor.quote + "\n" + fence,
                                TextRange(prefix.length, prefix.length + anchor.quote.length),
                            )
                        )
                    }
                for ((name, pair) in
                    mapOf(
                        "Code" to (tick to tick),
                        "Block" to ("$tick$tick$tick\n" to "\n$tick$tick$tick"),
                        "Quote" to ("> " to ""),
                        "List" to ("- " to ""),
                        "Link" to ("[" to "](https://)"),
                    )) {
                    Btn(name) {
                        val a = editing.selection.min
                        val b = editing.selection.max
                        val s = editing.text
                        change(
                            TextFieldValue(
                                s.replaceRange(a, b, pair.first + s.substring(a, b) + pair.second),
                                TextRange(b + pair.first.length),
                            )
                        )
                    }
                }
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val current = d.sha == review.head
            val allowed = reviewAction in review.actions
            Text(
                when {
                    !current -> "Diff updated"
                    !allowed -> "Local only"
                    editing.text.isBlank() -> "Markdown"
                    else -> "Draft saved"
                },
                Modifier.weight(1f),
                style = MaterialTheme.typography.labelMedium,
            )
            if (
                allowed &&
                    current &&
                    reviewAction == "Comment" &&
                    gitlabWriter() != null &&
                    editing.text.isNotBlank()
            )
                Btn("Add to review") { confirm(d, "Add to review") }
            if (allowed && current)
                ActionButton(
                    if (reviewAction == "Comment") "Send" else reviewAction,
                    primary = true,
                    enabled = editing.text.isNotBlank(),
                ) {
                    confirm(d, reviewAction)
                }
            else ActionButton("Done") { back() }
        }
    }
    if (discard)
        AlertDialog(
            onDismissRequest = { discard = false },
            title = { Text("Delete draft?") },
            confirmButton = {
                Btn("Delete") {
                    dropDraft()
                    back()
                }
            },
            dismissButton = { Btn("Cancel") { discard = false } },
        )
}
