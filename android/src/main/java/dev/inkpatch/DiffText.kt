package dev.inkpatch

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*

@Composable
internal fun Reader.DiffText(
    modifier: Modifier,
    l: Line,
    n: Int,
    i: Int,
    side: Boolean?,
    feedLayout: DiffLayout,
    preview: LazyListState,
    widths: VisibleWidths,
    tokens: Tokens,
    changes: WordChanges?,
    sp: Float,
    onSymbol: () -> Unit,
) {
    val ink = LocalContentColor.current
    val colors = LocalCode.current
    val horizontal = diffX
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val line = remember(l.text, tabWidth) { CodeLine(l.text, tabWidth) }
    val marked =
        selected
            ?.takeIf { selectedFile == n && it.first == i }
            ?.second
            ?.takeIf { it.last < l.text.length }
            ?.let { line.display(it.first) until line.display(it.last + 1) }
    if (
        horizontal.reveal &&
            selectedFile == n &&
            selected?.first == i &&
            (side == null || side == (l.new == null))
    ) {
        RevealMatch(preview, feedLayout.row(n, i), horizontal, layout, marked, wrap)
    }
    val text = buildAnnotatedString {
        append(line.text)
        paint(tokens[i], colors, line)
        markWords(line, changes, l.sign == '+', colors, mode)
        if (marked != null && marked.last < length)
            addStyle(
                SpanStyle(
                    fontWeight = FontWeight.Bold,
                    background = if (mode == 2) ink else Color.Unspecified,
                    color =
                        if (mode == 2) MaterialTheme.colorScheme.background else Color.Unspecified,
                ),
                marked.first,
                marked.last + 1,
            )
    }
    Text(
        text,
        modifier
            .codeScroll(wrap, widths, feedLayout.row(n, i), side == false)
            .drawBehind {
                if (mode != 2 && marked != null && marked.last < line.text.length) {
                    layout?.getPathForRange(marked.first, marked.last + 1)?.let {
                        drawPath(
                            it,
                            ink,
                            style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()),
                        )
                    }
                }
            }
            .pointerInput(l, tabWidth, side, n, i) {
                detectCodeTap { p ->
                    val offset =
                        line.original(layout?.getOffsetForPosition(p) ?: return@detectCodeTap)
                    val match =
                        identifier.findAll(l.text).firstOrNull { offset in it.range }
                            ?: return@detectCodeTap
                    selectedFile = n
                    selected = i to match.range
                    word = match.value
                    onSymbol()
                }
            },
        style = codeTextStyle,
        fontSize = sp.sp,
        lineHeight = (sp * 1.43).sp,
        softWrap = wrap,
        onTextLayout = { layout = it },
    )
}
