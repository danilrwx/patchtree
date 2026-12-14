package dev.inkpatch

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import kotlinx.coroutines.*

@Composable
internal fun Reader.readingOptions(menu: MenuItems) =
    with(menu) {
        val config = LocalConfiguration.current
        HorizontalDivider()
        item(if (paged) "Continuous scrolling" else "Read by page") { setPaging(!paged) }
        if (config.screenWidthDp > config.screenHeightDp) {
            val compact = landscapeMode.compact(config.screenWidthDp, config.screenHeightDp, onyx)
            item(if (compact) "Standard layout" else "Compact layout") {
                setLandscape(if (compact) LandscapeMode.NORMAL else LandscapeMode.COMPACT)
            }
        }
    }

@Composable
internal fun Reader.ReaderMenu() {
    if (screen == "File")
        Options {
            iconItem(Shortcut.Tags, "File symbols") { showTags = true }
            iconItem(Shortcut.Search, "Find in file") { fileQuery = fileWord }
            iconItem(Shortcut.Wrap, if (wrap) "Horizontal scrolling" else "Wrap lines") {
                toggleWrap()
            }
            readingOptions(this)
        }
    if (screen == "Diff")
        Options {
            if (commit == null && review.threads.any { it.unresolved })
                iconItem(Shortcut.Threads, "Unresolved discussions") {
                    thread = ordered().first { it.unresolved }
                    go("Thread")
                }
            if (source is Api)
                iconItem(Shortcut.Commits, if (commit == null) "Commits" else "All commits") {
                    chooseRevision()
                }
            if (commit == null && source is Api)
                iconItem(Shortcut.Pipeline, "CI · " + review.ci) { go("CI") }
            HorizontalDivider()
            iconItem(
                if (split) Shortcut.Unified else Shortcut.Split,
                if (split) "Unified diff" else "Compare side by side",
            ) {
                switchColumns(!split)
            }
            iconItem(Shortcut.Tags, "File symbols") { showTags = true }
            iconItem(Shortcut.Single, if (singleFile) "Show all files" else "One file at a time") {
                switchFileMode(!singleFile)
            }
            iconItem(Shortcut.Wrap, if (wrap) "Horizontal scrolling" else "Wrap lines") {
                toggleWrap()
            }
            if (!singleFile) {
                val collapse = feed.closed.size < feed.parts.size
                iconItem(
                    if (collapse) Shortcut.Fold else Shortcut.Expand,
                    if (collapse) "Collapse all files" else "Expand all files",
                ) {
                    foldFiles(collapse)
                }
            }
            readingOptions(this)
            item("Previous hunk") { moveDiff(-1) }
            item("Next hunk") { moveDiff(1) }
            item(if (ignoreSpacing) "Show whitespace changes" else "Hide whitespace changes") {
                ignoreSpacing = !ignoreSpacing
            }
            val folded = foldedSections[fileIndex].orEmpty()
            item(if (folded.isEmpty()) "Collapse all hunks" else "Expand all hunks") {
                foldedSections[fileIndex] =
                    if (folded.isEmpty()) feed.parsed(fileIndex).sections.toSet() else emptySet()
            }
            item(if (resolved) "Hide resolved" else "Show resolved") {
                resolved = !resolved
                prefs.edit().putBoolean("resolved", resolved).apply()
            }
            item("Next unviewed") { nextUnseen(fileIndex) }
        }
}

@Composable
internal fun Reader.Tool(label: String, action: () -> Unit) {
    val ink = LocalContentColor.current
    Box(
        Modifier.clickable(onClick = action).heightIn(min = 44.dp).padding(horizontal = 3.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            Modifier.border(
                    1.dp,
                    ink.copy(alpha = if (mode == 0) 1f else .45f),
                    androidx.compose.foundation.shape.RoundedCornerShape(6.dp),
                )
                .padding(horizontal = 9.dp, vertical = 5.dp),
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
        )
    }
}

@Composable
internal fun Reader.ReviewShortcuts(row: RowScope, cameraGap: Boolean = false) =
    with(row) {
        if (screen == "File") HeaderButton(Shortcut.Search, "Find in file") { fileQuery = fileWord }
        if (cameraGap) Spacer(Modifier.weight(1f))
        if (review.files.isNotEmpty()) HeaderButton(Shortcut.Files, "File tree") { moveDiff(0) }
    }

@Composable
internal fun Reader.AppearanceButton() {
    IconButton(
        onClick = { go("Aa") },
        modifier = Modifier.semantics { contentDescription = "Size and appearance" },
    ) {
        Text("Aa", fontSize = 18.sp)
    }
}

internal data class CameraSpace(val start: Dp, val height: Dp)

