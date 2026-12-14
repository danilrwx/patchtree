package dev.inkpatch

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.*
import androidx.compose.ui.text.input.*

internal fun Reader.read(e: Entry, refresh: Boolean = false, offline: Boolean = false) {
    val k = account + hash(e.repo) + "-${e.number}-"
    task({
        val snapshot = db.cache.reviewSnapshot(k, offline, refresh) { source.read(e) }
        val parts = snapshot.first.files.map(::DiffPart)
        val layout = DiffLayout(parts, emptySet(), split = split)
        val stats =
            if (snapshot.first.partial || parts.any { it.stats == null }) null
            else LineStats(parts.sumOf { it.stats!!.added }, parts.sumOf { it.stats!!.removed })
        val previousPaths =
            prefs.getStringSet(k + "markedPaths", null)
                ?: run {
                    val marks = prefs.getStringSet(k, null).orEmpty()
                    if (marks.isEmpty()) emptySet()
                    else
                        snapshot.second
                            ?.files
                            .orEmpty()
                            .filter { it.fingerprint in marks }
                            .map { it.path }
                            .toSet()
                }
        Triple(snapshot, layout, stats to previousPaths)
    }) { (snapshot, layout, progress) ->
        val (stats, previously) = progress
        val (r, old, local) = snapshot
        reviewGeneration++
        offlineReview = local
        if (!refresh) {
            filter = TreeFilter()
            treeQuery = ""
        }
        if (!refresh || review.head != r.head) reviewSummary = ""
        entry =
            e.copy(
                title = r.title,
                author = r.author ?: e.author,
                stats = stats ?: e.stats,
                meta = r.meta ?: e.meta,
            )
        db.work.save(
            account + "recent",
            ArrayList((listOf(entry) + recent()).distinctBy { it.key }.take(100)),
        )
        updated =
            r.files
                .filter { f -> old != null && old.files.none { it == f } }
                .map { it.path }
                .toSet()
        review =
            if (source is Demo) r
            else if (prefs.getBoolean("write:" + account, false)) {
                // Older GitLab snapshots tied resolution to merge permissions.
                if (
                    (source as? Api)?.gh == false &&
                        r.threads.any { it.resolvable == true && !it.resolve }
                )
                    r.copy(
                        threads =
                            r.threads.map {
                                if (it.resolvable == true) it.copy(resolve = true) else it
                            }
                    )
                else r
            } else
                r.copy(actions = emptyList(), threads = r.threads.map { it.copy(resolve = false) })
        seen =
            prefs
                .getStringSet(key, null)
                .orEmpty()
                .intersect(
                    layout.parts.filterNot { it.patch.incomplete }.map { it.fingerprint }.toSet()
                )
        changedPaths =
            layout.parts
                .filter { it.patch.path in previously && it.fingerprint !in seen }
                .map { it.patch.path }
                .toSet()
        saveProgress(layout)
        drafts =
            when (val value = db.work.load(key + "draft")) {
                is Draft -> listOf(value)
                is List<*> -> value.filterIsInstance<Draft>()
                else -> emptyList()
            }
        remoteDrafts = emptyList()
        draft = null
        draftIndex = -1
        opened = ""
        feed =
            layout
                .withViewed(seen, foldViewed)
                .showing(if (singleFile && layout.parts.isNotEmpty()) 0 else null)
        loadingContext.values.toList().forEach { it.cancel() }
        loadingContext.clear()
        foldedSections.clear()
        selectedFile = -1
        fileIndex = 0
        diffX = HorizontalPosition()
        scroll = LazyListState()
        selected = null
        reanchor = false
        revisions = null
        if (!refresh) {
            overviewPosition = ScrollState(0)
            commitPosition = LazyListState()
            showAllThreads = false
            threadLimit = 10
            go("Overview")
        }
        if (local) message = "Local copy"
    }
}

