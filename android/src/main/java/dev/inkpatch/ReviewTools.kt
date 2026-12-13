package dev.inkpatch

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

private data class Confirmation(val label: String, val description: String, val submit: () -> Unit)

@Composable
internal fun Reader.ReviewTools(api: Api, ci: Boolean) {
    val tools = remember(api, entry, review.head) { ReviewApi(api, entry, review.head) }
    val writable = prefs.getBoolean("write:" + account, false)
    var confirm by remember { mutableStateOf<Confirmation?>(null) }
    var generation by remember { mutableIntStateOf(0) }
    var info by remember { mutableStateOf<ReviewInfo?>(null) }
    var error by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(true) }
    var query by remember { mutableStateOf("") }
    var page by remember { mutableIntStateOf(1) }
    var jobPage by remember { mutableIntStateOf(1) }
    var candidates by remember { mutableStateOf(emptyList<Reviewer>()) }
    var more by remember { mutableStateOf(false) }
    var runs by remember { mutableStateOf(emptyList<Pipeline>()) }
    var workflows by remember { mutableStateOf<List<Workflow>?>(null) }
    var selected by remember { mutableStateOf<Pipeline?>(null) }
    val previews = remember(tools, generation, page) { mutableStateMapOf<Long, List<Pipeline>>() }
    var jobs by remember { mutableStateOf(emptyList<Pipeline>()) }
    androidx.activity.compose.BackHandler(selected != null && !busy) {
        selected = null
        jobPage = 1
    }
    val context = LocalContext.current
    fun ask(label: String, detail: String, submit: () -> Unit) {
        confirm = Confirmation(label, detail, submit)
    }
    fun open(url: String) {
        val uri = Uri.parse(url)
        val host = if (api.gh) "github.com" else Uri.parse(id.split(' ')[1]).host
        if (uri.scheme == "https" && uri.host == host)
            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, uri)) }
                .onFailure { message = "Не удалось открыть браузер" }
    }
    LaunchedEffect(tools, generation, page, query, selected, jobPage) {
        loading = true
        error = ""
        val current = selected
        val number = page
        val search = query
        val subpage = jobPage
        try {
            val state = info ?: withContext(Dispatchers.IO) { tools.info() }.also { info = it }
            if (ci) {
                if (current == null) runs = withContext(Dispatchers.IO) { tools.pipelines(number) }
                else if (api.gh) jobs = withContext(Dispatchers.IO) { tools.jobs(current, subpage) }
                else {
                    if (generation > 0) {
                        val fresh =
                            withContext(Dispatchers.IO) { tools.pipelines(number) }
                                .find { it.id == current.id }
                        if (fresh != null && fresh != current) {
                            selected = fresh
                            return@LaunchedEffect
                        }
                    }
                    jobs = tools.allJobs(current)
                }
            } else {
                if (search.isNotBlank()) delay(300)
                val result = withContext(Dispatchers.IO) { tools.candidates(search, number) }
                candidates =
                    result.first.filter { user ->
                        user.login != state.author && state.reviewers.none { it.id == user.id }
                    }
                more = result.second
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.message?.take(140) ?: "Не удалось загрузить данные"
        } finally {
            if (isActive) loading = false
        }
    }
    LaunchedEffect(tools, runs, selected, loading, generation) {
        if (ci && !api.gh && selected == null && !loading && error.isBlank()) {
            for (run in runs.take(6)) {
                if (previews.containsKey(run.id)) continue
                try {
                    val batch = withContext(Dispatchers.IO) { tools.jobs(run, 1) }
                    if (batch.size < 100) previews[run.id] = batch
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    break
                }
            }
        }
    }
    confirm?.let { action ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text(action.label) },
            text = {
                Text(
                    "${entry.key}\n${info?.branch} · ${review.head.take(10)}\n\n${action.description}"
                )
            },
            dismissButton = { Btn("Отмена") { confirm = null } },
            confirmButton = {
                ActionButton("Подтвердить", primary = true, enabled = writable && !busy) {
                    confirm = null
                    task({
                        check(prefs.getBoolean("write:" + account, false))
                        try {
                            action.submit()
                        } catch (e: java.io.IOException) {
                            error("Ответ не получен. Обновите данные перед повтором")
                        }
                    }) {
                        info = null
                        selected = null
                        jobPage = 1
                        page = 1
                        workflows = null
                        generation++
                        message = "Запрос выполнен"
                    }
                }
            },
        )
    }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            info?.branch ?: entry.repo,
            Modifier.weight(1f),
            style = MaterialTheme.typography.labelLarge,
        )
        if (selected != null)
            Btn("Все запуски") {
                selected = null
                jobPage = 1
            }
        Btn("Обновить") {
            info = null
            generation++
        }
    }
    if (!writable)
        Text(
            "Только чтение · для записи подключите PAT с правом записи",
            Modifier.padding(8.dp),
            style = MaterialTheme.typography.bodySmall,
        )
    val state = info
    val canEdit = writable && state?.open == true && !busy
    if (!ci) {
        Field(query, if (api.gh) "Логин участника" else "Имя или логин") {
            query = it
            page = 1
            candidates = emptyList()
        }
    }
    if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (error.isNotBlank()) Text(error, Modifier.padding(8.dp))
    var log by remember(selected) { mutableStateOf<Pipeline?>(null) }
    val opened = log
    if (opened != null) {
        androidx.activity.compose.BackHandler { log = null }
        JobLog(tools, opened) { log = null }
        return
    }
    val current = selected
    val number = if (current == null) page else jobPage
    val hasNext =
        if (!ci) more else if (current == null) runs.size == 30 else api.gh && jobs.size == 30
    if (!loading && (number > 1 || hasNext))
        Row {
            if (number > 1) Btn("‹ Назад") { if (current == null) page-- else jobPage-- }
            if (hasNext) Btn("Далее ›") { if (current == null) page++ else jobPage++ }
        }
    if (ci && (loading || error.isNotBlank())) return
    fun jobAction(current: Pipeline): JobAction = { job, label ->
        ask(
            "$label задание",
            "${job.name} · #${job.id}\nПайплайн #${current.id} · ${current.sha.take(10)}",
        ) {
            tools.changeJob(current, page, job, job.sourcePage)
        }
    }
    key(number, current, query) {
        LazyColumn(Modifier.fillMaxSize()) {
            if (!ci) {
                item { Section("Назначены") }
                if (state != null && state.reviewers.isEmpty())
                    item { Text("Пока никто", Modifier.padding(8.dp)) }
                items(state?.reviewers.orEmpty()) { user ->
                    PersonRow(user, if (canEdit) "Снять" else null) {
                        ask("Снять ревьюера", "Убрать @${user.login} из ревьюеров?") {
                            tools.assign(user, false)
                        }
                    }
                }
                if (loading || error.isNotBlank()) return@LazyColumn
                item { Section("Участники проекта") }
                if (candidates.isEmpty())
                    item {
                        Text("На этой странице нет подходящих участников", Modifier.padding(10.dp))
                    }
                items(candidates) { user ->
                    PersonRow(user, if (canEdit) "Назначить" else null) {
                        ask(
                            "Назначить ревьюера",
                            "Запросить ревью у @${user.login}? Остальные ревьюеры сохранятся.",
                        ) {
                            tools.assign(user, true)
                        }
                    }
                }
            } else if (current == null) {
                if (canEdit && state != null && state.sameProject)
                    item {
                        ActionButton("Запустить CI", Modifier.fillMaxWidth()) {
                            if (api.gh) task({ tools.workflows() }) { workflows = it }
                            else
                                ask("Новый пайплайн", "Запустить пайплайн для этого MR?") {
                                    tools.start(state.branch, null)
                                }
                        }
                    }
                workflows?.let { all ->
                    item {
                        Section("Выберите workflow с workflow_dispatch без обязательных параметров")
                    }
                    items(all) { flow ->
                        Cell(flow.name) {
                            ask("Запустить workflow", flow.name) {
                                tools.start(requireNotNull(state).branch, flow)
                            }
                        }
                    }
                }
                if (runs.isEmpty()) item { Text("Запусков пока нет", Modifier.padding(10.dp)) }
                items(runs) { run ->
                    if (api.gh)
                        LinkRow("#${run.id} · ${run.status}", "${run.name} · ${run.sha.take(10)}") {
                            selected = run
                            jobs = emptyList()
                            jobPage = 1
                        }
                    else
                        PipelineRow(
                            run,
                            previews[run.id],
                            mode == 2,
                            if (writable) jobAction(run) else null,
                        ) {
                            selected = run
                            jobs = emptyList()
                            jobPage = 1
                        }
                }
            } else {
                item {
                    if (api.gh)
                        Section("#${current.id} · ${current.status} · ${current.sha.take(10)}")
                    else PipelineTitle(current, mode == 2)
                    Row {
                        if (current.url.isNotBlank()) Btn("В браузере") { open(current.url) }
                        val active =
                            current.status in
                                listOf(
                                    "running",
                                    "created",
                                    "pending",
                                    "queued",
                                    "in_progress",
                                    "waiting",
                                    "waiting_for_resource",
                                    "preparing",
                                )
                        val retry =
                            if (api.gh)
                                current.status in
                                    listOf(
                                        "success",
                                        "failure",
                                        "cancelled",
                                        "timed_out",
                                        "startup_failure",
                                    )
                            else current.status in listOf("failed", "canceled")
                        if (writable && (active || retry))
                            Btn(if (active) "Остановить" else "Перезапустить") {
                                val what =
                                    if (active) "Остановить запуск"
                                    else if (api.gh) "Повторить запуск"
                                    else "Повторить неуспешные и отменённые задания"
                                ask(
                                    what,
                                    "#${current.id} · ${current.name} · ${current.sha.take(10)}",
                                ) {
                                    tools.changeRun(current, page, retry)
                                }
                            }
                    }
                    Section("Задания")
                    if (jobs.isEmpty()) Text("Нет доступных заданий", Modifier.padding(10.dp))
                }
                if (api.gh)
                    items(jobs) { job ->
                        Btn("Лог · " + job.name) { log = job }
                        if (job.url.isNotBlank()) LinkRow(job.name, job.status) { open(job.url) }
                        else Text("${job.name} · ${job.status}", Modifier.padding(10.dp))
                    }
                else if (jobs.isNotEmpty()) {
                    item {
                        StageGraph(
                            jobs,
                            mode == 2,
                            writable,
                            ::open,
                            jobAction(current),
                            { log = it },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun Reader.PersonRow(user: Reviewer, label: String?, click: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("@${user.login}", style = MaterialTheme.typography.titleSmall)
            if (user.name.isNotEmpty()) Text(user.name, style = MaterialTheme.typography.bodySmall)
        }
        if (label != null) Btn(label, click)
    }
    HorizontalDivider()
}
