package dev.inkpatch

import java.net.*
import java.util.Base64
import javax.net.ssl.HttpsURLConnection
import org.json.JSONArray
import org.json.JSONObject as J

fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

fun origin(base: String): String {
    val u = URI(base.trim().trimEnd('/'))
    require(
        u.scheme == "https" &&
            u.host != null &&
            u.rawUserInfo == null &&
            u.rawQuery == null &&
            u.rawFragment == null &&
            u.path.orEmpty().isEmpty()
    ) {
        "Введите HTTPS origin"
    }
    return u.toString()
}

internal class MissingResource : IllegalStateException("Нет доступа или ресурс отсутствует")

fun interface Transport {
    fun call(path: String, body: J?, method: String): String
}

class Http(base: String, val token: () -> String?) : Transport {
    private val host = origin(base)

    override fun call(path: String, body: J?, method: String): String =
        request(path, body, method, "application/json") {
            it.bufferedReader().use { reader -> reader.readText() }
        }

    fun image(path: String, github: Boolean): ByteArray =
        request(
            path,
            null,
            "GET",
            if (github) "application/vnd.github.raw+json" else "application/octet-stream",
        ) { stream ->
            val bytes = java.io.ByteArrayOutputStream()
            val block = ByteArray(16384)
            while (true) {
                val n = stream.read(block)
                if (n < 0) break
                check(bytes.size() + n <= 8 * 1024 * 1024)
                bytes.write(block, 0, n)
            }
            bytes.toByteArray()
        }

    fun log(path: String, github: Boolean): String =
        request(
            path,
            null,
            "GET",
            if (github) "application/vnd.github+json" else "text/plain",
            github,
            ::logTail,
        )

    private fun <T> request(
        path: String,
        body: J?,
        method: String,
        accept: String,
        signedLog: Boolean = false,
        read: (java.io.InputStream) -> T,
    ): T {
        require(path.startsWith("/") && !path.startsWith("//") && '\\' !in path)
        val url = URL(host + path)
        require(url.toURI().rawAuthority == URI(host).rawAuthority)
        val c = url.openConnection() as HttpsURLConnection
        try {
            c.instanceFollowRedirects = false
            c.connectTimeout = 12000
            c.readTimeout = 25000
            c.requestMethod = method
            token()?.let { c.setRequestProperty("Authorization", "Bearer $it") }
            c.setRequestProperty("Accept", accept)
            c.useCaches = false
            if (body != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                val bytes = body.toString().toByteArray()
                c.setFixedLengthStreamingMode(bytes.size)
                c.outputStream.use { it.write(bytes) }
            }
            when (val n = c.responseCode) {
                in 200..299 -> return c.inputStream.use(read)
                401 -> error("Подключите аккаунт заново или проверьте срок действия токена")
                403 -> error("Недостаточно прав или лимит API")
                404 -> throw MissingResource()
                302 -> {
                    check(signedLog && host == "https://api.github.com")
                    val target = URL(c.getHeaderField("Location"))
                    check(
                        target.protocol == "https" &&
                            target.userInfo == null &&
                            target.port in listOf(-1, 443)
                    )
                    val download = target.openConnection() as HttpsURLConnection
                    try {
                        download.instanceFollowRedirects = false
                        download.connectTimeout = 12000
                        download.readTimeout = 25000
                        download.useCaches = false
                        check(download.responseCode == 200) { "Лог недоступен" }
                        return download.inputStream.use(read)
                    } finally {
                        download.disconnect()
                    }
                }
                in 300..399 -> error("Перенаправление запрещено")
                else -> error("HTTP $n")
            }
        } finally {
            c.disconnect()
        }
    }
}

fun JSONArray.objects() = List(length()) { getJSONObject(it) }

fun J.str(k: String) = if (isNull(k)) "" else get(k).toString()

class Api(val gh: Boolean, val http: Transport) : Source {
    private val prefix = if (gh) "" else "/api/v4"

