package dev.inkpatch

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*

@Composable
internal fun Reader.OverviewDetails(meta: RequestMeta?) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Reviewers",
                Modifier.weight(1f),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
            )
            if (source is Api) Btn("Edit") { go("Reviewers") }
        }
        if (meta?.reviewers.isNullOrEmpty())
            Text("None", style = MaterialTheme.typography.bodySmall)
        meta?.reviewers?.forEach { RequestAuthor(it, null) }
        ReviewEditors()
        if (!meta?.labels.isNullOrEmpty()) {
            HorizontalDivider(Modifier.padding(vertical = 4.dp))
            Text(
                "Labels",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
            )
            for (label in meta!!.labels) {
                Text(
                    label,
                    Modifier.border(
                            1.dp,
                            MaterialTheme.colorScheme.outlineVariant,
                            RoundedCornerShape(14.dp),
                        )
                        .padding(horizontal = 9.dp, vertical = 3.dp),
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }
        if (meta != null) {
            HorizontalDivider(Modifier.padding(vertical = 4.dp))
            MilestoneEditor(meta)
        }
    }
}

@Composable
private fun Reader.MilestoneEditor(meta: RequestMeta) {
    val api = source as? Api
    val writeKey = "write:" + account
    val snapshot = key
    val r = review
    val current = entry
    var open by remember(snapshot) { mutableStateOf(false) }
    var page by remember(snapshot) { mutableIntStateOf(1) }
    var rows by remember(snapshot) { mutableStateOf(emptyList<Milestone>()) }
    var choice by remember(snapshot) { mutableStateOf<Milestone?>(null) }
    var confirming by remember(snapshot) { mutableStateOf(false) }
    fun load(n: Int) {
        if (api == null) return
        task({ ReviewApi(api, current, r.head).milestones(n) }) { result ->
            rows = result
            page = n
            open = true
        }
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            "Revision",
            Modifier.weight(1f),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
        )
        if (api != null && !offlineReview && prefs.getBoolean(writeKey, false))
            Btn(if (open) "Cancel" else "Edit") {
                if (open) {
                    open = false
                    confirming = false
                } else load(1)
            }
    }
    Text(meta.milestone.ifBlank { "None" }, style = MaterialTheme.typography.bodyMedium)
    if (!open || api == null) return
    if (confirming) {
        Text(
            choice?.let { "Assign ${it.title}?" } ?: "Remove milestone?",
            style = MaterialTheme.typography.bodyMedium,
        )
        Btn("Save") {
            val selected = choice
            task({
                check(prefs.getBoolean(writeKey, false)) { "Write access required" }
                val title = ReviewApi(api, current, r.head).setMilestone(meta.milestone, selected)
                val cached = db.cache.load(snapshot) as? SavedReview
                if (cached != null && cached.value.head == r.head)
                    db.cache.save(
                        snapshot,
                        cached.copy(
                            value =
                                cached.value.copy(meta = cached.value.meta?.copy(milestone = title))
                        ),
                    )
                title
            }) { title ->
                if (key == snapshot && review.head == r.head)
                    review = review.copy(meta = review.meta?.copy(milestone = title))
                open = false
                confirming = false
            }
        }
        return
    }
    if (meta.milestone.isNotBlank())
        Btn("Remove milestone") {
            choice = null
            confirming = true
        }
    if (rows.isEmpty()) Text("No active revisions")
    for (row in rows) Btn(row.title) {
        choice = row
        confirming = true
    }
    Row {
        if (page > 1) Btn("Back") { load(page - 1) }
        if (rows.size == 20) Btn("Next") { load(page + 1) }
    }
}

@Composable
internal fun Reader.OverviewHeading(r: Review) {
    val meta = r.meta
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(entry.repo, Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
            entry.stats?.let { StatsText(it, mode) }
        }
        Text(r.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (meta != null) {
                val status =
                    when {
                        meta.draft -> "Draft"
                        meta.state == "opened" || meta.state == "open" -> "Open"
                        meta.state == "merged" -> "Merged"
                        meta.state == "closed" -> "Closed"
                        else -> meta.state
                    }
                if (status.isNotBlank())
                    Text(
                        status,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                    )
            }
            Box(Modifier.weight(1f)) { RequestAuthor(entry.author, null) }
            if (meta != null)
                Text(requestAge(meta.updated), style = MaterialTheme.typography.labelSmall)
        }
        if (meta != null && meta.source.isNotBlank())
            Text(
                meta.source + " → " + meta.target,
                fontFamily = FontFamily.Monospace,
                style = MaterialTheme.typography.bodySmall,
                color =
                    if (mode == 2) LocalCode.current.palette.accent else LocalContentColor.current,
            )
    }
}
