package dev.inkpatch

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private enum class SymbolIcon {
    Definition,
    File,
    Find,
    Close,
    Arrow,
    Back,
}

@Composable
private fun Mark(kind: SymbolIcon) {
    val ink = LocalContentColor.current
    Canvas(Modifier.size(22.dp)) {
        val unit = size.width / 24
        val stroke = Stroke(width = 1.7f * unit, cap = StrokeCap.Round, join = StrokeJoin.Round)
        fun path(vararg coords: Int) {
            val p = Path()
            p.moveTo(coords[0] * unit, coords[1] * unit)
            for (i in 2 until coords.size step 2) p.lineTo(coords[i] * unit, coords[i + 1] * unit)
            drawPath(p, ink, style = stroke)
        }
        when (kind) {
            SymbolIcon.Definition -> {
                path(7, 6, 2, 12, 7, 18)
                path(17, 6, 22, 12, 17, 18)
                path(14, 3, 10, 21)
            }
            SymbolIcon.File -> {
                path(5, 2, 14, 2, 19, 7, 19, 22, 5, 22, 5, 2)
                path(14, 2, 14, 7, 19, 7)
                path(9, 12, 15, 12)
                path(9, 16, 14, 16)
            }
            SymbolIcon.Find -> {
                drawCircle(ink, 7 * unit, Offset(10 * unit, 10 * unit), style = stroke)
                path(15, 15, 21, 21)
            }
            SymbolIcon.Close -> {
                path(6, 6, 18, 18)
                path(18, 6, 6, 18)
            }
            SymbolIcon.Arrow -> path(9, 6, 15, 12, 9, 18)
            SymbolIcon.Back -> path(15, 6, 9, 12, 15, 18)
        }
    }
}

@Composable
private fun SymbolRow(
    icon: SymbolIcon,
    title: String,
    detail: String = "",
    snippet: String = "",
    onClick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth()
            .clickable(onClick = onClick)
            .heightIn(min = 56.dp)
            .padding(horizontal = 18.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Mark(icon)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                title,
                fontWeight = FontWeight.SemiBold,
                style = MaterialTheme.typography.bodyLarge,
            )
            if (snippet.isNotBlank())
                Text(
                    CodeLine(snippet.trim(), LocalCode.current.tabWidth).text,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 14.sp,
                    lineHeight = 19.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            if (detail.isNotEmpty())
                Text(
                    detail,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
        }
        Mark(SymbolIcon.Arrow)
    }
    HorizontalDivider(Modifier.padding(start = 54.dp, end = 18.dp))
}

internal data class NameHit(
    val file: Int,
    val row: Int,
    val range: IntRange,
    val location: String,
    val text: String,
)