    private fun get(path: String) = http.call(prefix + path, null, "GET")

    private fun obj(path: String) = J(get(path))

    private fun page(path: String, p: Int, size: Int = 30) =
        path + (if ('?' in path) "&" else "?") + "page=$p&per_page=$size"

    internal fun all(path: String): List<J> = buildList {
        var p = 1
        do {
            val rows = JSONArray(get(page(path, p++, 100))).objects()
            addAll(rows)
        } while (rows.size == 100 && p <= 100)
    }

    fun identity() = obj("/user").getString(if (gh) "login" else "username")

    internal fun project(repo: String) =
        if (gh) "/repos/" + repo.split('/').joinToString("/") { enc(it) }
        else "/projects/" + enc(repo)

    internal fun request(e: Entry) =
        project(e.repo) + (if (gh) "/pulls/" else "/merge_requests/") + e.number

    override fun projects(page: Int, query: String): List<String> {
        val body = get(page(projectEndpoint(gh, query), page, projectPageSize))
        val rows = if (gh && query.isNotBlank()) J(body).getJSONArray("items") else JSONArray(body)
        return rows.objects().map { it.getString(if (gh) "full_name" else "path_with_namespace") }
    }

    private fun author(data: J): String? =
        data
            .optJSONObject(if (gh) "user" else "author")
            ?.str(if (gh) "login" else "username")
            ?.takeIf { it.isNotBlank() }

    internal fun metadata(j: J): RequestMeta {
        val labels = j.optJSONArray("labels") ?: JSONArray()
        return RequestMeta(
            j.str("state"),
            j.optBoolean("draft") || j.optBoolean("work_in_progress"),
            j.str("updated_at"),
            j.optInt(if (gh) "comments" else "user_notes_count", -1).takeIf { it >= 0 },
            if (gh) j.optJSONObject("head")?.str("ref").orEmpty() else j.str("source_branch"),
            if (gh) j.optJSONObject("base")?.str("ref").orEmpty() else j.str("target_branch"),
            j.optJSONArray(if (gh) "requested_reviewers" else "reviewers")
                ?.objects()
                .orEmpty()
                .map { it.str(if (gh) "login" else "username") }
                .filter { it.isNotBlank() },
            List(labels.length()) { i ->
                labels.optJSONObject(i)?.str("name") ?: labels.optString(i)
            },
            j.optJSONObject("milestone")?.str("title").orEmpty(),
            j.optJSONObject("head_pipeline")?.str("status").orEmpty(),
        )
    }

    private fun starPath(repo: String) =
        "/user/starred/" + repo.split("/").joinToString("/") { enc(it) }

    internal fun starred(repo: String): Boolean {
        if (gh)
            return try {
                get(starPath(repo))
                true
            } catch (_: MissingResource) {
                false
            }
        val path = "/projects?starred=true&search=" + enc(repo.substringAfterLast('/'))
        var n = 1
        while (true) {
            val rows = JSONArray(get(page(path, n++, 100))).objects()
            if (rows.any { it.str("path_with_namespace") == repo }) return true
            if (rows.size < 100) return false
        }
    }

    internal fun star(repo: String, add: Boolean) {
        if (gh) http.call(starPath(repo), null, if (add) "PUT" else "DELETE")
        else http.call(prefix + project(repo) + (if (add) "/star" else "/unstar"), null, "POST")
    }

    override fun inbox(page: Int, repo: String) = requests(page, repo, false)

