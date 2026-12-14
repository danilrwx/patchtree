package dev.inkpatch

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*

@Composable
internal fun Reader.Files() {
    val query = treeQuery
    if (reanchor) Text("Select a file and tap a line number")
    var filtering by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) { Field(query, "Path or code") { treeQuery = it } }
        Tool(if (filter == TreeFilter()) "Filter" else "Filter •") { filtering = true }
    }
    if (filtering) {
        val types =
            remember(review) { review.files.groupingBy { it.extension }.eachCount().toSortedMap() }
        AlertDialog(
            onDismissRequest = { filtering = false },
            title = { Text("Show in tree") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    @Composable
                    fun Option(label: String, checked: Boolean, toggle: (Boolean) -> Unit) {
                        Row(
                            Modifier.fillMaxWidth().clickable { toggle(!checked) },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(checked, toggle)
                            Text(label)
                        }
                    }
                    if (commit == null)
                        Option("Changed since viewed · ${changedPaths.size}", filter.changed) {
                            filter = filter.copy(changed = it)
                        }
                    Option("Viewed", filter.viewed) { filter = filter.copy(viewed = it) }
                    Option("Deleted", filter.deleted) { filter = filter.copy(deleted = it) }
                    HorizontalDivider()
                    for ((ext, count) in types) Option("$ext · $count", ext !in filter.hidden) {
                        filter =
                            filter.copy(
                                hidden = if (it) filter.hidden - ext else filter.hidden + ext
                            )
                    }
                }
            },
            confirmButton = { Btn("Done") { filtering = false } },
            dismissButton = { Btn("Reset") { filter = TreeFilter() } },
        )
    }
    var closed by remember(review) { mutableStateOf(emptySet<String>()) }
    val visible =
        remember(review, query, filter, seen, changedPaths) {
            review.fileTree(query, emptySet()) {
                (!filter.changed || commit != null || feed.parts[it].patch.path in changedPaths) &&
                    filter.matches(feed.parts[it], seen)
            }
        }
    val groups =
        remember(visible) {
            val map = mutableMapOf<String, MutableSet<Int>>()
            for (row in visible) {
                val n = row.file ?: continue
                if (feed.parts[n].patch.incomplete) continue
                for (i in row.path.indices) if (row.path[i] == '/')
                    map.getOrPut(row.path.take(i)) { mutableSetOf() }.add(n)
            }
            map
        }
    val rows =
        remember(visible, closed) {
            visible.filter { row -> closed.none { row.path.startsWith(it + "/") } }
        }
    if (rows.isEmpty()) Text("No matching files", Modifier.padding(12.dp))
    LazyColumn {
        items(rows, key = { it.file?.let { n -> "file-$n" } ?: "folder-" + it.path }) { row ->
            val i = row.file
            Column(Modifier.padding(start = (row.depth.coerceAtMost(5) * 8).dp)) {
                if (i == null) {
                    val folded = row.path in closed
                    val group = groups[row.path].orEmpty()
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            (if (folded) "▸ " else "▾ ") + row.path.substringAfterLast('/'),
                            Modifier.weight(1f)
                                .clickable {
                                    closed = if (folded) closed - row.path else closed + row.path
                                }
                                .padding(vertical = 12.dp),
                        )
                        if (commit == null && group.isNotEmpty()) {
                            val ids = group.map { feed.parts[it].fingerprint }.toSet()
                            val count = ids.count { it in seen }
                            val state =
                                when (count) {
                                    0 -> ToggleableState.Off
                                    ids.size -> ToggleableState.On
                                    else -> ToggleableState.Indeterminate
                                }
                            TriStateCheckbox(
                                state,
                                {
                                    val check = count != ids.size
                                    seen = if (check) seen + ids else seen - ids
                                    saveProgress(feed)
                                    if (foldViewed) {
                                        val next = feed.foldGroup(group, check)
                                        val first = scroll.firstVisibleItemIndex
                                        scroll =
                                            LazyListState(
                                                feed.remap(first, next),
                                                if (check && feed.fileAt(first) in group) 0
                                                else scroll.firstVisibleItemScrollOffset,
                                            )
                                        feed = next
                                    }
                                },
                                Modifier.semantics { contentDescription = "Viewed · " + row.path },
                            )
                        }
                    }
                    HorizontalDivider()
                } else
                    FileRow(i, false) {
                        val hit = if (query.isBlank()) null else feed.parsed(i).firstMatch(query)
                        jump(i, hit?.first ?: -1, hit?.second)
                    }
            }
        }
    }
}

