package dev.inkpatch

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun Reader.Diff(dark: Boolean, mobileTabs: ReviewTabScroll?) {
    val selection = remember(feed) { mutableStateOf<Pair<IntRange, Boolean>?>(null) }
    commit?.let { Cell(it.sha.take(8) + "  " + it.title + "   ×") { restoreDiff?.invoke() } }
    val server = gitlabWriter()
    LaunchedEffect(server, entry, review.head) {
        val e = entry
        if (server != null)
            try {
                remoteDrafts = withContext(Dispatchers.IO) { server.serverDrafts(e) }
            } catch (ex: CancellationException) {
                throw ex
            } catch (_: Exception) {
                message = "GitLab drafts unavailable"
            }
    }
    val pendingLines =
        remember(remoteDrafts, review, server) {
            if (server == null) emptyMap()
            else
                remoteDrafts
                    .mapNotNull { row -> row.anchorFor(review)?.let { it to row } }
                    .groupBy { it.first.number }
        }
    val feedLayout = feed
    val colors = LocalCode.current
    LaunchedEffect(scroll, feedLayout) {
        snapshotFlow { feedLayout.fileAt(scroll.firstVisibleItemIndex) }.collect { fileIndex = it }
    }
    val visible by
        remember(scroll, feedLayout) {
            derivedStateOf(structuralEqualityPolicy()) {
                val start = scroll.firstVisibleItemIndex
                val end = scroll.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: start
                feedLayout.fileAt(start)..feedLayout.fileAt(end)
            }
        }
    val tokenRows = remember(feedLayout, colors) { mutableStateMapOf<Int, Tokens>() }
    for (n in visible) if (n !in feedLayout.closed)
        key(n) {
            val part = feedLayout.parts[n]
            val parsed = syntaxRows(part.patch.path, diff = feedLayout.parsed(n).lines)
            SideEffect { if (parsed.isNotEmpty() && tokenRows[n] !== parsed) tokenRows[n] = parsed }
            DisposableEffect(n, tokenRows) { onDispose { tokenRows.remove(n) } }
        }
    val byLine =
        remember(review.threads, resolved) {
            review.threads.filter { !it.done || resolved }.groupBy { it.anchor?.number }
        }
    val scale = LocalInterfaceScale.current
    val sp = font() / scale
    val horizontal = diffX
    val density = LocalDensity.current
    val index =
        if (fileIndex in feedLayout.closed || feedLayout.parts[fileIndex].image) null
        else {
            val part = feedLayout.parts[fileIndex]
            val left = remember(part) { feedLayout.parsed(fileIndex).lines.none { it.new != null } }
            activeIndex(
                if (left) review.base else review.head,
                if (left) part.patch.old else part.patch.path,
            )
        }
    val space = with(density) { sp.sp.toDp() * 0.61f }
    val leading = space * 3
    val rule = ruleColor()
    val ink = LocalContentColor.current
    val soft =
        when {
            mode == 0 -> Color.Transparent
            mode == 2 -> colors.palette.header
            dark -> Color(0xff141414)
            else -> Color(0xfff1f1ed)
        }

    ReadingIndex(index)
    if (reanchor) Text("Tap the new line number")
    HorizontalDivider()
    Column(Modifier.fillMaxSize()) {
        val focus =
            if (symbol == null) null else selected?.let { feedLayout.row(selectedFile, it.first) }
        val preview = previewScroll(scroll, focus)
        val widths =
            remember(preview, feedLayout, sp, wrap, tabWidth) { VisibleWidths(preview, horizontal) }
        val lineHeight = pageLineHeight()
        if (horizontal.reveal && selected == null) {
            LaunchedEffect(preview) {
                val current = preview.firstVisibleItemIndex
                val height =
                    snapshotFlow { preview.layoutInfo.viewportSize.height }.first { it > 0 }
                horizontal.reveal = false
                preview.scrollToItem(current, -height / 4)
            }
        }
        LazyColumn(
            Modifier.weight(1f)
                .codePan(wrap, widths)
                .pageSwipes(paged, preview, scope, lineHeight, overlap, mobileTabs),
            userScrollEnabled = !paged,
            state = preview,
            contentPadding = previewSpace(preview, scroll),
        ) {
            feedLayout.visibleFiles.forEach { n ->
                val part = feedLayout.parts[n]
                stickyHeader(key = "header-$n") {
                    FileRow(n, true) { closeFile(n, n !in feed.closed) }
                }
                if (n in feedLayout.closed) return@forEach
                if (part.image) {
                    item(key = "image-$n") { ImageDiff(part.patch) }
                    return@forEach
                }
                items(feedLayout.count(n), key = { i -> "code-$n-$i" }) { visual ->
                    val i = feedLayout.sourceAt(n, visual)
                    val other = feedLayout.sourceAt(n, visual, true)
                    val f = part.patch
                    val parsed = remember(part) { feedLayout.parsed(n) }
                    val l = parsed.lines[i]
                    if (
                        ignoreSpacing &&
                            i in parsed.spacing &&
                            pendingLines[l.old].isNullOrEmpty() &&
                            pendingLines[parsed.lines[other].new].isNullOrEmpty() &&
                            !(selectedFile == n && selected?.first == i) &&
                            byLine[l.old].isNullOrEmpty() &&
                            byLine[parsed.lines[other].new].isNullOrEmpty()
                    )
                        return@items
                    val folded = foldedSections[n].orEmpty()
                    val sections = parsed.sections
                    val tokens = tokenRows[n].orEmpty()
                    val gutter =
                        with(density) {
                            (sp - 2 / scale).sp.toDp() * (parsed.digits * 0.64f) + space + 2.dp
                        }

                    if (l.sign == '@') {
                        val ordinal = sections.binarySearch(i)
                        if (
                            !part.fullWidth &&
                                !f.incomplete &&
                                (ordinal > 0 ||
                                    !l.text.startsWith("@ -1,") && !l.text.startsWith("@ -1 "))
                        ) {
                            Btn(
                                if (ordinal in part.expanded?.gaps.orEmpty()) "Hide context"
                                else "↑ Context"
                            ) {
                                context(n, ordinal)
                            }
                        }
                        Text(
                            (if (i in folded) "▸  " else "▾  ") +
                                "@" +
                                l.text +
                                "   ·   ${sections.binarySearch(i)+1}/${sections.size}",
                            Modifier.fillMaxWidth()
                                .clickable {
                                    foldedSections[n] = if (i in folded) folded - i else folded + i
                                }
                                .background(if (mode == 2) colors.palette.hunk else soft)
                                .padding(vertical = 5.dp, horizontal = 6.dp),
                            style = MaterialTheme.typography.bodySmall,
                        )
                        HorizontalDivider()
                        return@items
                    }
                    if (
                        folded.isNotEmpty() &&
                            sections.getOrNull(-sections.binarySearch(i) - 2) in folded
                    )
                        return@items
                    fun backgroundFor(l: Line) =
                        when {
                            l.sign !in "+-" || mode == 0 -> Color.Transparent
                            mode == 1 && l.sign == '+' ->
                                if (dark) Color(0xff151515) else Color(0xffe9e9e4)
                            mode == 1 -> if (dark) Color(0xff242424) else Color(0xffdeded8)
                            l.sign == '+' -> colors.palette.add
                            else -> colors.palette.del
                        }
                    val two = feedLayout.split && !part.fullWidth
                    val changes =
                        if (wordChanges && l.sign in "+-")
                            remember(part, i) {
                                val row = part.pairs.rowOf(i)
                                val oldRow = part.pairs.sourceAt(row)
                                val newRow = part.pairs.sourceAt(row, true)
                                if (oldRow == newRow) null
                                else wordDiff(parsed.lines[oldRow].text, parsed.lines[newRow].text)
                            }
                        else null
                    @Composable
                    fun RowScope.CodeCell(i: Int, side: Boolean?) {
                        val l = parsed.lines[i]
                        if (side != null && l.number(side) == null) {
                            Spacer(Modifier.weight(1f))
                            return
                        }
                        fun anchor(left: Boolean) =
                            Anchor(
                                if (left) f.old else f.path,
                                (if (left) l.old else l.new) ?: 0,
                                left,
                                l.text,
                            )
                        // One traversal target per line. Both gutter actions stay available to
                        // screen readers.
                        Row(
                            Modifier.weight(1f)
                                .then(
                                    if (two) Modifier
                                    else
                                        Modifier.background(backgroundFor(l))
                                            .gutterRule(gutter, rule, if (part.fullWidth) 1 else 2)
                                )
                                .clearAndSetSemantics {
                                    val change =
                                        when (l.sign) {
                                            '+' -> "added"
                                            '-' -> "deleted"
                                            else -> ""
                                        }
                                    contentDescription =
                                        listOfNotNull(
                                                (if (side == true) l.old else l.new ?: l.old)
                                                    ?.toString(),
                                                change,
                                                l.text,
                                            )
                                            .filter(String::isNotBlank)
                                            .joinToString(" ")
                                    customActions = buildList {
                                        if (l.old != null && side != false)
                                            add(
                                                CustomAccessibilityAction(
                                                    "Comment on old line ${l.old}"
                                                ) {
                                                    edit(anchor(true))
                                                    true
                                                }
                                            )
                                        if (l.new != null && side != true)
                                            add(
                                                CustomAccessibilityAction(
                                                    "Comment on new line ${l.new}"
                                                ) {
                                                    edit(anchor(false))
                                                    true
                                                }
                                            )
                                    }
                                }
                        ) {
                            for (left in
                                if (side != null) listOf(side)
                                else if (part.fullWidth) listOf(l.new == null)
                                else listOf(true, false)) {
                                val a = anchor(left)
                                Text(
                                    if (a.number > 0) a.number.toString() else "",
                                    commentGutter(
                                            Modifier.width(gutter),
                                            preview,
                                            feedLayout,
                                            n,
                                            visual,
                                            i,
                                            left,
                                            a,
                                            selection,
                                            ink,
                                        )
                                        .padding(end = space),
                                    textAlign = TextAlign.End,
                                    lineHeight = (sp * 1.43).sp,
                                    fontSize = (sp - 2 / scale).sp,
                                    fontFamily = FontFamily.Monospace,
                                )
                            }
                            if (mode == 2) Spacer(Modifier.width(space))
                            else
                                Text(
                                    l.sign.toString(),
                                    Modifier.width(if (two) space * 2 else leading),
                                    lineHeight = (sp * 1.43).sp,
                                    textAlign = TextAlign.Center,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = sp.sp,
                                )
                            DiffText(
                                Modifier.weight(1f),
                                l,
                                n,
                                i,
                                side,
                                feedLayout,
                                preview,
                                widths,
                                tokens,
                                changes,
                                sp,
                            ) {
                                symbol = anchor(side ?: (l.new == null))
                            }
                        }
                    }
                    Row(
                        Modifier.fillMaxWidth()
                            .then(
                                if (two)
                                    Modifier.drawBehind {
                                        val x = size.width / 2f
                                        val right = parsed.lines[other]
                                        val half = androidx.compose.ui.geometry.Size(x, size.height)
                                        drawRect(
                                            if (l.old == null) soft else backgroundFor(l),
                                            size = half,
                                        )
                                        drawRect(
                                            if (right.new == null) soft else backgroundFor(right),
                                            Offset(x, 0f),
                                            half,
                                        )
                                        val g = gutter.roundToPx() - .5f
                                        if (l.old != null)
                                            drawLine(
                                                rule,
                                                Offset(g, 0f),
                                                Offset(g, size.height),
                                                1f,
                                            )
                                        if (right.new != null)
                                            drawLine(
                                                rule,
                                                Offset(x + g, 0f),
                                                Offset(x + g, size.height),
                                                1f,
                                            )
                                        drawLine(
                                            rule,
                                            Offset(x, 0f),
                                            Offset(x, size.height),
                                            strokeWidth = 1f,
                                        )
                                    }
                                else Modifier
                            )
                    ) {
                        if (two) {
                            CodeCell(i, true)
                            CodeCell(other, false)
                        } else CodeCell(i, null)
                    }
                    val rightLine = parsed.lines[other]
                    if (pendingLines.isNotEmpty()) {
                        (pendingLines[l.old].orEmpty() + pendingLines[rightLine.new].orEmpty())
                            .distinctBy { it.second.id }
                            .forEach { (anchor, row) ->
                                if (matches(f, l, anchor) || matches(f, rightLine, anchor))
                                    key(row.id) {
                                        DraftCard(row) { updated ->
                                            remoteDrafts =
                                                remoteDrafts.mapNotNull {
                                                    if (it.id == row.id) updated else it
                                                }
                                        }
                                    }
                            }
                    }
                    (byLine[l.old].orEmpty() + byLine[rightLine.new].orEmpty())
                        .distinctBy { it.id }
                        .filter { matches(f, l, it.anchor) || matches(f, rightLine, it.anchor) }
                        .forEach { t ->
                            val leftThread = t.anchor?.left == true
                            Box(
                                Modifier.fillMaxWidth()
                                    .background(if (two) soft else Color.Transparent)
                            ) {
                                Column(
                                    Modifier.align(
                                            if (leftThread) Alignment.TopStart else Alignment.TopEnd
                                        )
                                        .fillMaxWidth(if (two) .5f else 1f)
                                        .background(MaterialTheme.colorScheme.surface)
                                ) {
                                    HorizontalDivider(color = LocalContentColor.current)
                                    Row(
                                        Modifier.fillMaxWidth()
                                            .clickable { opened = if (opened == t.id) "" else t.id }
                                            .heightIn(min = 48.dp)
                                            .padding(8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(if (opened == t.id) "▾  " else "▸  ", fontSize = 18.sp)
                                        Text(
                                            (if (t.done) "✓ " else "○ ") +
                                                t.info(0).name +
                                                (if (t.info(0).bot) " · Bot" else "") +
                                                "   ",
                                            Modifier.widthIn(max = 112.dp),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            fontWeight = FontWeight.Bold,
                                        )
                                        Text(
                                            remember(t) { summary(t.notes.first()) },
                                            Modifier.weight(1f),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            "  +" + (t.notes.size - 1),
                                            style = MaterialTheme.typography.labelMedium,
                                        )
                                    }
                                    HorizontalDivider()
                                    if (opened == t.id) Conversation(t)
                                }
                            }
                        }
                    if (
                        visual == feedLayout.count(n) - 1 &&
                            part.expanded?.full != true &&
                            !part.fullWidth &&
                            !f.incomplete &&
                            sections.isNotEmpty()
                    ) {
                        Btn(
                            if (sections.size in part.expanded?.gaps.orEmpty()) "Hide end of file"
                            else "↓ To end of file"
                        ) {
                            context(n, sections.size)
                        }
                    }
                }
            }
        }
    }
    symbol?.let { a ->
        val f = feed.parts[selectedFile].patch
        val l = feed.parsed(selectedFile).lines[selected!!.first]
        val point = review.pointAt(entry.repo, a, selected!!.second.first)
        val sha = point.sha
        val current =
            if (index != null && sha == index.sha && a.path == index.path) index
            else activeIndex(sha, a.path)
        SymbolSheet(
            point,
            a,
            current,
            onDismiss = { symbol = null },
            onSide =
                if (l.old != null && l.new != null) {
                    { left ->
                        symbol =
                            if (left) a.copy(left = true, path = f.old, number = l.old)
                            else a.copy(left = false, path = f.path, number = l.new)
                    }
                } else null,
            onComment = {
                symbol = null
                edit(a)
            },
        )
    }
}