    internal fun requests(page: Int, repo: String, mine: Boolean, query: String = ""): List<Entry> {
        val term = query.trim()
        if (repo.isNotEmpty() && term.matches(Regex("[!#]?[0-9]+"))) {
            val number =
                term.trimStart('!', '#').toIntOrNull()?.takeIf { it > 0 } ?: return emptyList()
            val row =
                try {
                    obj(request(Entry(repo, number, "")))
                } catch (_: MissingResource) {
                    return emptyList()
                }
            return listOf(
                Entry(repo, number, row.getString("title"), author(row), meta = metadata(row))
            )
        }
        val path =
            when {
                repo != "" && term.isNotEmpty() && gh ->
                    "/search/issues?q=" + enc("is:pr is:open repo:$repo $term")
                repo != "" && term.isNotEmpty() ->
                    project(repo) + "/merge_requests?state=opened&search=" + enc(term)
                repo != "" ->
                    project(repo) + if (gh) "/pulls?state=open" else "/merge_requests?state=opened"
                gh ->
                    "/search/issues?q=is:pr+is:open+" +
                        (if (mine) "author:" else "review-requested:") +
                        enc(identity())
                mine -> "/merge_requests?scope=created_by_me&state=opened"
                else ->
                    "/merge_requests?scope=all&state=opened&reviewer_username=" + enc(identity())
            }
        val raw = get(page(path, page))
        return (if (gh && (repo == "" || term.isNotEmpty())) J(raw).getJSONArray("items")
            else JSONArray(raw))
            .objects()
            .map {
                val name =
                    when {
                        repo != "" -> repo
                        gh -> it.getString("repository_url").substringAfter("/repos/")
                        else ->
                            it.getJSONObject("references")
                                .getString("full")
                                .substringBeforeLast('!')
                    }
                Entry(
                    name,
                    it.getInt(if (gh) "number" else "iid"),
                    it.getString("title"),
                    author(it),
                    meta = metadata(it),
                )
            }
    }

    // Fetch totals in one read-only operation per inbox page, including cross-project reviews.
    fun withStats(rows: List<Entry>): List<Entry> {
        if (rows.isEmpty()) return rows
        val fields =
            rows.mapIndexed { i, e ->
                val repo = J.quote(e.repo)
                if (gh) {
                    val owner = J.quote(e.repo.substringBefore('/'))
                    val name = J.quote(e.repo.substringAfter('/'))
                    "p$i: repository(owner:$owner,name:$name){ mr:pullRequest(number:${e.number}){ additions deletions } }"
                } else {
                    "p$i: project(fullPath:$repo){ mr:mergeRequest(iid:\"${e.number}\"){ headPipeline { status } diffStatsSummary { additions deletions } } }"
                }
            }
        val payload = J().put("query", fields.joinToString(" ", "query ReviewStats { ", " }"))
        val data =
            try {
                J(http.call(if (gh) "/graphql" else "/api/graphql", payload, "POST"))
                    .optJSONObject("data")
            } catch (_: Exception) {
                null
            } ?: return rows
        return rows.mapIndexed { i, e ->
            val mr = data.optJSONObject("p$i")?.optJSONObject("mr")
            val totals = if (gh) mr else mr?.optJSONObject("diffStatsSummary")
            val plus = totals?.optInt("additions", -1) ?: -1
            val minus = totals?.optInt("deletions", -1) ?: -1
            val ci = mr?.optJSONObject("headPipeline")?.str("status")?.lowercase()
            e.copy(
                stats = if (plus < 0 || minus < 0) e.stats else LineStats(plus, minus),
                meta = if (ci.isNullOrBlank()) e.meta else e.meta?.copy(ci = ci),
            )
        }
    }

    private fun patches(rows: List<J>) =
        rows.map {
            val name = it.getString(if (gh) "filename" else "new_path")
            val diff = it.str(if (gh) "patch" else "diff").trimEnd('\n')
            Patch(
                it.str(if (gh) "previous_filename" else "old_path").ifEmpty { name },
                name,
                diff,
                !diff.startsWith("@@") ||
                    it.optBoolean("collapsed") ||
                    it.optBoolean("too_large") ||
                    (gh &&
                        diff.lineSequence().count { line ->
                            line.startsWith("+") || line.startsWith("-")
                        } != it.optInt("changes")),
                it.optBoolean("generated_file"),
                if (gh) it.str("status") in listOf("added", "removed")
                else it.optBoolean("new_file") || it.optBoolean("deleted_file"),
                if (gh) it.str("status") == "removed" else it.optBoolean("deleted_file"),
            )
        }