@Composable
internal fun Reader.cameraSpace(): CameraSpace? {
    val density = LocalDensity.current
    val insets = WindowInsets.displayCutout
    val top = insets.getTop(density)
    if (
        top == 0 ||
            insets.getLeft(density, androidx.compose.ui.unit.LayoutDirection.Ltr) > 0 ||
            insets.getRight(density, androidx.compose.ui.unit.LayoutDirection.Ltr) > 0
    )
        return null
    val view = androidx.compose.ui.platform.LocalView.current
    val bounds =
        androidx.core.view.ViewCompat.getRootWindowInsets(view)
            ?.displayCutout
            ?.boundingRects
            ?.filter { it.top == 0 && it.bottom > 0 }
            .orEmpty()
    if (bounds.isEmpty()) return null
    val rtl =
        androidx.compose.ui.platform.LocalLayoutDirection.current ==
            androidx.compose.ui.unit.LayoutDirection.Rtl
    return with(density) {
        // Account for the outer margin, a gap at the cutout and three buttons per side.
        val left = bounds.minOf { it.left }.toDp() - 16.dp
        val right = (view.width - bounds.maxOf { it.right }).toDp() - 16.dp
        if (minOf(left, right) < 144.dp) return null
        CameraSpace(if (rtl) right else left, maxOf(48.dp, top.toDp()))
    }
}

@Composable
internal fun Reader.DiffTools(camera: CameraSpace?) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val slots = (maxWidth / 48.dp).toInt()
        val collapse = feed.closed.size < feed.parts.size
        Row(
            Modifier.fillMaxWidth().heightIn(min = camera?.height ?: 48.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = { back() }) {
                Text("←", Modifier.semantics { contentDescription = "Back" }, fontSize = 22.sp)
            }
            if (camera != null) {
                if (!singleFile) FoldButton(collapse)
                SplitButton()
                Spacer(Modifier.weight(1f))
            } else {
                if (slots >= 10) {
                    Column(Modifier.weight(1f).padding(start = 4.dp)) {
                        Text(
                            entry.key,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.labelMedium,
                        )
                        if (commit == null)
                            Text(
                                (if (review.conflicts) "⚠ " else "") +
                                    seen.size +
                                    "/" +
                                    review.files.size +
                                    " · " +
                                    review.ci,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.labelSmall,
                            )
                    }
                } else Spacer(Modifier.weight(1f))
                if (slots >= 12 && source is Api && commit == null)
                    HeaderButton(Shortcut.Pipeline, "CI · " + review.ci) { go("CI") }
                if (slots >= 9 && commit == null && review.threads.any { it.unresolved })
                    HeaderButton(Shortcut.Threads, "Unresolved discussions") {
                        thread = ordered().first { it.unresolved }
                        go("Thread")
                    }
                if (slots >= 8 && !singleFile) FoldButton(collapse)
                if (slots >= 5) SplitButton()
            }
            HeaderButton(Shortcut.Files, "File tree") { moveDiff(0) }
            AppearanceButton()
            ReaderMenu()
        }
    }
}

@Composable
private fun Reader.FoldButton(collapse: Boolean) {
    HeaderButton(
        if (collapse) Shortcut.Fold else Shortcut.Expand,
        if (collapse) "Collapse all files" else "Expand all files",
    ) {
        foldFiles(collapse)
    }
}

@Composable
private fun Reader.SplitButton() {
    HeaderButton(
        if (split) Shortcut.Unified else Shortcut.Split,
        if (split) "Unified" else "Compare side by side",
    ) {
        switchColumns(!split)
    }
}

internal fun Reader.foldFiles(collapse: Boolean) {
    val next = feed.allClosed(collapse)
    scroll = LazyListState(next.starts[fileIndex])
    feed = next
}

@Composable
internal fun Reader.ReadingIndex(index: FileIndex?) {
    if (index == null) {
        if (showTags)
            LaunchedEffect(Unit) {
                showTags = false
                message = "Expand the file to see symbols"
            }
        return
    }
    if (showTags) TagSheet(index)
    if (index.running) {
        val progress = index.progress
        val modifier =
            Modifier.fillMaxWidth().height(2.dp).semantics { contentDescription = index.stage }
        if (progress == null) LinearProgressIndicator(modifier = modifier)
        else LinearProgressIndicator(progress = { progress }, modifier = modifier)
    }
}

@Composable
internal fun Reader.MinimalHeader(camera: CameraSpace?) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = camera?.height ?: 48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = { back() }) {
            Text("←", Modifier.semantics { contentDescription = "Back" }, fontSize = 22.sp)
        }
        Text(
            pos.path.substringAfterLast('/') + " · " + pos.sha.take(8),
            if (camera != null) Modifier.width(camera.start - 96.dp) else Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        ReviewShortcuts(this, camera != null)
        AppearanceButton()
        ReaderMenu()
    }
}
