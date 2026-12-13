package dev.inkpatch

import org.json.JSONArray
import org.json.JSONObject as J

internal data class Milestone(val id: Long, val title: String)

internal data class Reviewer(val id: Long, val login: String, val name: String)

data class Pipeline(
    val id: Long,
    val status: String,
    val name: String,
    val sha: String,
    val url: String,
    val stage: String = "",
    val optional: Boolean = false,
    val sourcePage: Int = 1,
    val updated: String = "",
    val coverage: String = "",
) : java.io.Serializable

internal fun J.pipeline(gh: Boolean = false, page: Int = 1) =
    Pipeline(
        getLong("id"),
        str("conclusion").ifBlank { str("status") },
        str("name").ifBlank { str("ref") },
        str(if (gh) "head_sha" else "sha"),
        str(if (gh) "html_url" else "web_url"),
        str("stage"),
        optBoolean("allow_failure"),
        page,
        str("updated_at").ifBlank { str("created_at") },
        str("coverage"),
    )

internal data class ReviewInfo(
    val branch: String,
    val author: String,
    val reviewers: List<Reviewer>,
    val open: Boolean,
    val sameProject: Boolean,
)

internal data class Workflow(val id: Long, val name: String)

internal class ReviewApi(
    private val api: Api,
    private val entry: Entry,
    private val revision: String,
) {
    private val gh = api.gh

    private fun fresh(): J {
        val row = J(get(request))
        check(
            (if (gh) row.getJSONObject("head") else row).str("sha") == revision &&
                row.str("state") in listOf("open", "opened")
        ) {
            "Обновите обзор"
        }
        return row
    }

    fun labels(page: Int): List<String> =
        JSONArray(
                get(
                    "$project/labels?per_page=30&page=$page" +
                        if (gh) "" else "&include_ancestor_groups=true"
                )
            )
            .objects()
            .map { it.getString("name") }

    fun update(kind: String, value: String, add: Boolean) {
        val row = fresh()
        if (kind == "draft") {
            check((row.optBoolean("draft") || row.optBoolean("work_in_progress")) != add)
            if (gh) {
                val op = if (add) "convertPullRequestToDraft" else "markPullRequestReadyForReview"
                val query =
                    "mutation(\$id:ID!){$op(input:{pullRequestId:\$id}){pullRequest{isDraft}}}"
                val result =
                    J(
                        api.http.call(
                            "/graphql",
                            J().put("query", query)
                                .put("variables", J().put("id", row.getString("node_id"))),
                            "POST",
                        )
                    )
                check(
                    result
                        .optJSONObject("data")
                        ?.optJSONObject(op)
                        ?.optJSONObject("pullRequest")
                        ?.opt("isDraft") == add
                ) {
                    "Проверьте статус PR"
                }
            } else {
                check(row.str("title") == entry.title) { "Заголовок изменился" }
                val title = if (add) "Draft: " + entry.title else readyTitle(entry.title)
                check(title != entry.title && title.isNotBlank())
                val result = J(api.http.call(request, J().put("title", title), "PUT"))
                check(api.metadata(result).draft == add) { "Проверьте статус MR" }
            }
            return
        }
        val issue = "$project/issues/${entry.number}"
        if (kind == "labels") {
            val labels = api.metadata(row).labels.toMutableSet()
            check(if (add) labels.add(value) else labels.remove(value)) { "Метки изменились" }
            if (gh)
                api.http.call(
                    "$issue/labels" + if (add) "" else "/" + enc(value).replace("+", "%20"),
                    if (add) J().put("labels", JSONArray().put(value)) else null,
                    if (add) "POST" else "DELETE",
                )
            else {
                check(',' !in value)
                api.http.call(
                    request,
                    J().put(if (add) "add_labels" else "remove_labels", value),
                    "PUT",
                )
            }
            check((value in api.metadata(fresh()).labels) == add) { "Проверьте метки на сервере" }
        } else {
            require(kind == "assignees")
            val users = people(row.getJSONArray("assignees"))
            check(users.any { it.login == value } != add) { "Исполнители изменились" }
            if (gh)
                api.http.call(
                    "$issue/assignees",
                    J().put("assignees", JSONArray().put(value)),
                    if (add) "POST" else "DELETE",
                )
            else {
                val ids = users.filter { it.login != value }.map { it.id }.toMutableList()
                if (add) {
                    val match =
                        JSONArray(get("$project/members/all?query=" + enc(value) + "&per_page=100"))
                            .objects()
                            .firstOrNull { it.str("username") == value }
                    ids.add(checkNotNull(match) { "Участник не найден" }.getLong("id"))
                }
                api.http.call(
                    request,
                    J().put("assignee_ids", JSONArray(ids.ifEmpty { listOf(0L) })),
                    "PUT",
                )
            }
            check(people(fresh().getJSONArray("assignees")).any { it.login == value } == add) {
                "Проверьте исполнителей на сервере"
            }
        }
    }

    fun reactions(
        note: Long,
        issue: Boolean,
        emoji: String? = null,
        remove: Long? = null,
    ): List<Reaction> {
        val path =
            if (gh) "$project/" + (if (issue) "issues" else "pulls") + "/comments/$note/reactions"
            else "$request/notes/$note/award_emoji"
        if (remove != null) api.http.call("$path/$remove", null, "DELETE")
        else if (emoji != null)
            api.http.call(path, J().put(if (gh) "content" else "name", emoji), "POST")
        return api.all(path.removePrefix(root)).map {
            Reaction(
                it.getLong("id"),
                it.str(if (gh) "content" else "name"),
                it.optJSONObject("user")?.str(if (gh) "login" else "username").orEmpty(),
            )
        }
    }

    fun trace(job: Long): String {
        val path = if (gh) "$project/actions/jobs/$job/logs" else "$project/jobs/$job/trace"
        return (api.http as? Http)?.log(path, gh) ?: get(path)
    }

    private val root = if (gh) "" else "/api/v4"
    private val project = root + api.project(entry.repo)
    private val request = root + api.request(entry)

    private fun get(path: String) = api.http.call(path, null, "GET")

    private fun people(array: JSONArray) =
        array.objects().map {
            Reviewer(
                it.getLong("id"),
                it.getString(if (gh) "login" else "username"),
                it.str("name"),
            )
        }

    private fun milestone(row: J) =
        Milestone(row.getLong(if (gh) "number" else "id"), row.getString("title"))

    fun milestones(page: Int): List<Milestone> {
        val filter = if (gh) "state=open" else "state=active&include_ancestors=true"
        return JSONArray(get("$project/milestones?$filter&per_page=20&page=$page"))
            .objects()
            .map(::milestone)
    }

    fun setMilestone(previous: String, choice: Milestone?): String {
        val mr = J(get(request))
        val head = if (gh) mr.getJSONObject("head") else mr
        check(
            head.str("sha") == revision &&
                mr.optJSONObject("milestone")?.str("title").orEmpty() == previous
        ) {
            "Запрос изменился. Обновите обзор"
        }
        val saved =
            if (gh)
                api.http.call(
                    "$project/issues/${entry.number}",
                    J().put("milestone", choice?.id ?: J.NULL),
                    "PATCH",
                )
            else api.http.call(request, J().put("milestone_id", choice?.id ?: 0), "PUT")
        val response = J(saved)
        val actual = response.optJSONObject("milestone")?.let(::milestone)
        check(response.has("milestone") && actual?.id == choice?.id) {
            "Не удалось подтвердить версию. Обновите обзор"
        }
        return actual?.title.orEmpty()
    }

    fun toggleTask(original: String, task: ChecklistTask): String {
        val field = if (gh) "body" else "description"
        val current = J(get(request))
        val head = if (gh) current.getJSONObject("head") else current
        check(head.str("sha") == revision && current.str(field) == original) {
            "MR изменился. Обновите обзор"
        }
        val next = task.toggle(original)
        val saved = J(api.http.call(request, J().put(field, next), if (gh) "PATCH" else "PUT"))
        check(saved.str(field) == next) { "Не удалось подтвердить отметку. Обновите обзор" }
        return next
    }

    fun info(): ReviewInfo {
        val mr = J(get(request))
        val head = if (gh) mr.getJSONObject("head") else mr
        check(head.getString("sha") == revision) { "HEAD изменился. Обновите обзор" }
        val users = mr.getJSONArray(if (gh) "requested_reviewers" else "reviewers")
        return ReviewInfo(
            head.getString(if (gh) "ref" else "source_branch"),
            mr.getJSONObject(if (gh) "user" else "author")
                .getString(if (gh) "login" else "username"),
            people(users),
            mr.str("state") == if (gh) "open" else "opened",
            !gh || head.optJSONObject("repo")?.str("full_name").equals(entry.repo, true),
        )
    }

    fun candidates(query: String, page: Int): Pair<List<Reviewer>, Boolean> {
        val q = query.trim().removePrefix("@")
        val url =
            if (gh) "$project/collaborators?affiliation=all"
            else "$project/members/all?query=${enc(q)}"
        val rows = JSONArray(get("$url&per_page=100&page=$page"))
        return people(JSONArray(rows.objects().filter { it.str("state") in listOf("", "active") }))
            .filter { !gh || it.login.contains(q, true) } to (rows.length() == 100)
    }

    fun assign(person: Reviewer, add: Boolean) {
        val current = info()
        check(current.open && person.login != current.author) {
            "Проверьте автора и статус запроса"
        }
        val ids = current.reviewers.map { it.id }.toMutableSet()
        check(if (add) ids.add(person.id) else ids.remove(person.id)) {
            "Список уже изменился. Обновите его"
        }
        val response =
            if (gh)
                api.http.call(
                    "$request/requested_reviewers",
                    J().put("reviewers", JSONArray().put(person.login)),
                    if (add) "POST" else "DELETE",
                )
            else api.http.call(request, J().put("reviewer_ids", JSONArray(ids)), "PUT")
        val updated =
            J(response)
                .getJSONArray(if (gh) "requested_reviewers" else "reviewers")
                .objects()
                .map { it.getLong("id") }
                .toSet()
        check(updated.containsAll(ids) && (person.id in updated) == add) {
            "Проверьте список ревьюеров на сервере"
        }
    }

    private fun runs(path: String, field: String, page: Int): List<Pipeline> {
        val size = if (!gh && field == "jobs") 100 else 30
        val raw = get(path + (if ('?' in path) "&" else "?") + "per_page=$size&page=$page")
        return (if (gh) J(raw).getJSONArray(field) else JSONArray(raw)).objects().map {
            it.pipeline(gh, page)
        }
    }

    fun pipelines(page: Int) =
        runs(
            if (gh) "$project/actions/runs?head_sha=${enc(revision)}" else "$request/pipelines",
            "workflow_runs",
            page,
        )

    fun jobs(run: Pipeline, page: Int) =
        runs(
            if (gh) "$project/actions/runs/${run.id}/jobs" else "$project/pipelines/${run.id}/jobs",
            "jobs",
            page,
        )

    suspend fun allJobs(run: Pipeline): List<Pipeline> {
        val result = mutableListOf<Pipeline>()
        var page = 1
        do {
            val batch =
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    jobs(run, page++)
                }
            if (batch.isNotEmpty() && result.lastOrNull()?.id == batch.last().id) break
            result.addAll(batch)
        } while (batch.size == 100)
        return result.distinctBy { it.id }
    }

    fun workflows() =
        if (!gh) emptyList()
        else
            J(get("$project/actions/workflows?per_page=100"))
                .getJSONArray("workflows")
                .objects()
                .filter { it.str("state") == "active" }
                .map { Workflow(it.getLong("id"), it.str("name")) }

    fun start(branch: String, workflow: Workflow?) {
        val current = info()
        check(current.open && current.branch == branch && current.sameProject) {
            "Проверьте ветку и статус запроса"
        }
        if (gh) {
            val id = requireNotNull(workflow).id
            api.http.call(
                "$project/actions/workflows/$id/dispatches",
                J().put("ref", branch),
                "POST",
            )
        } else api.http.call("$request/pipelines", J(), "POST")
    }

    fun changeJob(run: Pipeline, runPage: Int, job: Pipeline, jobPage: Int) {
        check(!gh)
        info()
        check(
            pipelines(runPage).any { it.id == run.id && it.sha == run.sha } &&
                jobs(run, jobPage).any { it.id == job.id && it.status == job.status }
        ) {
            "Задание изменилось. Обновите CI"
        }
        val action =
            when (job.status) {
                "manual" -> "play"
                "failed",
                "canceled",
                "success" -> "retry"
                "running",
                "pending" -> "cancel"
                else -> error("Действие недоступно")
            }
        api.http.call("$project/jobs/${job.id}/$action", J(), "POST")
    }

    fun changeRun(run: Pipeline, page: Int, retry: Boolean) {
        info()
        val actual = pipelines(page).firstOrNull { it.id == run.id && it.sha == run.sha }
        check(actual != null && actual.status == run.status) { "Статус изменился. Обновите CI" }
        val path = if (gh) "$project/actions/runs" else "$project/pipelines"
        val action = if (!retry) "cancel" else if (gh) "rerun" else "retry"
        api.http.call("$path/${run.id}/$action", J(), "POST")
    }
}
