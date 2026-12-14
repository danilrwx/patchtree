package dev.inkpatch

import java.io.Serializable
import kotlinx.coroutines.*

internal const val projectPageSize = 30
private const val catalogTtl = 5 * 60 * 1000L

internal fun projectEndpoint(gh: Boolean, query: String): String {
    val term = query.trim()
    return when {
        gh && term.isEmpty() -> "/user/starred"
        gh -> "/search/repositories?q=" + enc(term)
        term.isEmpty() -> "/projects?starred=true&order_by=last_activity_at"
        else -> "/projects?search_namespaces=true&search=" + enc(term)
    }
}

private data class Snapshot(val saved: Long, val rows: ArrayList<*>) : Serializable

internal suspend fun <T : Any> Disk.catalog(
    key: String,
    type: Class<T>,
    force: Boolean,
    fetch: suspend () -> List<T>,
    display: (List<T>) -> Unit,
) {
    val cached = withContext(Dispatchers.IO) { load(key) as? Snapshot }
    if (cached != null && cached.rows.all(type::isInstance)) {
        display(cached.rows.map { requireNotNull(type.cast(it)) })
        if (!force && System.currentTimeMillis() - cached.saved in 0L until catalogTtl) return
    }
    val rows = fetch()
    currentCoroutineContext().ensureActive()
    display(rows)
    withContext(Dispatchers.IO) {
        synchronized(this@catalog) {
            ensureActive()
            save(key, Snapshot(System.currentTimeMillis(), ArrayList(rows)))
        }
    }
}

internal data class SavedReview(val value: Review, val fetchedAt: Long) : Serializable

internal fun Disk.reviewSnapshot(
    key: String,
    offline: Boolean,
    refresh: Boolean,
    fetch: () -> Review,
): Triple<Review, Review?, Boolean> {
    val cached = load(key)
    val old = (cached as? SavedReview)?.value ?: cached as? Review
    if (offline && old != null) return Triple(old, old, true)
    if (
        !refresh &&
            cached is SavedReview &&
            System.currentTimeMillis() - cached.fetchedAt in 0L until catalogTtl
    )
        return Triple(cached.value, old, false)
    val fresh =
        try {
            fetch()
        } catch (e: java.io.IOException) {
            if (refresh || old == null) throw e
            return Triple(old, old, true)
        }
    save(key, SavedReview(fresh, System.currentTimeMillis()))
    return Triple(fresh, old, false)
}

internal fun homeAccount(keys: Set<String>, last: String?): String? {
    if (last != null && "account:$last" in keys) return last
    return keys.filter { it.startsWith("account:") }.minOrNull()?.removePrefix("account:")
}
