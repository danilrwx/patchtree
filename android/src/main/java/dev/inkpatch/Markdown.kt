package dev.inkpatch

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.*
import org.commonmark.ext.gfm.strikethrough.*
import org.commonmark.ext.gfm.tables.*
import org.commonmark.node.*
import org.commonmark.node.Text as Literal
import org.commonmark.parser.IncludeSourceSpans
import org.commonmark.parser.Parser

private val parser =
    Parser.builder()
        .extensions(listOf(StrikethroughExtension.create(), TablesExtension.create()))
        .build()

private fun Node.children() = generateSequence(firstChild) { it.next }

private val htmlComment = Regex("""<!--[\s\S]*?-->""")

private val mention =
    Regex("""(?<![\w@])@[a-zA-Z0-9_][a-zA-Z0-9_.-]*[a-zA-Z0-9_-]|(?<![\w@])@[a-zA-Z0-9_]""")

private fun AnnotatedString.Builder.inlineNodes(
    parent: Node,
    depth: Int = 0,
    mentionStyle: SpanStyle = SpanStyle(fontWeight = FontWeight.Bold),
) {
    if (depth > 32) return
    for (node in parent.children()) {
        when (node) {
            is Literal -> {
                val start = length
                append(node.literal)
                mention.findAll(node.literal).forEach { m ->
                    addStyle(mentionStyle, start + m.range.first, start + m.range.last + 1)
                }
            }
            is Code ->
                withStyle(
                    SpanStyle(
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        fontSize = 0.93.em,
                    )
                ) {
                    append(node.literal)
                }
            is SoftLineBreak,
            is HardLineBreak -> append("\n")
            is HtmlInline -> append(node.literal.replace(htmlComment, ""))
            is Link -> {
                withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) {
                    inlineNodes(node, depth + 1, mentionStyle)
                }
                if (node.destination != node.firstChild?.let { (it as? Literal)?.literal })
                    withStyle(SpanStyle(fontSize = 0.85.em)) { append(" (${node.destination})") }
            }
            is Image -> {
                append("▧ ")
                inlineNodes(node, depth + 1, mentionStyle)
            }
            is StrongEmphasis ->
                withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                    inlineNodes(node, depth + 1, mentionStyle)
                }
            is Emphasis ->
                withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
                    inlineNodes(node, depth + 1, mentionStyle)
                }
            is Strikethrough ->
                withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) {
                    inlineNodes(node, depth + 1, mentionStyle)
                }
            else -> inlineNodes(node, depth + 1, mentionStyle)
        }
    }
}

internal fun markdown(raw: String) = buildAnnotatedString { inlineNodes(parser.parse(raw)) }

private val taskParser =
    Parser.builder()
        .includeSourceSpans(IncludeSourceSpans.BLOCKS)
        .extensions(listOf(StrikethroughExtension.create(), TablesExtension.create()))
        .build()

internal data class ChecklistTask(val offset: Int, val checked: Boolean, val label: String) {
    fun toggle(raw: String): String {
        check(raw[offset] in " xX" && (raw[offset] != ' ') == checked)
        return raw.replaceRange(offset, offset + 1, if (checked) " " else "x")
    }
}

internal fun checklistDocument(raw: String): Pair<Node, Map<ListItem, ChecklistTask>> {
    val document = taskParser.parse(raw)
    val tasks = mutableMapOf<ListItem, ChecklistTask>()
    document.accept(
        object : AbstractVisitor() {
            override fun visit(item: ListItem) {
                val paragraph = item.firstChild as? org.commonmark.node.Paragraph
                val offset = paragraph?.sourceSpans?.firstOrNull()?.inputIndex
                val text = paragraph?.firstChild as? Literal
                if (
                    offset != null &&
                        text != null &&
                        text.literal.length >= 4 &&
                        raw.length >= offset + 4 &&
                        raw[offset] == '[' &&
                        raw[offset + 1] in " xX" &&
                        raw[offset + 2] == ']' &&
                        raw[offset + 3] in " \t" &&
                        raw.regionMatches(offset, text.literal, 0, 3)
                ) {
                    text.literal = text.literal.drop(3).trimStart()
                    tasks[item] =
                        ChecklistTask(
                            offset + 1,
                            raw[offset + 1] != ' ',
                            buildAnnotatedString { inlineNodes(paragraph) }.text,
                        )
                }
                visitChildren(item)
            }
        }
    )
    return document to tasks
}

