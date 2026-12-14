package dev.inkpatch

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import java.net.URI
import kotlinx.coroutines.*

@Composable
private fun Reader.ProjectStar(api: Api, path: String) {
    val prefix = account
    var starred by remember(prefix, path) { mutableStateOf<Boolean?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(api, path, retry) {
        failed = false
        try {
            starred = withContext(Dispatchers.IO) { api.starred(path) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            failed = true
        }
    }
    val active = starred
    val label =
        when {
            failed -> "Retry star check"
            active == true -> "Unstar project"
            else -> "Star project"
        }
    IconButton(
        enabled = !busy && (active != null || failed),
        modifier = Modifier.semantics { contentDescription = label },
        onClick = {
            if (failed) {
                retry++
            } else if (active != null)
                task({
                    api.star(path, !active)
                    db.cache.clear(prefix + "-stars-")
                }) {
                    starred = !active
                    message = if (active) "Project unstarred" else "Project starred"
                }
        },
    ) {
        Text(
            when {
                failed -> "↻"
                active == null -> "…"
                active -> "★"
                else -> "☆"
            },
            fontSize = 24.sp,
        )
    }
}

@Composable
internal fun Reader.Inbox() {
    var purge by remember { mutableStateOf(false) }
    if (purge)
        AlertDialog(
            onDismissRequest = { purge = false },
            title = { Text("Delete all drafts, account progress and cache?") },
            confirmButton = {
                Btn("Delete") {
                    catalogJob?.cancel()
                    loadingList = false
                    projects = emptyList()
                    entries = emptyList()
                    listStatus = ""
                    db.work.clear(account)
                    db.cache.clear(account)
                    indexes.clear(account)
                    val changes = prefs.edit()
                    prefs.all.keys.filter { it.startsWith(account) }.forEach { changes.remove(it) }
                    changes.apply()
                    purge = false
                }
            },
            dismissButton = { Btn("Cancel") { purge = false } },
        )
    var input by remember { mutableStateOf("") }
    var opening by remember { mutableStateOf(false) }
    Tabs(
        listOf("Review requested", "Mine", "Projects", "Recent"),
        if (tab == 0) {
            if (repo.isNotEmpty()) 2 else if (mine) 1 else 0
        } else tab + 1,
    ) { n ->
        when (n) {
            0,
            1 -> {
                mine = n == 1
                list()
            }
            2 -> showProjects()
            else -> {
                catalogJob?.cancel()
                loadingList = false
                listStatus = ""
                requestQuery = ""
                tab = 2
                inboxScroll = LazyListState()
                repo = ""
            }
        }
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (
            tab == 1 && (projectQuery.isNotEmpty() || projectPage > 1) ||
                tab == 0 && repo.isNotEmpty()
        )
            IconButton(onClick = { back() }) { Text("←", fontSize = 22.sp) }
        Text(
            if (tab == 2) "On device"
            else if (tab == 1) "Projects"
            else repo.ifEmpty { if (mine) "Created by me" else "Review requested" },
            Modifier.weight(1f).padding(start = 8.dp),
            fontWeight = FontWeight.SemiBold,
        )
        if (tab == 0 && repo.isNotBlank()) (source as? Api)?.let { ProjectStar(it, repo) }
        Btn(if (opening) "Hide" else "Open…") { opening = !opening }
        Options {
            if (tab != 2) item("Refresh") { loadList(true) }
            item("Delete data") { purge = true }
            if (id != "Demo")
                item("Sign out") {
                    tab = 0
                    repo = ""
                    catalogJob?.cancel()
                    db.disconnect(id)
                    prefs.edit().remove("write:" + account).remove("lastAccount").apply()
                    openHome()
                }
        }
    }
    HorizontalDivider()
    if (opening) {
        Field(input, "URL or !IID / #number") { input = it }
        Btn("Open") {
            runCatching {
                    val url = URI(input.trim().removePrefix("#").removePrefix("!"))
                    val parts =
                        if (url.isAbsolute) {
                            require(
                                "https://" + url.rawAuthority == id.split(' ')[1] &&
                                    url.scheme == "https"
                            )
                            url.path
                                .trim('/')
                                .split(
                                    if (id.startsWith("GitHub")) "/pull/" else "/-/merge_requests/"
                                )
                                .also { require(it.size == 2) }
                        } else listOf(repo, url.path)
                    require(parts.first().isNotBlank())
                    read(Entry(parts.first(), parts.last().toInt(), ""))
                }
                .onFailure { message = "Check host, project and number" }
        }
    }
    if (tab == 0 && repo.isNotBlank() && source is Api)
        Field(requestQuery, "Search by title or number") { list(selected = repo, query = it) }
    if (loadingList) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (listStatus.isNotEmpty())
        Text(listStatus, Modifier.padding(8.dp), style = MaterialTheme.typography.labelMedium)
    if (tab == 1) {
        Field(projectQuery, "Search projects") { searchProjects(it) }
        val recentRepos =
            remember(account, projects, projectQuery, projectPage) {
                if (projectQuery.isBlank() && projectPage == 1)
                    recent().map { it.repo }.distinct().filterNot { it in projects }.take(5)
                else emptyList()
            }
        key(projectPage, projectQuery) {
            LazyColumn {
                if (projects.isNotEmpty())
                    item { Section(if (projectQuery.isBlank()) "Starred" else "Search results") }
                items(projects) { path ->
                    LinkRow(path.substringAfterLast('/'), path.substringBeforeLast('/', "")) {
                        list(selected = path)
                    }
                }
                if (!loadingList && projects.isEmpty() && listStatus.isBlank())
                    item {
                        Text(
                            if (projectQuery.isBlank() && projectPage == 1)
                                "No starred projects yet. Search for a project."
                            else "No projects",
                            Modifier.padding(16.dp),
                        )
                    }
                if (recentRepos.isNotEmpty()) item { Section("Recent") }
                items(recentRepos) { path ->
                    LinkRow(path.substringAfterLast('/'), path.substringBeforeLast('/', "")) {
                        list(selected = path)
                    }
                }
                if (projectPage > 1 || projects.size >= projectPageSize)
                    item {
                        Bar {
                            if (projectPage > 1)
                                Btn("Back") { searchProjects(projectQuery, projectPage - 1) }
                            if (projects.size >= projectPageSize)
                                Btn("Next") { searchProjects(projectQuery, projectPage + 1) }
                        }
                    }
            }
        }
        return
    }
    val rows = if (tab == 2) recent() else entries
    if (rows.isEmpty() && !loadingList && listStatus.isBlank())
        Text(
            if (tab == 2) "Open requests will appear here"
            else if (requestQuery.isNotBlank()) "Request not found" else "This page is empty",
            Modifier.padding(16.dp),
        )
    if (tab == 0 && (page > 1 || rows.size >= 30))
        Bar {
            for (n in listOf(page - 1, page + 1)) if (n > 0 && (n < page || rows.size >= 30))
                Btn("p. $n") { list(n, repo, requestQuery) }
        }
    LazyColumn(Modifier.fillMaxSize(), state = inboxScroll) {
        items(rows) { e -> ReviewRow(e) { read(e, offline = tab == 2) } }
    }
}

@Composable
internal fun Reader.RequestAuthor(author: String?, meta: RequestMeta?) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (author != null) {
            val initials =
                author
                    .split('.', '-', '_')
                    .filter { it.isNotEmpty() }
                    .take(2)
                    .joinToString("") { it.take(1) }
                    .uppercase()
            val shape = androidx.compose.foundation.shape.CircleShape
            Box(
                Modifier.size(28.dp)
                    .then(
                        if (mode == 2) Modifier.background(LocalCode.current.palette.hunk, shape)
                        else Modifier.border(1.dp, LocalContentColor.current, shape)
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    initials,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                )
            }
            Text(
                "@$author",
                Modifier.weight(1f, false),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.labelMedium,
            )
        }
        meta?.comments?.let {
            Glyph(Shortcut.Threads)
            Text(it.toString(), style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
private fun Reader.ReviewRow(e: Entry, open: () -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    Column(
        Modifier.fillMaxWidth()
            .padding(5.dp)
            .border(
                1.dp,
                if (mode == 0) LocalContentColor.current
                else MaterialTheme.colorScheme.outlineVariant,
                shape,
            )
            .clickable(onClick = open)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Glyph(Shortcut.Description)
            Text(
                e.repo + " " + (if (id.startsWith("GitLab")) "!" else "#") + e.number,
                Modifier.weight(1f).padding(horizontal = 6.dp),
                style = MaterialTheme.typography.bodySmall,
            )
            Text(requestAge(e.meta?.updated.orEmpty()), style = MaterialTheme.typography.labelSmall)
        }
        Text(
            e.title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )
        RequestAuthor(e.author, e.meta)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            e.stats?.let { StatsText(it, mode) }
            if (e.meta?.draft == true) Text("Draft", style = MaterialTheme.typography.labelMedium)
            Spacer(Modifier.weight(1f))
            e.meta
                ?.ci
                ?.takeIf { it.isNotBlank() }
                ?.let {
                    Status(it, mode == 2)
                    Text(ciLabel(it), style = MaterialTheme.typography.labelMedium)
                }
        }
    }
}