    internal fun revisions(e: Entry): List<Revision> {
        return all(request(e) + "/commits").map {
            if (gh)
                return@map Revision(
                    it.getString("sha"),
                    it.optJSONArray("parents")?.optJSONObject(0)?.str("sha").orEmpty(),
                    it.getJSONObject("commit").str("message").substringBefore('\n'),
                    it.getJSONObject("commit").optJSONObject("author")?.str("name").orEmpty(),
                    it.getJSONObject("commit").optJSONObject("author")?.str("date").orEmpty(),
                )
            Revision(
                it.getString("id"),
                it.optJSONArray("parent_ids")?.optString(0).orEmpty(),
                it.str("title"),
                it.str("author_name"),
                it.str("committed_date"),
            )
        }
    }

    internal fun commitFiles(e: Entry, rev: Revision): List<Patch> {
        require(rev.sha.matches(Regex("[a-fA-F0-9]{40,64}")))
        if (gh) {
            val files = mutableListOf<J>()
            for (page in 1..30) {
                val batch =
                    obj(project(e.repo) + "/commits/" + rev.sha + "?page=$page&per_page=100")
                        .getJSONArray("files")
                        .objects()
                files.addAll(batch)
                if (batch.size < 100) break
            }
            return patches(files)
        }
        return patches(all(project(e.repo) + "/repository/commits/" + rev.sha + "/diff"))
    }

    private fun head(j: J) =
        if (gh) j.getJSONObject("head").getString("sha") else j.getString("sha")

