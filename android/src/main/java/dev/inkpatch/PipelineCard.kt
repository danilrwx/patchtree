package dev.inkpatch

import android.icu.text.RelativeDateTimeFormatter
import android.icu.text.RelativeDateTimeFormatter.Direction
import android.icu.text.RelativeDateTimeFormatter.RelativeUnit
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.util.Locale
import kotlinx.coroutines.CancellationException

internal fun stages(jobs: List<Pipeline>) =
    jobs.sortedBy { it.id }.groupBy { it.stage.ifBlank { "Jobs" } }

internal fun stageStatus(jobs: List<Pipeline>): String {
    val states =
        jobs.map {
            if (it.optional && it.status == "failed") "warning"
            else if (it.optional && it.status == "manual") "skipped" else it.status
        }
    return listOf(
            "failed",
            "running",
            "canceling",
            "canceled",
            "pending",
            "preparing",
            "waiting_for_resource",
            "scheduled",
            "manual",
            "created",
            "warning",
            "success",
        )
        .firstOrNull { it in states } ?: states.firstOrNull() ?: "skipped"
}

@Composable
internal fun Status(status: String, color: Boolean, label: String = status) {
    val (mark, tint) =
        when (status) {
            "success" -> "✓" to Color(0xff287967)
            "failed",
            "failure" -> "×" to Color(0xffc72d4b)
            "running",
            "in_progress" -> "◐" to Color(0xff216ac4)
            "manual" -> "▶" to Color(0xff525866)
            "skipped" -> "»" to Color(0xff71717c)
            "canceled",
            "cancelled" -> "−" to Color(0xff62626c)
            "warning" -> "!" to Color(0xff986000)
            "pending",
            "queued",
            "preparing",
            "waiting_for_resource",
            "scheduled" -> "…" to Color(0xff986000)
            else -> "○" to Color(0xff656571)
        }
    val ink = LocalContentColor.current
    Box(
        Modifier.size(24.dp)
            .clearAndSetSemantics { contentDescription = label }
            .then(
                if (color)
                    Modifier.background(tint.copy(alpha = .23f), CircleShape)
                        .padding(4.dp)
                        .background(tint, CircleShape)
                else Modifier.padding(2.dp).border(1.dp, ink, CircleShape)
            ),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            mark,
            color = if (color) Color.White else ink,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
private fun Chain(jobs: List<Pipeline>, color: Boolean, action: JobAction?) {
    val groups = remember(jobs) { stages(jobs) }
    Row(
        Modifier.horizontalScroll(rememberScrollState()),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        groups.entries.forEachIndexed { index, (name, group) ->
            if (index > 0) HorizontalDivider(Modifier.width(5.dp))
            var show by remember(name) { mutableStateOf(false) }
            val state = stageStatus(group)
            Box {
                Box(Modifier.clickable { show = true }.padding(vertical = 5.dp)) {
                    Status(state, color, "$name · $state")
                }
                DropdownMenu(expanded = show, onDismissRequest = { show = false }) {
                    Text("$name · $state", Modifier.padding(12.dp), fontWeight = FontWeight.Bold)
                    group.forEach { job ->
                        Row(
                            Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Status(job.status, color)
                            Text(
                                job.name,
                                Modifier.weight(1f).padding(start = 6.dp),
                                style = MaterialTheme.typography.bodySmall,
                            )
                            val label = job.actionLabel()
                            if (action != null && label != null)
                                Btn(label) {
                                    show = false
                                    action(job, label)
                                }
                        }
                    }
                }
            }
        }
    }
}

internal typealias JobAction = (Pipeline, String) -> Unit

internal fun Pipeline.actionLabel() =
    when (status) {
        "manual" -> "Run"
        "success",
        "failed",
        "canceled" -> "Retry"
        "running",
        "pending" -> "Stop"
        else -> null
    }

@Composable
internal fun Reader.OverviewPipeline(
    api: Api,
    entry: Entry,
    review: Review,
    color: Boolean,
    offline: Boolean,
    click: () -> Unit,
) {
    var run by remember(review) { mutableStateOf(review.pipeline) }
    val current = run
    val tools = remember(api, entry, review.head) { ReviewApi(api, entry, review.head) }
    val writable = !offline && prefs.getBoolean("write:" + account, false)
    var pending by remember(current) { mutableStateOf<Pipeline?>(null) }
    var generation by remember(current) { mutableIntStateOf(0) }
    pending?.let { job ->
        val label = job.actionLabel()
        if (current != null && label != null)
            AlertDialog(
                onDismissRequest = { pending = null },
                title = { Text("$label job?") },
                text = {
                    Text(
                        "${job.name} · #${job.id}\nPipeline #${current.id} · ${current.sha.take(8)}"
                    )
                },
                dismissButton = { Btn("Cancel") { pending = null } },
                confirmButton = {
                    ActionButton(label, primary = true, enabled = writable && !busy) {
                        pending = null
                        task({
                            check(prefs.getBoolean("write:" + account, false))
                            try {
                                tools.changeJob(current, 1, job, job.sourcePage)
                            } catch (e: java.io.IOException) {
                                error("No response. Refresh CI before retrying")
                            }
                        }) {
                            generation++
                            message = "Request completed"
                        }
                    }
                },
            )
    }
    var jobs by remember(api, entry, run) { mutableStateOf<List<Pipeline>?>(null) }
    LaunchedEffect(api, entry, current, offline, generation) {
        if (!offline && current != null)
            try {
                if (generation > 0) {
                    val fresh =
                        kotlinx.coroutines
                            .withContext(kotlinx.coroutines.Dispatchers.IO) { tools.pipelines(1) }
                            .find { it.id == current.id }
                    if (fresh != null && fresh != current) {
                        run = fresh
                        return@LaunchedEffect
                    }
                }
                jobs = tools.allJobs(current)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                jobs = null
            }
    }
    if (current == null) {
        LinkRow("CI · ${review.ci}", review.head.take(8), click)
    } else
        PipelineRow(
            current,
            jobs,
            color,
            if (writable) { job, _ -> pending = job } else null,
            click,
        )
}

@Composable
internal fun PipelineRow(
    run: Pipeline,
    jobs: List<Pipeline>?,
    color: Boolean,
    action: JobAction? = null,
    click: () -> Unit,
) {
    val shape = RoundedCornerShape(12.dp)
    Box(
        Modifier.fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 5.dp)
            .clip(shape)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
            .clickable(onClick = click)
            .padding(12.dp)
    ) {
        PipelineTitle(run, color, jobs, action)
    }
}

@Composable
internal fun PipelineTitle(
    run: Pipeline,
    color: Boolean,
    jobs: List<Pipeline>? = null,
    action: JobAction? = null,
) {
    val time = remember(run.updated) { requestAge(run.updated) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Status(run.status, color)
        BoxWithConstraints(Modifier.weight(1f)) {
            val wide = maxWidth >= 540.dp
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val status =
                        when (run.status) {
                            "success" -> "passed"
                            "failed" -> "failed"
                            "canceled" -> "canceled"
                            "running" -> "running"
                            "skipped" -> "skipped"
                            "pending" -> "queued"
                            else -> run.status
                        }
                    val link =
                        if (color) MaterialTheme.colorScheme.primary else LocalContentColor.current
                    Text(
                        buildAnnotatedString {
                            append("Pipeline ")
                            withStyle(SpanStyle(color = link)) { append("#${run.id}") }
                            append(" $status")
                        },
                        Modifier.weight(1f),
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.titleSmall,
                    )
                    if (wide && !jobs.isNullOrEmpty())
                        Box(Modifier.widthIn(max = this@BoxWithConstraints.maxWidth * 0.5f)) {
                            Chain(jobs, color, action)
                        }
                }
                Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        run.sha.take(8),
                        Modifier.then(
                                if (color)
                                    Modifier.background(
                                        MaterialTheme.colorScheme.surfaceVariant,
                                        RoundedCornerShape(4.dp),
                                    )
                                else Modifier
                            )
                            .padding(horizontal = 4.dp),
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text(
                        time,
                        Modifier.padding(start = 6.dp),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                if (run.coverage.isNotBlank())
                    Text(
                        "Test coverage ${run.coverage}%",
                        style = MaterialTheme.typography.bodySmall,
                    )
                if (!wide && !jobs.isNullOrEmpty()) Chain(jobs, color, action)
            }
        }
    }
}

