package dev.inkpatch

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.layout.layout
import kotlinx.coroutines.*

internal fun Reader.context(file: Int, gap: Int? = null) {
    if (file in loadingContext) return
    val part = feed.parts[file]
    val patch = part.patch
    val current = part.expanded
    val snapshot = review
    val adapter = source
    val request = entry
    val prefix = key
    val job =
        scope.launch(start = CoroutineStart.LAZY) {
            try {
                val nextPart =
                    withContext(Dispatchers.IO) {
                        val gaps = current?.gaps.orEmpty()
                        val chosen =
                            when {
                                gap == null -> emptySet()
                                gap in gaps -> gaps - gap
                                else -> gaps + gap
                            }
                        val fullFile = gap == null && current?.full != true
                        if (!fullFile && chosen.isEmpty()) DiffPart(patch)
                        else {
                            val raw =
                                contents(
                                    patch,
                                    false,
                                    adapter,
                                    request,
                                    prefix,
                                    snapshot.head,
                                    patch.path,
                                )
                            DiffPart(patch, patch.expand(raw, chosen, fullFile))
                        }
                    }
                if (review !== snapshot || key != prefix || feed.parts[file] !== part) return@launch
                if (symbol != null) {
                    message = "Close the definition and try again"
                    return@launch
                }
                val next = feed.replaced(file, nextPart)
                val first = scroll.firstVisibleItemIndex
                val visible = feed.fileAt(first)
                val local = first - feed.starts[visible]
                val mapped =
                    if (visible != file || local <= 0) next.starts[visible] + local
                    else {
                        val line = feed.parsed(file).lines[feed.sourceAt(file, local - 1)]
                        val index =
                            next.parsed(file).lines.indexOfFirst {
                                if (line.new != null) it.new != null && it.new >= line.new
                                else if (line.old != null) it.old == line.old else it == line
                            }
                        if (index < 0) next.starts[file] else next.row(file, index)
                    }
                foldedSections.remove(file)
                if (selectedFile == file) selected = null
                scroll = LazyListState(mapped, scroll.firstVisibleItemScrollOffset)
                feed = next
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message = e.message ?: "Could not load file"
            } finally {
                if (loadingContext[file] === coroutineContext[Job]) loadingContext.remove(file)
            }
        }
    loadingContext[file] = job
    job.start()
}

internal fun Reader.closeFile(file: Int, close: Boolean) {
    val next = feed.setClosed(file, close)
    if (next === feed) return
    val first = scroll.firstVisibleItemIndex
    val mapped = feed.remap(first, next)
    if (mapped != first) {
        val offset = if (feed.fileAt(first) == file) 0 else scroll.firstVisibleItemScrollOffset
        scroll = LazyListState(mapped, offset)
    }
    feed = next
}

internal fun Reader.saveProgress(layout: DiffLayout) {
    val marked = layout.parts.filter { it.fingerprint in seen }.map { it.patch.path }.toSet()
    changedPaths = changedPaths - marked
    prefs
        .edit()
        .putStringSet(key, seen)
        .putStringSet(key + "markedPaths", marked + changedPaths)
        .apply()
}

internal fun Reader.nextUnseen(from: Int) {
    val files = review.files
    (1..files.size)
        .asSequence()
        .map { (from + it) % files.size }
        .firstOrNull {
            files[it].fingerprint !in seen && (!filter.changed || files[it].path in changedPaths)
        }
        ?.let { jump(it) } ?: run { message = "No unviewed files left" }
}

internal fun Reader.toggleViewed(file: Int) {
    if (commit != null) return
    val fingerprint = feed.parts[file].fingerprint
    val checked = fingerprint !in seen
    seen = if (checked) seen + fingerprint else seen - fingerprint
    saveProgress(feed)
    if (foldViewed) closeFile(file, checked)
    if (checked && autoAdvance && screen == "Diff") nextUnseen(file)
}

internal fun Reader.moveDiff(dir: Int) {
    if (dir == 0) {
        if (stack.lastOrNull() == "Files") back() else go("Files")
    } else {
        val pos =
            feed.sourceAt(fileIndex, scroll.firstVisibleItemIndex - feed.starts[fileIndex] - 1)
        val next =
            feed
                .parsed(fileIndex)
                .sections
                .filter { (it - pos) * dir > 0 }
                .minByOrNull { kotlin.math.abs(it - pos) }
        if (next != null && fileIndex !in feed.closed)
            scope.launch { scroll.scrollToItem(feed.row(fileIndex, next)) }
        else if (fileIndex + dir in review.files.indices) jump(fileIndex + dir)
        else message = if (dir > 0) "End of diff" else "Start of diff"
    }
}
