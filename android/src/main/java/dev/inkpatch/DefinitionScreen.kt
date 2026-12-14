package dev.inkpatch

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

internal fun Review.patchFor(sha: String, path: String) =
    files.firstOrNull { (if (sha == base) it.old else it.path) == path }

internal fun Reader.contents(
    patch: Patch?,
    left: Boolean,
    adapter: Source,
    e: Entry,
    prefix: String,
    sha: String,
    path: String,
): String {
    db.external.file(path)?.let {
        return it
    }
    val k = prefix + hash((if (adapter is Demo) "demo3" else "") + sha + path)
    fun valid(raw: String) =
        adapter !is Api || patch == null || patch.matchesRevision(raw.lines(), left)
    val cached = db.cache.load(k) as? String
    if (cached != null && valid(cached)) return cached
    val fresh = adapter.file(e, sha, path)
    check(valid(fresh)) { "File does not match diff. Refresh the overview." }
    db.cache.save(k, fresh)
    return fresh
}

@Composable
internal fun Reader.activeIndex(sha: String, path: String): FileIndex {
    val prefix = key
    val adapter = source
    val e = entry
    val local = if (screen == "File" && pos.sha == sha && pos.path == path) full else null
    val index =
        remember(prefix, sha, path) {
            indexes.obtain(prefix, sha, path) {
                val patch = review.patchFor(sha, path)
                val left = sha == review.base
                val checker =
                    db.checker
                        .takeIf { it.canExecute() }
                        ?.let { file ->
                            { p: String, s: Map<String, String>, deps: Map<String, String> ->
                                checkGo(file, p, s, deps)
                            }
                        }
                FileIndex(
                    sha,
                    path,
                    db.indexes,
                    checker,
                    prefix,
                    adapter,
                    e,
                    db.external,
                    db.compiler,
                ) {
                    if (it == path && local != null) local.joinToString("\n")
                    else
                        contents(if (it == path) patch else null, left, adapter, e, prefix, sha, it)
                }
            }
        }
    val scrolling = if (screen == "Diff" && symbol == null) scroll else null
    LaunchedEffect(index, scrolling) {
        if (scrolling != null) {
            delay(180)
            snapshotFlow { scrolling.isScrollInProgress }.first { !it }
        }
        indexes.start(index)
    }
    return index
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun Reader.TagSheet(index: FileIndex) {
    val names = index.symbols?.names.orEmpty()
    CodeSheet(onDismiss = { showTags = false }) {
        BottomSheetDefaults.DragHandle(Modifier.align(Alignment.CenterHorizontally))
        var filter by remember { mutableStateOf("") }
        Text(
            if (index.path.startsWith("/@go/")) index.path.removePrefix("/@go/")
            else index.path + " · " + index.sha.take(10),
            Modifier.padding(12.dp),
        )
        if (index.restored) Text("Loaded from cache", Modifier.padding(horizontal = 12.dp))
        if (index.failure.isNotEmpty()) Text(index.failure, Modifier.padding(12.dp))
        if (names.size > 8) Field(filter, "Find symbol") { filter = it }
        if (names.isEmpty()) Text("No declarations in file", Modifier.padding(12.dp))
        if (!index.running) Btn("Rebuild index") { indexes.start(index, force = true) }
        else IndexProgress(index)
        LazyColumn(Modifier.heightIn(max = 420.dp)) {
            items(names.filter { it.name.contains(filter, true) }) { tag ->
                Cell(tag.name + "  ·  " + tag.line) {
                    showTags = false
                    if (screen == "File") {
                        fileQuery = null
                        fileWord = tag.name
                        target = tag.line - 1
                        destinationColumn = -1
                        revealFileTarget()
                    } else {
                        val e = entry
                        val adapter = source
                        val prefix = key
                        task({
                            contents(
                                    review.patchFor(index.sha, index.path),
                                    index.sha == review.base,
                                    adapter,
                                    e,
                                    prefix,
                                    index.sha,
                                    index.path,
                                )
                                .lines()
                        }) { lines ->
                            pos = Position(e.repo, index.sha, index.path, tag.line, 0)
                            fileWord = tag.name
                            fileQuery = null
                            full = lines
                            location = index.path + " · " + index.sha.take(10)
                            target = tag.line - 1
                            destinationColumn = -1
                            fileX = HorizontalPosition(reveal = true)
                            fileScroll = LazyListState(target)
                            go("File")
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun Reader.IndexProgress(index: FileIndex) {
    var visible by remember(index) { mutableStateOf(false) }
    LaunchedEffect(index) {
        delay(180)
        visible = true
    }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 36.dp).padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (visible) {
            Text(
                index.stage,
                Modifier.weight(1f),
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val progress = index.progress
            val bar = Modifier.width(80.dp).height(3.dp)
            val ink = LocalContentColor.current
            if (progress == null)
                LinearProgressIndicator(bar, color = ink, trackColor = ink.copy(alpha = .15f))
            else
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = bar,
                    color = ink,
                    trackColor = ink.copy(alpha = .15f),
                )
        }
    }
}

@Composable
internal fun Reader.DefinitionPanel(
    point: Position,
    a: Anchor,
    index: FileIndex,
    fromDiff: Boolean,
    search: () -> Unit,
    dismiss: () -> Unit,
) {
    val adapter = source
    val request = entry
    val prefix = key
    val name = word
    val snapshot = review
    fun load(path: String) =
        contents(
                snapshot.patchFor(point.sha, path),
                point.sha == snapshot.base,
                adapter,
                request,
                prefix,
                point.sha,
                path,
            )
            .lines()
    var chosen by remember(point) { mutableStateOf<GoImport?>(null) }
    LaunchedEffect(index, point, chosen) {
        indexes.start(index).join()
        if (adapter !is Demo) index.lookupLocal(point, a.quote, name)
        if (
            adapter !is Demo &&
                point.path.endsWith(".go") &&
                index.matches(point.line, a.quote) &&
                index.resolve(point, a.quote, name).isEmpty() &&
                index.symbols != null &&
                db.checker.canExecute()
        ) {
            val dep = chosen ?: index.imported(point, a.quote, name)
            if (dep != null) index.lookup(scope, dep)
            else if (index.symbols?.expanded == false) indexes.start(index, packageFiles = true)
        }
    }
    val matches = index.matches(point.line, a.quote)
    val exact = index.resolve(point, a.quote, name)
    val dep = chosen ?: index.imported(point, a.quote, name)
    val targets =
        symbolTargets(
            exact,
            if (dep == null && matches) index.symbols?.names.orEmpty() else emptyList(),
            point.path,
            name,
        )
    val status =
        when {
            exact.isNotEmpty() -> ""
            index.offer?.first == dep && dep != null -> ""
            dep != null && index.importError.isNotEmpty() -> index.importError
            dep != null ->
                "Definition in package " + dep.path.substringAfterLast('/') + " not found"
            index.failure.isNotEmpty() -> index.failure
            !matches -> "Source line changed. Position unavailable."
            targets.isEmpty() -> "No definition found in available files."
            else -> ""
        }
    fun open(dst: Destination) {
        symbol = null
        fileSymbol = null
        task({ load(dst.path) }) { lines ->
            if (dst.line !in 1..lines.size) {
                message = "Position outside file"
                return@task
            }
            if (screen == "File") {
                visits.add(
                    Reader.FileVisit(
                        pos,
                        full,
                        destinationColumn,
                        target,
                        fileScroll,
                        fileX,
                        fileQuery,
                        fileWord,
                    )
                )
            }
            fileWord = name
            fileQuery = null
            fileX = HorizontalPosition(reveal = true)
            fileScroll = LazyListState(dst.line - 1)
            pos = point.copy(path = dst.path, line = dst.line)
            full = lines
            location = dst.path + " · " + point.sha.take(10)
            target = dst.line - 1
            destinationColumn = dst.column
            if (screen != "File") go("File")
        }
    }
    SymbolChoices(
        point,
        index,
        status,
        targets,
        fromDiff,
        ::open,
        dep,
        if (matches && exact.isEmpty() && index.imported(point, a.quote, name) == null)
            index.unqualified(name)
        else emptyList(),
        { chosen = it },
    ) {
        if (fromDiff) search()
        else {
            dismiss()
            fileQuery = name
            fileWord = name
            target = point.line - 1
            revealFileTarget()
        }
    }
}