    override fun read(e: Entry): Review {
        val path = request(e)
        val j = obj(path)
        val head = head(j)
        val refs = j.optJSONObject("diff_refs")
        val start =
            if (gh) j.getJSONObject("base").getString("sha") else refs!!.getString("start_sha")
        val base =
            if (gh)
                obj(project(e.repo) + "/compare/$start...$head?per_page=1")
                    .getJSONObject("merge_base_commit")
                    .getString("sha")
            else refs!!.getString("base_sha")
        check(gh || head == refs!!.getString("head_sha")) { "Дифф обновляется" }
        val files = patches(all(path + if (gh) "/files" else "/diffs"))
        val events = mutableListOf<Discussion>()
        if (gh) {
            val history =
                runCatching { all(project(e.repo) + "/issues/" + e.number + "/events") }
                    .getOrDefault(emptyList())
            for (event in history) {
                val actor =
                    event.optJSONObject("actor")?.str("login").orEmpty().ifBlank { "GitHub" }
                val detail =
                    listOf(
                            "assignee" to "login",
                            "requested_reviewer" to "login",
                            "requested_team" to "name",
                            "label" to "name",
                            "milestone" to "title",
                            "rename" to "to",
                        )
                        .firstNotNullOfOrNull { (k, v) ->
                            event.optJSONObject(k)?.str(v)?.takeIf { it.isNotBlank() }
                        } ?: event.str("commit_id").take(8)
                val text =
                    listOf(event.str("event").replace('_', ' '), detail)
                        .filter { it.isNotBlank() }
                        .joinToString(" · ")
                events.add(
                    Discussion(
                        "event:" + event.str("id"),
                        null,
                        listOf(text),
                        metadata =
                            listOf(
                                NoteInfo(actor, actor, false, createdAt = event.str("created_at"))
                            ),
                    )
                )
            }
        }
        val threads =
            if (gh) {
                val inline =
                    all("$path/comments")
                        .groupBy { it.str("in_reply_to_id").ifEmpty { it.str("id") } }
                        .map { (id, notes) ->
                            val n = notes.first()
                            Discussion(
                                id,
                                if (n.isNull("line")) null
                                else
                                    Anchor(
                                        n.str("path"),
                                        n.getInt("line"),
                                        n.str("side") == "LEFT",
                                        start = n.optInt("start_line"),
                                    ),
                                notes.map {
                                    it.getJSONObject("user").str("login") + " · " + it.str("body")
                                },
                                metadata = notes.map { githubNote(it, n, head) },
                                outdated =
                                    if (n.isNull("line") && n.optInt("original_line") > 0)
                                        Anchor(
                                            n.str("path"),
                                            n.getInt("original_line"),
                                            n.str("side") == "LEFT",
                                        )
                                    else null,
                            )
                        }
                githubThreads(e, j, inline)
            } else
                all("$path/discussions").mapNotNull { t ->
                    val (system, notes) =
                        t.getJSONArray("notes").objects().partition { it.optBoolean("system") }
                    for (event in system) {
                        if (event.optJSONObject("author") == null) continue
                        events.add(
                            Discussion(
                                "event:" + event.str("id"),
                                null,
                                listOf(event.str("body")),
                                metadata = listOf(noteInfo(event, false)),
                            )
                        )
                    }
                    val n = notes.firstOrNull() ?: return@mapNotNull null
                    val position = n.optJSONObject("position")
                    val a =
                        position
                            ?.takeIf { !it.isNull("new_line") || !it.isNull("old_line") }
                            ?.let {
                                val first = it.optJSONObject("line_range")?.optJSONObject("start")
                                val left =
                                    it.isNull("new_line") ||
                                        (first?.str("type") == "old" && !it.isNull("old_line"))
                                val codes = first?.str("line_code")?.split('_')
                                Anchor(
                                    it.str(if (left) "old_path" else "new_path"),
                                    it.getInt(if (left) "old_line" else "new_line"),
                                    left,
                                    start = codes?.getOrNull(if (left) 1 else 2)?.toIntOrNull() ?: 0,
                                )
                            }
                    Discussion(
                        t.str("id"),
                        a.takeIf { position?.str("head_sha") == head },
                        notes.map {
                            it.getJSONObject("author").str("username") + " · " + it.str("body")
                        },
                        n.optBoolean("resolved"),
                        n.optBoolean("resolvable"),
                        metadata = notes.map { noteInfo(it, false) },
                        resolvable = n.optBoolean("resolvable"),
                        outdated = a.takeUnless { position?.str("head_sha") == head },
                    )
                }
        val actions = buildList {
            if (gh) {
                val perms = obj(project(e.repo)).optJSONObject("permissions")
                if (perms?.optBoolean("push") == true && j.str("state") == "open") {
                    add("Comment")
                    if (identity() != j.getJSONObject("user").str("login"))
                        addAll(listOf("Approve", "Request changes"))
                }
            } else if (j.str("state") == "opened") {
                if (!j.optBoolean("discussion_locked") || j.optBoolean("user_can_merge"))
                    add("Comment")
                if (
                    runCatching { obj("$path/approvals").optBoolean("user_can_approve") }
                        .getOrDefault(false)
                )
                    add("Approve")
            }
        }
        val ci =
            if (gh) githubChecks(e.repo, head) else j.optJSONObject("head_pipeline")?.str("status")
        check(head(obj(path)) == head) { "HEAD изменился" }
        return Review(
            j.str("title"),
            j.str(if (gh) "body" else "description"),
            base,
            start,
            head,
            ci ?: "?",
            files,
            threads,
            actions,
            files.size != j.optInt(if (gh) "changed_files" else "changes_count", -1),
            author(j),
            if (gh) j.opt("mergeable") == false else j.optBoolean("has_conflicts"),
            if (gh) null
            else j.optJSONObject("head_pipeline")?.takeIf { it.optLong("id") > 0 }?.pipeline(),
            meta = metadata(j),
            events = events,
            assignees =
                j.optJSONArray("assignees")?.objects()?.map {
                    it.str(if (gh) "login" else "username")
                },
        )
    }

