package dev.inkpatch

import androidx.compose.foundation.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.coroutines.*

internal fun Reader.loadList(force: Boolean = false, debounce: Boolean = false) {
    catalogJob?.cancel()
    val adapter = source
    val selected = repo
    val p = page
    val catalog = tab == 1
    val term = projectQuery.trim()
    val search = requestQuery.trim()
    val index = projectPage
    val authored = mine && selected.isEmpty()
    val prefix = account
    listStatus = ""
    loadingList = true
    catalogJob =
        scope.launch {
            var displayed = false
            try {
                if (debounce) delay(350)
                if (catalog)
                    db.cache.catalog(
                        prefix + "-stars-$index-" + hash(term),
                        String::class.java,
                        force,
                        { withContext(Dispatchers.IO) { adapter.projects(index, term) } },
                    ) {
                        projects = it
                        displayed = true
                    }
                else
                    db.cache.catalog(
                        prefix +
                            hash(if (search.isEmpty()) selected else selected + "?" + search) +
                            (if (authored) "-mine-$p" else "-inbox-stats-$p"),
                        Entry::class.java,
                        force,
                        {
                            val fresh =
                                withContext(Dispatchers.IO) {
                                    if (adapter is Api && (authored || search.isNotEmpty()))
                                        adapter.requests(p, selected, authored, search)
                                    else adapter.inbox(p, selected)
                                }
                            entries = fresh
                            displayed = true
                            if (adapter is Api)
                                withContext(Dispatchers.IO) { adapter.withStats(fresh) }
                            else fresh
                        },
                    ) {
                        entries = it
                        displayed = true
                    }
                listStatus = ""
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                listStatus =
                    if (displayed) "Could not update · cached data"
                    else (e as? IllegalStateException)?.message ?: "Could not load list"
            } finally {
                if (isActive) loadingList = false
            }
        }
}

internal fun Reader.searchProjects(query: String, index: Int = 1) {
    projectQuery = query
    projectPage = index
    projects = emptyList()
    loadList(debounce = query.isNotBlank() && index == 1)
}

internal fun Reader.showProjects() {
    requestQuery = ""
    tab = 1
    repo = ""
    loadList()
}

internal fun Reader.list(p: Int = 1, selected: String = "", query: String = "") {
    requestQuery = if (selected.isBlank()) "" else query
    inboxScroll = LazyListState()
    tab = 0
    repo = selected
    page = p
    entries = emptyList()
    loadList(debounce = requestQuery.isNotBlank())
}

internal fun Reader.openHome() {
    val name = homeAccount(prefs.all.keys, prefs.getString("lastAccount", null))
    if (name != null) choose(name, db.api(name))
    else {
        catalogJob?.cancel()
        if (id.isNotEmpty()) indexes.clear(account, persistent = false)
        id = ""
        stack.clear()
        screen = "patchtree"
    }
}

internal fun Reader.choose(name: String, adapter: Source) {
    if (id.isNotEmpty() && id != name) indexes.clear(account, persistent = false)
    if (name != "Demo") prefs.edit().putString("lastAccount", name).apply()
    stack.clear()
    message = ""

    id = name
    mine = false
    tab = 0
    page = 1
    source = adapter
    projects = emptyList()
    projectPage = 1
    projectQuery = ""
    entries = emptyList()
    repo = ""
    screen = "Review requested"
    list()
}

@Suppress("UNCHECKED_CAST")
internal fun Reader.recent() = (db.work.load(account + "recent") as? List<Entry>).orEmpty()
