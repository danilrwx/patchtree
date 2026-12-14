package dev.inkpatch

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import kotlinx.coroutines.*

internal fun Reader.switchReviewTab(destination: String) {
    if (screen == destination || busy) return
    if (destination == "Diff" && review.files.isEmpty()) {
        message = "Diff unavailable"
        return
    }
    val overview = stack.lastIndexOf("Overview")
    if (overview >= 0) stack.subList(overview, stack.size).clear()
    screen = "Overview"
    if (destination != "Overview") go(destination)
}

@Composable
internal fun Reader.ReviewTabs(mobileTabs: ReviewTabScroll?) {
    val ink = LocalContentColor.current
    val active = if (mode == 2) LocalCode.current.palette.accent else ink
    BoxWithConstraints(Modifier.fillMaxWidth().collapsingTabs(mobileTabs)) {
        val icons = maxWidth >= 370.dp
        val compact = maxWidth < 345.dp
        Row(Modifier.fillMaxWidth().selectableGroup()) {
            @Composable
            fun RowScope.reviewTab(page: String, label: String, icon: Shortcut, weight: Float) {
                val current = screen == page
                val tint = if (current) active else if (mode == 0) ink else ink.copy(alpha = .78f)
                Column(
                    Modifier.weight(weight)
                        .selectable(
                            selected = current,
                            role = androidx.compose.ui.semantics.Role.Tab,
                            onClick = { switchReviewTab(page) },
                        )
                ) {
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 42.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        if (icons) {
                            CompositionLocalProvider(LocalContentColor provides tint) {
                                Glyph(icon)
                            }
                            Spacer(Modifier.width(6.dp))
                        }
                        Text(
                            label,
                            maxLines = 1,
                            fontSize = if (compact) 12.sp else 14.sp,
                            color = tint,
                            fontWeight = if (current) FontWeight.Bold else FontWeight.Medium,
                        )
                    }
                    Box(
                        Modifier.fillMaxWidth().height(3.dp),
                        contentAlignment = Alignment.BottomCenter,
                    ) {
                        HorizontalDivider(
                            thickness = if (current) 3.dp else 1.dp,
                            color =
                                if (current) active else MaterialTheme.colorScheme.outlineVariant,
                        )
                    }
                }
            }
            reviewTab("Overview", "Description", Shortcut.Description, 1f)
            reviewTab("Commits", "Commits", Shortcut.Commits, 1f)
            reviewTab("Diff", "Diff", Shortcut.Diff, 1f)
        }
    }
}

@Composable
internal fun Reader.Overview() {
    val r = review
    var locked by remember { mutableStateOf(prefs.getBoolean(key + "pending", false)) }
    Column(Modifier.verticalScroll(overviewPosition)) {
        OverviewHeading(r)
        ApprovalRow(r, locked)
        if (r.partial) Text("Diff may be incomplete")
        if (locked) {
            Cell(
                "Outcome unknown. Check the thread or review on the server. Already checked manually"
            ) {
                prefs.edit().remove(key + "pending").apply()
                locked = false
                message = "Check marked"
            }
        }
        val progress =
            remember(seen, review) {
                val total = entry.stats.takeUnless { review.partial }
                val done =
                    feed.parts
                        .filter { it.fingerprint in seen }
                        .sumOf { (it.stats?.added ?: 0) + (it.stats?.removed ?: 0) }
                if (total == null || total.added + total.removed == 0) ""
                else " · ${100L * done / (total.added + total.removed)}% lines"
            }
        HorizontalDivider()
        var expanded by remember(key) { mutableStateOf(false) }
        val details =
            source is Api ||
                r.meta?.let {
                    it.reviewers.isNotEmpty() || it.labels.isNotEmpty() || it.milestone.isNotBlank()
                } == true
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val wide = maxWidth >= 760.dp
            val sideWidth = (maxWidth * 0.28f).coerceIn(220.dp, 320.dp)
            Column {
                if (!wide) {
                    OverviewProgress(progress)
                    HorizontalDivider()
                }
                if (details && !wide) {
                    Row(
                        Modifier.fillMaxWidth()
                            .clickable { expanded = !expanded }
                            .heightIn(min = 44.dp)
                            .padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "Reviewers and details",
                            Modifier.weight(1f),
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Text(if (expanded) "−" else "+", fontSize = 20.sp)
                    }
                    if (expanded) {
                        OverviewDetails(r.meta)
                        Spacer(Modifier.height(12.dp))
                    }
                    HorizontalDivider()
                }
                Row(Modifier.fillMaxWidth()) {
                    Column(Modifier.weight(1f)) { OverviewBody(r) }
                    if (wide)
                        Column(Modifier.width(sideWidth).padding(top = 6.dp)) {
                            OverviewProgress(progress)
                            if (details) {
                                HorizontalDivider(Modifier.padding(horizontal = 12.dp))
                                OverviewDetails(r.meta)
                            }
                        }
                }
            }
        }
    }
}