@Composable
internal fun StageGraph(
    jobs: List<Pipeline>,
    color: Boolean,
    writable: Boolean,
    open: (String) -> Unit,
    action: (Pipeline, String) -> Unit,
    trace: (Pipeline) -> Unit,
) {
    Column(Modifier.padding(horizontal = 10.dp)) {
        Chain(jobs, color, if (writable) action else null)
        remember(jobs) { stages(jobs) }
            .forEach { (name, group) ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Status(stageStatus(group), color)
                    Text(
                        "$name · ${group.size}",
                        Modifier.padding(8.dp),
                        fontWeight = FontWeight.Bold,
                    )
                }
                group.forEach { job ->
                    Row(
                        Modifier.fillMaxWidth().padding(start = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            Modifier.weight(1f)
                                .clickable(enabled = job.url.isNotBlank()) { open(job.url) }
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Status(job.status, color)
                            Text(
                                job.name,
                                Modifier.padding(start = 6.dp),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                        val label = job.actionLabel()
                        Btn("Log") { trace(job) }
                        if (writable && label != null) Btn(label) { action(job, label) }
                    }
                }
                HorizontalDivider()
            }
    }
}

private val relativeTime by lazy { RelativeDateTimeFormatter.getInstance(Locale.ENGLISH) }

internal fun requestAge(updated: String): String {
    val then = runCatching { Instant.parse(updated) }.getOrNull() ?: return ""
    val delta = Instant.now().epochSecond - then.epochSecond
    val minutes = kotlin.math.abs(delta) / 60
    if (minutes == 0L) return "Just now"
    val (count, unit) =
        when {
            minutes < 60 -> minutes to RelativeUnit.MINUTES
            minutes < 1440 -> minutes / 60 to RelativeUnit.HOURS
            else -> minutes / 1440 to RelativeUnit.DAYS
        }
    return relativeTime.format(
        count.toDouble(),
        if (delta < 0) Direction.NEXT else Direction.LAST,
        unit,
    )
}

internal fun ciLabel(status: String) =
    when (status) {
        "success" -> "Passed"
        "failed" -> "Error"
        "running" -> "Running"
        "pending" -> "Queued"
        "canceled" -> "Canceled"
        "manual" -> "Manual"
        "skipped" -> "Skipped"
        else -> status
    }