private class Checklist(
    val tasks: Map<ListItem, ChecklistTask>,
    val toggle: ((ChecklistTask) -> Unit)?,
)

@Composable
private fun TaskBox(task: ChecklistTask, color: Boolean, toggle: ((ChecklistTask) -> Unit)?) {
    val ink = LocalContentColor.current
    val accent = if (color && task.checked) Color(0xff18754b) else ink
    val shape = RoundedCornerShape(4.dp)
    Box(
        Modifier.size(36.dp)
            .semantics { contentDescription = task.label }
            .toggleable(value = task.checked, enabled = toggle != null, role = Role.Checkbox) {
                toggle?.invoke(task)
            },
        contentAlignment = androidx.compose.ui.Alignment.Center,
    ) {
        Canvas(
            Modifier.size(19.dp)
                .border(1.5.dp, accent, shape)
                .background(if (task.checked && color) accent else Color.Transparent, shape)
        ) {
            if (task.checked) {
                val mark = if (color) Color.White else ink
                val mid = Offset(size.width * .42f, size.height * .68f)
                drawLine(
                    mark,
                    Offset(size.width * .22f, size.height * .49f),
                    mid,
                    2.dp.toPx(),
                    StrokeCap.Round,
                )
                drawLine(
                    mark,
                    mid,
                    Offset(size.width * .79f, size.height * .30f),
                    2.dp.toPx(),
                    StrokeCap.Round,
                )
            }
        }
    }
}

@Composable
internal fun Markdown(
    raw: String,
    modifier: Modifier = Modifier,
    context: SuggestionContext = SuggestionContext(null, null, emptyList(), false, 13),
    onTask: ((ChecklistTask) -> Unit)? = null,
) {
    val (document, tasks) =
        remember(raw) {
            if (raw.contains("[ ]") || raw.contains("[x]", ignoreCase = true))
                checklistDocument(raw)
            else parser.parse(raw) to emptyMap<ListItem, ChecklistTask>()
        }
    val changes =
        remember(document, context) {
            val map = mutableMapOf<FencedCodeBlock, Suggestion>()
            document.accept(
                object : AbstractVisitor() {
                    override fun visit(node: FencedCodeBlock) {
                        if (isSuggestion(node.info))
                            map[node] = context.change(node.info, node.literal, map.size)
                    }
                }
            )
            map
        }
    SelectionContainer {
        Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Blocks(document, 0, changes, context, Checklist(tasks, onTask))
        }
    }
}

