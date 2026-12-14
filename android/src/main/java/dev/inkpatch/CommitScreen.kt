package dev.inkpatch

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import kotlinx.coroutines.*

internal fun Reader.chooseCommit(rev: Revision) {
    val api = source as Api
    val e = entry
    task({
        val files = api.commitFiles(e, rev)
        check(files.isNotEmpty()) { "No changes in this commit" }
        files to files.map { DiffPart(it) }
    }) { (files, parts) ->
        val oldReview = review
        val oldFeed = feed
        val oldScroll = scroll
        val oldIndex = fileIndex
        val oldX = diffX
        fun reset() {
            loadingContext.values.toList().forEach { it.cancel() }
            loadingContext.clear()
            selected = null
            selectedFile = -1
            foldedSections.clear()
        }
        restoreDiff = {
            reset()
            review = oldReview
            fileIndex = oldIndex
            val next = oldFeed.columns(split).showing(if (singleFile) oldIndex else null)
            feed = next
            scroll =
                LazyListState(
                    oldFeed.remap(oldScroll.firstVisibleItemIndex, next),
                    oldScroll.firstVisibleItemScrollOffset,
                )
            diffX = oldX
            commit = null
            restoreDiff = null
        }
        reset()
        screen = "Diff"
        commit = rev
        review =
            review.copy(
                head = rev.sha,
                base = rev.parent,
                files = files,
                threads = emptyList(),
                actions = emptyList(),
            )
        feed =
            DiffLayout(parts, emptySet(), split = split)
                .withViewed(emptySet())
                .showing(if (singleFile) 0 else null)
        fileIndex = 0
        scroll = LazyListState()
        diffX = HorizontalPosition()
    }
}

internal fun Reader.chooseRevision() {
    if (commit != null) {
        restoreDiff?.invoke()
        return
    }
    switchReviewTab("Commits")
}

@Composable
internal fun Reader.Commits() {
    val api = source as? Api
    var retry by remember { mutableIntStateOf(0) }
    var failed by remember { mutableStateOf(false) }
    val e = entry
    LaunchedEffect(key, review.head, retry) {
        if (api == null || revisions != null) return@LaunchedEffect
        failed = false
        try {
            revisions = withContext(Dispatchers.IO) { api.revisions(e) }
        } catch (ex: CancellationException) {
            throw ex
        } catch (_: Exception) {
            failed = true
        }
    }
    val rows = revisions
    when {
        api == null -> Text("Commits available on GitLab and GitHub", Modifier.padding(12.dp))
        failed -> Cell("Could not load commits · Retry") { retry++ }
        rows == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
        rows.isEmpty() -> Text("No commits", Modifier.padding(12.dp))
        else ->
            LazyColumn(state = commitPosition) {
                items(rows, key = { it.sha }) { rev ->
                    Column(
                        Modifier.fillMaxWidth()
                            .clickable(enabled = !busy) { chooseCommit(rev) }
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(rev.title, fontWeight = FontWeight.Bold)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                listOf(rev.author, requestAge(rev.date))
                                    .filter { it.isNotBlank() }
                                    .joinToString(" · "),
                                Modifier.weight(1f),
                                style = MaterialTheme.typography.labelMedium,
                            )
                            Text(
                                rev.sha.take(8),
                                fontFamily = FontFamily.Monospace,
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                    }
                    HorizontalDivider()
                }
            }
    }
}