@Composable
internal fun Reader.FileRow(i: Int, header: Boolean, click: () -> Unit) {
    val part = feed.parts[i]
    val f = part.patch
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    val name =
        if (f.old == f.path) (if (header) f.path else f.path.substringAfterLast('/'))
        else f.old + " → " + f.path
    val label =
        when {
            f.incomplete -> "Partial · "
            part.generated -> "Generated · "
            f.path in updated && f.path !in changedPaths -> "Updated · "
            else -> ""
        }
    Column(Modifier.background(MaterialTheme.colorScheme.surface)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.weight(1f)
                    .clickable(onClick = click)
                    .heightIn(min = 46.dp)
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (header)
                    Text(if (i in feed.closed) "▸  " else "▾  ", fontWeight = FontWeight.Bold)
                val style = LocalCode.current
                val pathChange =
                    remember(f.old, f.path, wordChanges) {
                        if (wordChanges && f.old != f.path && '\t' !in name) wordDiff(f.old, f.path)
                        else null
                    }
                Text(
                    buildAnnotatedString {
                        append(label)
                        if (commit == null && f.path in changedPaths) append("Changed · ")
                        append(name)
                        if (pathChange != null) {
                            markWords(
                                CodeLine(f.old, style.tabWidth),
                                pathChange,
                                false,
                                style,
                                mode,
                                label.length,
                            )
                            markWords(
                                CodeLine(f.path, style.tabWidth),
                                pathChange,
                                true,
                                style,
                                mode,
                                label.length + f.old.length + 3,
                            )
                        }
                    },
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyMedium,
                )
                val comments =
                    remember(review.threads, f) {
                        review.threads
                            .filter { it.anchor?.path == f.path || it.anchor?.path == f.old }
                            .sumOf { it.notes.size }
                    }
                if (comments > 0)
                    Text(" · $comments comments.", style = MaterialTheme.typography.labelSmall)
                part.stats?.let { StatsText(it, mode, Modifier.padding(start = 8.dp)) }
            }
            if (!header)
                Btn("Path") {
                    clipboard.setText(AnnotatedString(f.path))
                    message = "Path copied"
                }
            if (
                header &&
                    i !in feed.closed &&
                    !part.fullWidth &&
                    !f.incomplete &&
                    f.diff.startsWith("@@")
            ) {
                if (i in loadingContext) Text("Loading…")
                else Btn(if (part.expanded?.full == true) "Diff" else "Full file") { context(i) }
            }
            if (header && singleFile && feed.parts.size > 1) {
                IconButton(onClick = { jump(i - 1) }, enabled = i > 0) {
                    Text(
                        "‹",
                        fontSize = 24.sp,
                        modifier = Modifier.semantics { contentDescription = "Previous file" },
                    )
                }
                Btn("${i+1} / ${feed.parts.size}") { moveDiff(0) }
                IconButton(onClick = { jump(i + 1) }, enabled = i < feed.parts.lastIndex) {
                    Text(
                        "›",
                        fontSize = 24.sp,
                        modifier = Modifier.semantics { contentDescription = "Next file" },
                    )
                }
            }
            if (commit == null && !f.incomplete) {
                val checked = part.fingerprint in seen
                Checkbox(
                    checked,
                    { toggleViewed(i) },
                    Modifier.semantics { contentDescription = "Viewed · $name" },
                )
            }
        }
        HorizontalDivider()
    }
}

internal fun Reader.matches(f: Patch, l: Line, a: Anchor?) =
    a != null &&
        if (a.left) a.number == l.old && (a.path == f.old || a.path == f.path)
        else a.number == l.new && a.path == f.path