@Composable
private fun Blocks(
    parent: Node,
    depth: Int,
    changes: Map<FencedCodeBlock, Suggestion>,
    context: SuggestionContext,
    checklist: Checklist,
) {
    if (depth > 12) return
    var number = (parent as? OrderedList)?.markerStartNumber ?: 1
    for (node in parent.children()) {
        when (node) {
            is Heading,
            is org.commonmark.node.Paragraph -> {
                val palette = LocalCode.current.palette
                val content =
                    remember(node, palette, context.color) {
                        val style =
                            if (context.color)
                                SpanStyle(
                                    fontWeight = FontWeight.SemiBold,
                                    color = palette.accent,
                                    background = palette.hunk,
                                )
                            else SpanStyle(fontWeight = FontWeight.Bold)
                        buildAnnotatedString { inlineNodes(node, mentionStyle = style) }
                    }
                val style =
                    when {
                        node !is Heading -> MaterialTheme.typography.bodyLarge
                        node.level <= 2 -> MaterialTheme.typography.titleLarge
                        else -> MaterialTheme.typography.titleMedium
                    }
                Text(
                    content,
                    style = style,
                    fontWeight = if (node is Heading) FontWeight.Bold else null,
                )
            }
            is BlockQuote ->
                Row(Modifier.height(IntrinsicSize.Min)) {
                    Box(Modifier.width(3.dp).fillMaxHeight().background(LocalContentColor.current))
                    Column(
                        Modifier.padding(start = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Blocks(node, depth + 1, changes, context, checklist)
                    }
                }
            is FencedCodeBlock,
            is IndentedCodeBlock -> {
                val change = if (node is FencedCodeBlock) changes[node] else null
                if (change != null) {
                    SuggestedChange(change, context)
                    continue
                }
                val code =
                    if (node is FencedCodeBlock) node.literal
                    else (node as IndentedCodeBlock).literal
                Column(
                    Modifier.fillMaxWidth()
                        .border(1.dp, MaterialTheme.colorScheme.outline)
                        .padding(10.dp)
                ) {
                    if (node is FencedCodeBlock && node.info.isNotBlank())
                        Text(node.info, style = MaterialTheme.typography.labelSmall)
                    Text(
                        highlightedBlock(
                            (node as? FencedCodeBlock)?.info?.substringBefore(' ').orEmpty(),
                            code.trimEnd('\n'),
                        ),
                        fontFamily = FontFamily.Monospace,
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                    )
                }
            }
            is ListItem -> {
                val task = checklist.tasks[node]
                val marker = if (parent is OrderedList) "${number++}. " else "•  "
                Row {
                    if (task == null) Text(marker, fontWeight = FontWeight.Bold)
                    else TaskBox(task, context.color, checklist.toggle)
                    Column(
                        Modifier.weight(1f).padding(top = if (task == null) 0.dp else 6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Blocks(node, depth + 1, changes, context, checklist)
                    }
                }
            }
            is ThematicBreak -> HorizontalDivider()
            is HtmlBlock ->
                node.literal.replace(htmlComment, "").takeIf { it.isNotBlank() }?.let { Text(it) }
            is TableBlock ->
                Column(Modifier.horizontalScroll(rememberScrollState())) {
                    node.children().forEach { section ->
                        section.children().forEach { row ->
                            Row(Modifier.height(IntrinsicSize.Min)) {
                                row.children().forEach { cell ->
                                    Text(
                                        buildAnnotatedString { inlineNodes(cell) },
                                        Modifier.width(144.dp)
                                            .fillMaxHeight()
                                            .border(0.5.dp, MaterialTheme.colorScheme.outline)
                                            .padding(6.dp),
                                        fontWeight =
                                            if (section is TableHead) FontWeight.Bold else null,
                                    )
                                }
                            }
                        }
                    }
                }
            else -> Blocks(node, depth + 1, changes, context, checklist)
        }
    }
}

@Composable
fun Reader.Note(thread: Discussion, i: Int) {
    val info = thread.info(i)
    val note = thread.notes[i]
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Author(info)
        Reactions(thread, i)
        Markdown(note.substringAfter(" · "), context = suggestionContext(thread.anchor, info))
        NoteActions(info, note.substringAfter(" · "))
    }
    HorizontalDivider()
}

fun summary(note: String): AnnotatedString {
    val document = parser.parse(note.substringAfter(" · "))
    val first =
        document.children().firstOrNull {
            it !is HtmlBlock || it.literal.replace(htmlComment, "").isNotBlank()
        } ?: return AnnotatedString("")
    return buildAnnotatedString {
            when (first) {
                is FencedCodeBlock ->
                    if (isSuggestion(first.info)) append("Предложение изменения")
                    else append(first.literal.lineSequence().first())
                is IndentedCodeBlock -> append(first.literal.lineSequence().first())
                else -> inlineNodes(first)
            }
        }
        .let {
            it.subSequence(0, it.text.indexOf('\n').let { end -> if (end < 0) it.length else end })
        }
}

internal fun githubNote(
    note: org.json.JSONObject,
    root: org.json.JSONObject,
    head: String,
): NoteInfo {
    val info = noteInfo(note, true)
    val end = root.optInt("line")
    if (
        end <= 0 ||
            root.str("side") != "RIGHT" ||
            root.str("commit_id") != head ||
            !note.str("body").contains("suggestion")
    )
        return info
    val start = root.optInt("start_line").takeIf { it > 0 } ?: end
    val changes = mutableListOf<Suggestion>()
    parser
        .parse(note.str("body"))
        .accept(
            object : AbstractVisitor() {
                override fun visit(node: FencedCodeBlock) {
                    if (node.info.trim() == "suggestion")
                        changes.add(
                            Suggestion(
                                start,
                                end,
                                null,
                                node.literal,
                                applicable = true,
                                id = changes.size.toLong() + 1,
                            )
                        )
                }
            }
        )
    return info.copy(suggestions = changes)
}