internal fun Reader.save() {
    draft = draft?.copy(body = editing.text, cursor = editing.selection.end)
    draft?.let { d ->
        if (draftIndex == -1) {
            draftIndex = drafts.size
            drafts = drafts + d
        } else drafts = drafts.toMutableList().apply { set(draftIndex, d) }
        persistDrafts()
    }
}

internal fun Reader.edit(
    a: Anchor? = null,
    reply: String = "",
    existing: Boolean = false,
    action: String = "Comment",
) {
    if (commit != null) {
        message = "Comments are available in the full diff"
        return
    }
    reviewAction = action
    if (reanchor && reply.isNotEmpty()) {
        message = "Select a line number"
        return
    }
    if (!existing && !reanchor) {
        draftIndex =
            drafts.indexOfFirst { it.sha == review.head && it.anchor == a && it.reply == reply }
        draft = drafts.getOrNull(draftIndex)
    }
    val d =
        if (reanchor) draft!!.copy(sha = review.head, anchor = a, reply = "")
        else draft ?: Draft(review.head, a, reply)
    reanchor = false
    draft = d
    editing = TextFieldValue(d.body, TextRange(d.cursor))
    save()
    go("Editor")
}

internal fun Reader.switchColumns(enabled: Boolean) {
    if (enabled == split) return
    split = enabled
    prefs.edit().putBoolean("splitDiff", enabled).apply()
    if (feed.parts.isEmpty()) return
    val next = feed.columns(enabled)
    scroll =
        LazyListState(
            feed.remap(scroll.firstVisibleItemIndex, next),
            scroll.firstVisibleItemScrollOffset,
        )
    diffX = HorizontalPosition()
    feed = next
}

internal fun Reader.switchFileMode(enabled: Boolean) {
    singleFile = enabled
    prefs.edit().putBoolean("singleFile", enabled).apply()
    if (feed.parts.isEmpty()) return
    val first = scroll.firstVisibleItemIndex
    fileIndex = feed.fileAt(first)
    val next = feed.showing(if (enabled) fileIndex else null)
    scroll = LazyListState(feed.remap(first, next), scroll.firstVisibleItemScrollOffset)
    feed = next
}

internal fun Reader.jump(i: Int, line: Int = -1, match: IntRange? = null) {
    if (singleFile) feed = feed.showing(i)
    if (i in feed.closed) feed = feed.toggle(i)
    foldedSections.remove(i)
    fileIndex = i
    selectedFile = i
    selected = match?.let { line to it }
    diffX = HorizontalPosition(reveal = line >= 0)
    scroll = LazyListState(if (line < 0) feed.starts[i] else feed.row(i, line))
    if (screen == "Files" && stack.lastOrNull() == "Diff") {
        stack.removeAt(stack.lastIndex)
        screen = "Diff"
    } else if (screen != "Diff") go("Diff")
}

internal fun Reader.send() {
    val (d, action) = pending!!
    pending = null
    val lock = key + "pending"
    prefs.edit().putBoolean(lock, true).commit()
    val api = source as? Api
    val request = entry
    task({
        source.send(request, review, d, action)
        if (action in listOf("Approve", "Comment", "Request changes")) api?.joinReview(request)
        else null
    }) { assignment ->
        prefs.edit().remove(lock).apply()
        if (screen == "Overview" && action in listOf("Comment", "Add to review") && d in drafts) {
            drafts = drafts - d
            persistDrafts()
        }
        if (screen == "Editor") {
            dropDraft()
            screen = stack.removeAt(stack.lastIndex)
        }
        while (screen != "Overview" && stack.isNotEmpty()) screen = stack.removeAt(stack.lastIndex)
        busy = false
        read(entry, true)
        if (assignment?.isFailure == true) message = reviewerWarning
    }
}

internal fun Reader.confirm(d: Draft, action: String) {
    if (prefs.getBoolean(key + "pending", false)) message = "Check the previous submission first"
    else pending = d to action
}