internal fun findName(files: List<Patch>, name: String): List<NameHit> = buildList {
    if (name.isBlank()) return@buildList
    val token = Regex("(?<![\\p{L}\\p{N}_])" + Regex.escape(name) + "(?![\\p{L}\\p{N}_])")
    files.forEachIndexed { f, patch ->
        if (!patch.diff.contains(name)) return@forEachIndexed
        patch.lines().forEachIndexed line@{ i, line ->
            val n = line.new ?: line.old ?: return@line
            val match = token.find(line.text) ?: return@line
            val side = if (line.new == null) "base" else "head"
            val path = if (line.new == null) patch.old else patch.path
            add(NameHit(f, i, match.range, "$path:$n  ·  $side", line.text))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun Reader.CodeSheet(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val ink = mode != 2 || android.os.Build.MANUFACTURER.equals("ONYX", true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        sheetMaxWidth = if (ink) Dp.Unspecified else BottomSheetDefaults.SheetMaxWidth,
        scrimColor = if (ink) Color.Transparent else BottomSheetDefaults.ScrimColor,
        shape = if (ink) RectangleShape else RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp),
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        dragHandle = null,
    ) {
        OverlayBars()
        if (ink) HorizontalDivider(color = MaterialTheme.colorScheme.onSurface)
        content()
    }
}

@Composable
internal fun Reader.SymbolSheet(
    point: Position,
    anchor: Anchor,
    index: FileIndex,
    onDismiss: () -> Unit,
    onSide: ((Boolean) -> Unit)? = null,
    onComment: (() -> Unit)? = null,
) {
    var searching by remember(point) { mutableStateOf(false) }
    val name = word
    val fromDiff = onComment != null
    CodeSheet(onDismiss) {
        Column(
            Modifier.fillMaxWidth()
                .heightIn(
                    max =
                        (LocalConfiguration.current.screenHeightDp * 0.74f /
                                LocalInterfaceScale.current)
                            .dp
                )
        ) {
            Box(
                Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 4.dp),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier.width(36.dp)
                        .height(4.dp)
                        .background(
                            LocalContentColor.current.copy(alpha = .45f),
                            RoundedCornerShape(2.dp),
                        )
                )
            }
            Row(
                Modifier.fillMaxWidth().padding(start = 18.dp, end = 6.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (!searching && source is Api && point.repo == entry.repo) {
                    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
                    Btn("Ссылка") {
                        val base = id.split(" ")[1] + "/" + entry.repo
                        val path = point.path.split('/').joinToString("/") { enc(it) }
                        val link =
                            base +
                                (if ((source as Api).gh) "/blob/" else "/-/blob/") +
                                point.sha +
                                "/" +
                                path +
                                "#L" +
                                point.line
                        clipboard.setText(androidx.compose.ui.text.AnnotatedString(link))
                        onDismiss()
                        message = "Ссылка на строку скопирована"
                    }
                }
                if (searching)
                    IconButton(
                        onClick = { searching = false },
                        modifier = Modifier.semantics { contentDescription = "Назад" },
                    ) {
                        Mark(SymbolIcon.Back)
                    }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        name,
                        fontSize = 23.sp,
                        lineHeight = 28.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        if (searching) "Совпадения в диффе"
                        else
                            (if (anchor.left) "BASE" else "HEAD") +
                                "  ·  " +
                                point.path.substringAfterLast('/') +
                                ":" +
                                point.line +
                                "  ·  " +
                                point.sha.take(8),
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.semantics { contentDescription = "Закрыть" },
                ) {
                    Mark(SymbolIcon.Close)
                }
            }
            if (!searching && onSide != null) {
                Tabs(listOf("До изменения", "После изменения"), if (anchor.left) 0 else 1) {
                    onSide(it == 0)
                }
            }
            HorizontalDivider(color = LocalContentColor.current)
            if (searching) {
                val files = review.files
                val hits by
                    produceState<List<NameHit>?>(null, name, files) {
                        value = withContext(Dispatchers.Default) { findName(files, name) }
                    }
                val results = hits
                when {
                    results == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                    results.isEmpty() ->
                        Text("В загруженном диффе совпадений нет", Modifier.padding(18.dp))
                    else ->
                        LazyColumn(Modifier.heightIn(max = 420.dp)) {
                            results
                                .groupBy { it.location.substringBeforeLast(':') }
                                .forEach { (path, group) ->
                                    item {
                                        Text(
                                            path,
                                            Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                                            fontWeight = FontWeight.Bold,
                                            style = MaterialTheme.typography.labelLarge,
                                        )
                                    }
                                    items(group) { hit ->
                                        Row(
                                            Modifier.fillMaxWidth()
                                                .clickable {
                                                    onDismiss()
                                                    jump(hit.file, hit.row, hit.range)
                                                }
                                                .heightIn(min = 50.dp)
                                                .padding(horizontal = 16.dp, vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            val label = hit.location.substringAfterLast(':')
                                            Text(
                                                label.substringBefore(" ") +
                                                    if (label.endsWith("base")) " −" else "",
                                                Modifier.width(50.dp),
                                                style = MaterialTheme.typography.labelMedium,
                                            )
                                            val start =
                                                maxOf(
                                                    hit.text
                                                        .indexOfFirst { !it.isWhitespace() }
                                                        .coerceAtLeast(0),
                                                    hit.range.first - 12,
                                                )
                                            val line =
                                                CodeLine(hit.text, LocalCode.current.tabWidth)
                                            val snippet = buildAnnotatedString {
                                                if (start > 0 && hit.text.take(start).isNotBlank())
                                                    append("…")
                                                val offset = length - line.display(start)
                                                append(line.text.substring(line.display(start)))
                                                addStyle(
                                                    SpanStyle(fontWeight = FontWeight.Bold),
                                                    offset + line.display(hit.range.first),
                                                    offset + line.display(hit.range.last + 1),
                                                )
                                            }
                                            Text(
                                                snippet,
                                                Modifier.weight(1f),
                                                fontFamily = FontFamily.Monospace,
                                                fontSize = 13.sp,
                                                lineHeight = 18.sp,
                                                maxLines = 3,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                                    }
                                }
                        }
                }
            } else {
                Box(Modifier.weight(1f, fill = false)) {
                    key(point) {
                        DefinitionPanel(
                            point,
                            anchor,
                            index,
                            fromDiff,
                            { searching = true },
                            onDismiss,
                        )
                    }
                }
            }
            if (!searching && onComment != null) {
                ActionButton(
                    if (reanchor) "Привязать к строке ${point.line}"
                    else "Комментировать строку ${point.line}",
                    Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp),
                    click = onComment,
                )
            } else Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
internal fun Reader.SymbolChoices(
    point: Position,
    index: FileIndex,
    status: String,
    targets: List<Destination>,
    fromDiff: Boolean,
    open: (Destination) -> Unit,
    dep: GoImport?,
    packages: List<GoImport>,
    choosePackage: (GoImport) -> Unit,
    search: () -> Unit,
) {
    val here = Destination(point.path, point.line, -1, false)
    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 380.dp)) {
        if (index.running) item { IndexProgress(index) }
        else if (status.isNotBlank())
            item {
                Text(
                    status,
                    Modifier.padding(horizontal = 18.dp, vertical = 12.dp),
                    style = MaterialTheme.typography.bodyMedium,
                )
                HorizontalDivider()
            }
        val offer = index.offer
        if (!index.running && dep != null && offer?.first == dep && targets.isEmpty())
            item {
                SymbolRow(
                    SymbolIcon.Definition,
                    "Загрузить с proxy.golang.org",
                    offer.second.root,
                ) {
                    index.lookup(scope, dep, offer.second)
                }
            }
        if (!index.running)
            items(packages.filter { it != dep }) { pkg ->
                SymbolRow(SymbolIcon.Find, "Искать в пакете", pkg.path) { choosePackage(pkg) }
            }
        items(targets) { dst ->
            val snippet = if (dst.path == point.path) index.sourceLine(dst.line) else ""
            val same = dst.path == point.path && dst.line == point.line
            SymbolRow(
                SymbolIcon.Definition,
                when {
                    !dst.exact -> "Кандидат по имени"
                    same -> "Объявление на этой строке"
                    else -> "Перейти к определению"
                },
                "${dst.path.removePrefix("/@go/")}:${dst.line}",
                snippet,
            ) {
                open(dst)
            }
        }
        if (fromDiff && targets.none { it.exact && it.path == point.path && it.line == point.line })
            item {
                SymbolRow(SymbolIcon.File, "Открыть файл", "${point.path}:${point.line}") {
                    open(here)
                }
            }
        item {
            SymbolRow(
                SymbolIcon.Find,
                if (fromDiff) "Найти в диффе" else "Найти в файле",
                onClick = search,
            )
        }
    }
}

// Keep the reader's original scroll state untouched while the sheet covers the lower rows.
@Composable
internal fun previewScroll(original: LazyListState, row: Int?): LazyListState =
    remember(original, row) {
        val view = original.layoutInfo
        val item = view.visibleItemsInfo.firstOrNull { it.index == row }
        if (item == null || item.offset < view.viewportSize.height / 5) original
        else LazyListState(item.index, -view.viewportSize.height / 10)
    }

@Composable
internal fun previewSpace(preview: LazyListState, original: LazyListState) =
    PaddingValues(
        bottom =
            if (preview === original) 0.dp
            else (LocalConfiguration.current.screenHeightDp / LocalInterfaceScale.current).dp
    )

internal fun symbolTargets(
    exact: List<Destination>,
    tags: List<Tag>,
    path: String,
    name: String,
): List<Destination> =
    exact.ifEmpty {
        tags.filter { it.name == name }.map { Destination(path, it.line, -1, false) }.distinct()
    }