    override fun siblings(e: Entry, sha: String, path: String): List<String> {
        val dir = path.substringBeforeLast('/', "")
        val root = project(e.repo)
        val rows =
            if (gh) {
                val suffix =
                    if (dir.isEmpty()) "" else "/" + dir.split('/').joinToString("/") { enc(it) }
                JSONArray(get("$root/contents$suffix?ref=${enc(sha)}")).objects()
            } else all("$root/repository/tree?ref=${enc(sha)}&path=${enc(dir)}")
        return rows
            .filter { it.str("type") == if (gh) "file" else "blob" }
            .map { it.str("path") }
            .filter {
                it != path &&
                    it.endsWith(".go") &&
                    it.substringBeforeLast('/', "") == dir &&
                    (path.endsWith("_test.go") || !it.endsWith("_test.go"))
            }
    }

    internal fun renderMarkdown(repo: String, raw: String): String {
        val payload =
            if (gh) J().put("text", raw).put("mode", "gfm").put("context", repo)
            else J().put("text", raw).put("gfm", true).put("project", repo)
        val reply = http.call(prefix + "/markdown", payload, "POST")
        return if (gh) reply else J(reply).getString("html")
    }

    internal fun image(e: Entry, sha: String, path: String): ByteArray {
        require(sha.isNotEmpty())
        val url =
            if (gh) "/contents/" + path.split('/').joinToString("/") { enc(it) }
            else "/repository/files/" + enc(path) + "/raw"
        return (http as Http).image(prefix + project(e.repo) + url + "?ref=" + enc(sha), gh)
    }

    override fun file(e: Entry, sha: String, path: String): String {
        val root = project(e.repo)
        if (!gh) return get("$root/repository/files/${enc(path)}/raw?ref=$sha")
        val data =
            obj("$root/contents/" + path.split('/').joinToString("/") { enc(it) } + "?ref=$sha")
        check(data.str("encoding") == "base64") { "Файл слишком большой" }
        return Base64.getMimeDecoder().decode(data.getString("content")).decodeToString()
    }

    internal fun serverDrafts(e: Entry): List<ServerDraft> {
        require(!gh)
        return all(request(e) + "/draft_notes").map {
            val pos = it.optJSONObject("position")
            ServerDraft(
                it.getLong("id"),
                it.getString("note"),
                pos?.str(if (pos.isNull("new_line")) "old_path" else "new_path").orEmpty(),
                pos?.str("head_sha").orEmpty(),
                pos?.optInt(if (pos.isNull("new_line")) "old_line" else "new_line") ?: 0,
                pos != null && pos.isNull("new_line"),
                it.str("discussion_id").ifBlank { it.str("in_reply_to_discussion_id") },
            )
        }
    }

    internal fun changeDraft(e: Entry, r: Review, row: ServerDraft, body: String?): ServerDraft? {
        require(!gh && "Comment" in r.actions && (body == null || body.isNotBlank()))
        check(row in serverDrafts(e)) { "Черновик изменился. Откройте ревью заново" }
        val path = prefix + request(e) + "/draft_notes/" + row.id
        if (body == null) http.call(path, null, "DELETE")
        else {
            check((row.head.isBlank() || row.head == r.head) && head(obj(request(e))) == r.head) {
                "HEAD изменился"
            }
            http.call(path, J().put("note", body), "PUT")
        }
        return body?.let { row.copy(body = it) }
    }

    internal fun approvedBy(e: Entry, login: String): Boolean {
        require(!gh)
        return obj(request(e) + "/approvals").optJSONArray("approved_by")?.objects().orEmpty().any {
            it.optJSONObject("user")?.str("username") == login
        }
    }