@Composable
private fun Reader.OverviewProgress(progress: String) {
    val r = review
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "${seen.size} of ${r.files.size} viewed$progress" +
                if (updated.isEmpty()) "" else " · ${updated.size} updated",
            Modifier.weight(1f).padding(vertical = 6.dp),
            style = MaterialTheme.typography.labelMedium,
        )
        if ((source as? Api)?.gh == false) Btn("Refresh") { read(entry, true) }
    }
}

@Composable
private fun Reader.OverviewBody(r: Review) {
    val general =
        drafts.indexOfFirst { it.sha == r.head && it.anchor == null && it.reply.isEmpty() }
    val others = drafts.size - (if (general >= 0) 1 else 0)
    if (others > 0) Section("Drafts · " + others)
    drafts.forEachIndexed { i, d ->
        if (i == general) return@forEachIndexed
        fun selectDraft() {
            draftIndex = i
            draft = d
        }
        LinkRow(
            d.anchor?.label() ?: if (d.reply != "") "Reply" else "General comment",
            summary(" · " + d.body).text.take(80).ifBlank { "Empty draft" },
        ) {
            selectDraft()
            edit(existing = true)
        }
        if (d.sha != r.head) {
            Text("HEAD changed. Draft remains on ${d.sha.take(10)}")
            Cell("Select another line") {
                selectDraft()
                reanchor = true
                go("Files")
            }
            Cell("Make general") {
                selectDraft()
                reanchor = true
                edit()
            }
        }
    }
    val api = source as? Api
    val writeKey = "write:" + account
    val snapshotKey = key
    val currentEntry = entry
    Markdown(
        r.description,
        Modifier.padding(12.dp),
        context = SuggestionContext(null, null, emptyList(), mode == 2, 13),
        onTask =
            if (api == null || busy || !prefs.getBoolean(writeKey, false)) null
            else
                { item ->
                    task({
                        check(prefs.getBoolean(writeKey, false)) { "Write access required" }
                        val next =
                            ReviewApi(api, currentEntry, r.head).toggleTask(r.description, item)
                        val cached = db.cache.load(snapshotKey) as? SavedReview
                        if (
                            cached != null &&
                                cached.value.head == r.head &&
                                cached.value.description == r.description
                        )
                            db.cache.save(
                                snapshotKey,
                                cached.copy(value = cached.value.copy(description = next)),
                            )
                        next
                    }) { next ->
                        if (key == snapshotKey && review.head == r.head)
                            review = review.copy(description = next)
                    }
                },
    )
    val gitlab = (source as? Api)?.takeUnless { it.gh }
    if (gitlab != null) {
        OverviewPipeline(gitlab, entry, r, mode == 2, offlineReview) { go("CI") }
    } else
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (source is Api) Btn("CI · ${r.ci} ›") { go("CI") }
            else Text("CI · ${r.ci}", Modifier.padding(horizontal = 10.dp))
            Text(
                r.head.take(10),
                Modifier.weight(1f).padding(horizontal = 6.dp),
                fontFamily = FontFamily.Monospace,
                style = MaterialTheme.typography.bodySmall,
            )
            Btn("Refresh") { read(entry, true) }
            if (source is Demo)
                Btn("Force-push") {
                    val demo = source as Demo
                    demo.pushed = !demo.pushed
                    prefs.edit().putBoolean("push", demo.pushed).apply()
                    read(entry, true)
                }
        }
    if (r.conflicts) Text("Merge conflicts", Modifier.padding(8.dp), fontWeight = FontWeight.Bold)
    Threads()
    OutlinedTextField(
        value = drafts.getOrNull(general)?.body.orEmpty(),
        onValueChange = { text ->
            val next = drafts.toMutableList()
            val index =
                next.indexOfFirst { it.sha == r.head && it.anchor == null && it.reply.isEmpty() }
            if (index >= 0) next.removeAt(index)
            if (text.isNotEmpty()) next.add(Draft(r.head, body = text, cursor = text.length))
            drafts = next
            persistDrafts()
        },
        label = { Text(if ("Comment" in r.actions) "New comment" else "Local draft") },
        minLines = 2,
        maxLines = 6,
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
    )
    Row(verticalAlignment = Alignment.CenterVertically) {
        Btn("Open editor") { edit() }
        val comment = drafts.getOrNull(general)
        if (comment != null && comment.body.isNotBlank() && "Comment" in r.actions)
            Btn("Send") { confirm(comment, "Comment") }
    }
    if (r.actions.isNotEmpty()) {
        var showVerdict by remember { mutableStateOf(false) }
        ActionButton("Finish review", Modifier.fillMaxWidth(), primary = true) {
            showVerdict = true
        }
        if (showVerdict) FinishReview { showVerdict = false }
    }
}
