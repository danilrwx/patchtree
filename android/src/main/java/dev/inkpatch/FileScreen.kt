package dev.inkpatch

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import kotlinx.coroutines.*

internal fun Reader.revealFileTarget() {
    fileX = HorizontalPosition(reveal = true)
    fileScroll = LazyListState(target)
}

fun Anchor.label() = "$path · ${if(left)"base" else "head"} ${if(start>0) "$start–" else ""}$number"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun Reader.Full(camera: CameraSpace?) {
    val index = activeIndex(pos.sha, pos.path)
    MinimalHeader(camera)
    ReadingIndex(index)
    fileSymbol?.let { p ->
        SymbolSheet(
            p,
            Anchor(p.path, p.line, p.sha == review.base, full[p.line - 1]),
            index,
            onDismiss = { fileSymbol = null },
        )
    }
    key(fileScroll) { FileContents() }
}

@Composable
private fun Reader.FileContents() {
    val colors = LocalCode.current
    val fileLines = full
    val tokens = syntaxRows(pos.path, fileLines)
    val horizontal = fileX
    val state = fileScroll
    val scale = LocalInterfaceScale.current
    val sp = font() / scale
    fileQuery?.let { query ->
        val hits by
            produceState(emptyList<Int>(), query, full) {
                val lines = full
                value =
                    withContext(Dispatchers.Default) {
                        if (query.isBlank()) emptyList()
                        else lines.indices.filter { lines[it].contains(query) }
                    }
            }
        Row(
            Modifier.fillMaxWidth().padding(start = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BasicTextField(
                query,
                { fileQuery = it },
                Modifier.weight(1f).heightIn(min = 44.dp).semantics {
                    contentDescription = "Find in file"
                },
                singleLine = true,
                textStyle =
                    MaterialTheme.typography.bodyMedium.copy(
                        color = LocalContentColor.current,
                        fontFamily = FontFamily.Monospace,
                    ),
                cursorBrush = SolidColor(LocalContentColor.current),
                decorationBox = { inner ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        if (query.isEmpty()) Text("Find…")
                        inner()
                    }
                },
            )
            Text(
                "${hits.indexOf(target)+1} / ${hits.size}",
                style = MaterialTheme.typography.labelMedium,
            )
            for (dir in listOf(-1, 1)) IconButton(
                enabled = hits.isNotEmpty(),
                onClick = {
                    target =
                        if (dir > 0) hits.firstOrNull { it > target } ?: hits.first()
                        else hits.lastOrNull { it < target } ?: hits.last()
                    fileWord = query
                    destinationColumn = -1
                    revealFileTarget()
                },
                modifier =
                    Modifier.semantics { contentDescription = if (dir > 0) "Next" else "Previous" },
            ) {
                Text(if (dir > 0) "↓" else "↑", fontSize = 22.sp)
            }
            IconButton(
                onClick = { fileQuery = null },
                modifier = Modifier.semantics { contentDescription = "Close search" },
            ) {
                Text("×", fontSize = 24.sp)
            }
        }
    }
    HorizontalDivider()
    val preview = previewScroll(state, fileSymbol?.line?.minus(1))
    val widths = remember(preview, sp, wrap, tabWidth) { VisibleWidths(preview, horizontal) }
    val digits = fileLines.size.toString().length
    val rule = ruleColor()
    val space = with(LocalDensity.current) { sp.sp.toDp() * 0.61f }
    val numberStyle = codeTextStyle.copy(fontSize = sp.sp)
    val measurer = rememberTextMeasurer()
    val numberWidth =
        with(LocalDensity.current) {
            measurer.measure("0".repeat(digits), numberStyle).size.width.toDp()
        }
    val lineHeight = pageLineHeight()
    Column(Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.weight(1f)
                .codePan(wrap, widths)
                .pageSwipes(paged, preview, scope, lineHeight, overlap),
            userScrollEnabled = !paged,
            state = preview,
            contentPadding = previewSpace(preview, state),
        ) {
            itemsIndexed(fileLines) { i, s ->
                val line = remember(s, tabWidth) { CodeLine(s, tabWidth) }
                var marked: IntRange? = null
                val text = buildAnnotatedString {
                    append(line.text)
                    paint(tokens[i], colors, line)
                    if (i == target) {
                        val col =
                            if (destinationColumn >= 0 && i == pos.line - 1)
                                s.toByteArray()
                                    .take(destinationColumn)
                                    .toByteArray()
                                    .decodeToString()
                                    .length
                            else s.indexOf(fileWord)
                        if (col >= 0 && fileWord.isNotEmpty() && s.startsWith(fileWord, col)) {
                            marked = line.display(col) until line.display(col + fileWord.length)
                            addStyle(
                                SpanStyle(
                                    fontWeight = FontWeight.Bold,
                                    color =
                                        if (mode == 2) MaterialTheme.colorScheme.surface
                                        else Color.Unspecified,
                                    background =
                                        if (mode == 2) MaterialTheme.colorScheme.onSurface
                                        else Color.Unspecified,
                                ),
                                line.display(col),
                                line.display(col + fileWord.length),
                            )
                        }
                    }
                }
                var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
                if (i == target && horizontal.reveal)
                    RevealMatch(preview, i, horizontal, layout, marked, wrap)
                Row(
                    Modifier.fillMaxWidth()
                        .clearAndSetSemantics { contentDescription = "${i+1} $s" }
                        .then(
                            if (i == target) Modifier.border(1.dp, LocalContentColor.current)
                            else Modifier
                        )
                        .padding(horizontal = 3.dp)
                        .gutterRule(numberWidth + space, rule)
                        .padding(vertical = 3.dp)
                ) {
                    Text(
                        (i + 1).toString(),
                        Modifier.width(numberWidth + space * 2).padding(end = space * 2),
                        textAlign = TextAlign.End,
                        fontSize = sp.sp,
                        lineHeight = (sp * 1.43).sp,
                        style = codeTextStyle,
                        softWrap = false,
                    )
                    Text(
                        text,
                        Modifier.weight(1f).codeScroll(wrap, widths, i).pointerInput(
                            s,
                            tabWidth,
                            i,
                        ) {
                            detectCodeTap { tap ->
                                val offset =
                                    line.original(
                                        layout?.getOffsetForPosition(tap) ?: return@detectCodeTap
                                    )
                                val match =
                                    identifier.findAll(s).firstOrNull { offset in it.range }
                                        ?: return@detectCodeTap
                                word = match.value
                                fileSymbol = pos.copy(line = i + 1, offset = match.range.first)
                            }
                        },
                        softWrap = wrap,
                        onTextLayout = { layout = it },
                        fontSize = sp.sp,
                        lineHeight = (sp * 1.43).sp,
                        style = codeTextStyle,
                    )
                }
            }
        }
    }
}