    internal fun finishReview(
        e: Entry,
        r: Review,
        rows: List<ServerDraft>,
        summary: String,
        action: String,
    ) {
        require(!gh && "Comment" in r.actions)
        require(
            action in listOf("Comment", "Unapprove", "Request changes") ||
                action == "Approve" && action in r.actions
        )
        require(action != "Comment" || rows.isNotEmpty() || summary.isNotBlank())
        if (rows.isNotEmpty()) publish(e, r, rows)
        if (summary.isNotBlank()) {
            check(head(obj(request(e))) == r.head) { "HEAD изменился. Проверьте ревью в GitLab" }
            http.call(prefix + request(e) + "/notes", J().put("body", summary), "POST")
        }
        if (action != "Comment") send(e, r, Draft(r.head), action)
    }

    internal fun publish(e: Entry, r: Review, expected: List<ServerDraft>) {
        require(!gh && expected.isNotEmpty() && "Comment" in r.actions)
        check(expected.all { it.head.isBlank() || it.head == r.head }) {
            "В ревью есть устаревшие черновики"
        }
        check(serverDrafts(e) == expected && head(obj(request(e))) == r.head) {
            "Ревью изменилось. Обновите список"
        }
        http.call(prefix + request(e) + "/draft_notes/bulk_publish", null, "POST")
    }

    internal fun noteAction(
        e: Entry,
        r: Review,
        info: NoteInfo,
        op: NoteOperation,
        body: String,
        suggestion: Long?,
    ) {
        require("Comment" in r.actions)
        val note = requireNotNull(info.noteId)
        require(r.threads.any { it.metadata?.contains(info) == true })
        if (op != NoteOperation.Apply) require(info.login == identity())
        check(head(obj(request(e))) == r.head) { "HEAD изменился" }
        val thread = r.threads.first { it.metadata?.contains(info) == true }
        val url =
            if (gh)
                project(e.repo) +
                    (if (thread.id == "__issue") "/issues/comments/" else "/pulls/comments/") +
                    note
            else prefix + request(e) + "/notes/" + note
        when (op) {
            NoteOperation.Edit -> {
                require(body.isNotBlank())
                http.call(url, J().put("body", body), if (gh) "PATCH" else "PUT")
            }
            NoteOperation.Delete -> http.call(url, null, "DELETE")
            NoteOperation.Apply -> {
                require(
                    suggestion != null &&
                        info.suggestions.any {
                            it.id == suggestion && !it.applied && it.applicable == true
                        }
                )
                if (gh) {
                    commitSuggestion(e, r, thread, info.suggestions.single { it.id == suggestion })
                    return
                }
                http.call(prefix + project(e.repo) + "/suggestions/$suggestion/apply", null, "PUT")
            }
        }
    }

    override fun send(e: Entry, r: Review, d: Draft, action: String) {
        val path = request(e)
        val a = d.anchor
        val resolve = action in listOf("Resolve", "Reopen")
        require(
            if (resolve) r.threads.any { it.id == d.reply && it.resolve }
            else if (!gh && action in listOf("Add to review", "Unapprove", "Request changes"))
                "Comment" in r.actions
            else action in r.actions
        )
        require(d.sha == r.head && head(obj(path)) == r.head) { "HEAD изменился" }
        if (gh && resolve) {
            resolveGithub(r.threads.first { it.id == d.reply }, action == "Resolve")
            return
        }
        if (gh && d.reply == "__issue") {
            http.call(
                project(e.repo) + "/issues/" + e.number + "/comments",
                J().put("body", d.body),
                "POST",
            )
            return
        }
        if (!gh && action == "Unapprove") {
            http.call(prefix + path + "/unapprove", null, "POST")
            return
        }
        if (!gh && action == "Request changes") {
            val mutation =
                "mutation(\$p: ID!, \$iid: String!) { mergeRequestRequestChanges(input: {projectPath: \$p, iid: \$iid}) { errors } }"
            val result =
                J(
                    http.call(
                        "/api/graphql",
                        J().put("query", mutation)
                            .put("variables", J().put("p", e.repo).put("iid", e.number.toString())),
                        "POST",
                    )
                )
            check(
                !result.has("errors") &&
                    result
                        .optJSONObject("data")
                        ?.optJSONObject("mergeRequestRequestChanges")
                        ?.optJSONArray("errors")
                        ?.length() == 0
            ) {
                "GitLab отклонил запрос изменений"
            }
            return
        }
        val body = J().put("body", d.body)
        val endpoint =
            when {
                resolve -> "/discussions/${enc(d.reply)}"
                gh && d.reply != "" -> "/comments/${enc(d.reply)}/replies"
                gh && a != null -> {
                    val f = r.files.first { (if (a.left) it.old else it.path) == a.path }
                    body
                        .put("commit_id", r.head)
                        .put("path", f.path)
                        .put("side", if (a.left) "LEFT" else "RIGHT")
                        .put("line", a.number)
                    if (a.start > 0) {
                        body
                            .put("start_line", a.start)
                            .put("start_side", if (a.left) "LEFT" else "RIGHT")
                    }
                    "/comments"
                }
                gh -> {
                    body.put("commit_id", r.head).put("event", action.uppercase().replace(' ', '_'))
                    "/reviews"
                }
                action == "Approve" -> {
                    body.remove("body")
                    body.put("sha", r.head)
                    "/approve"
                }
                d.reply != "" -> "/discussions/${enc(d.reply)}/notes"
                else -> {
                    if (a != null) {
                        val f = r.files.first { (if (a.left) it.old else it.path) == a.path }
                        val line = f.lines().first { (if (a.left) it.old else it.new) == a.number }
                        body.put(
                            "position",
                            J().put("position_type", "text")
                                .put("base_sha", r.base)
                                .put("start_sha", r.start)
                                .put("head_sha", r.head)
                                .put("old_path", f.old)
                                .put("new_path", f.path)
                                .put("old_line", line.old)
                                .put("new_line", line.new)
                                .apply { if (a.start > 0) put("line_range", f.gitlabRange(a)) },
                        )
                    }
                    "/discussions"
                }
            }
        if (action == "Add to review") {
            require(!gh && d.body.isNotBlank())
            val draft = J().put("note", d.body)
            if (d.reply.isNotEmpty()) draft.put("in_reply_to_discussion_id", d.reply)
            else if (d.anchor != null) draft.put("position", body.getJSONObject("position"))
            http.call(prefix + path + "/draft_notes", draft, "POST")
        } else if (resolve)
            http.call(prefix + path + endpoint, J().put("resolved", action == "Resolve"), "PUT")
        else http.call(prefix + path + endpoint, body, "POST")
    }
}

// GitLab line codes use both running counters even for a one-sided change.
internal fun Patch.gitlabRange(anchor: Anchor): J {
    val sha =
        java.security.MessageDigest.getInstance("SHA-1").digest(path.toByteArray()).joinToString(
            ""
        ) {
            "%02x".format(it)
        }
    val header = Regex("^@@ -(\\d+)(?:,\\d+)? \\+(\\d+)")
    var oldNo = 0
    var newNo = 0
    var first: J? = null
    for (row in diff.lineSequence()) {
        val sign = row.firstOrNull() ?: continue
        if (sign == '@') {
            val match = header.find(row) ?: continue
            oldNo = match.groupValues[1].toInt()
            newNo = match.groupValues[2].toInt()
            first = null
            continue
        }
        if (sign !in " +-") continue
        val number = if (anchor.left) oldNo else newNo
        if (
            sign != (if (anchor.left) '+' else '-') &&
                (number == anchor.start || number == anchor.number)
        ) {
            val point =
                J().put("line_code", sha + "_" + oldNo + "_" + newNo)
                    .put(
                        "type",
                        when (sign) {
                            '+' -> "new"
                            '-' -> "old"
                            else -> J.NULL
                        },
                    )
            if (number == anchor.start) first = point
            else if (first != null) return J().put("start", first).put("end", point)
        }
        if (sign != '+') oldNo++
        if (sign != '-') newNo++
    }
    error("Диапазон строк изменился")
}
