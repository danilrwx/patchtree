package dev.inkpatch

import java.io.Serializable
import java.security.MessageDigest

fun hash(s: String) =
    MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") {
        "%02x".format(it)
    }

data class Line(val old: Int?, val new: Int?, val sign: Char, val text: String) : Serializable

data class Patch(
    val old: String,
    val path: String,
    val diff: String,
    val incomplete: Boolean = false,
    val generated: Boolean = false,
    val oneSided: Boolean = false,
    val deleted: Boolean = false,
) : Serializable {
    private companion object {
        const val serialVersionUID = 7565664489607939631L
    }

    val fingerprint
        get() = hash("$old\u0000$path\u0000$diff")

    fun lines(): List<Line> {
        var a = 0
        var b = 0
        val header = Regex("^@@ -(\\d+)(?:,\\d+)? \\+(\\d+)")
        return diff.lines().map { raw ->
            val sign = raw.firstOrNull() ?: ' '
            val match = if (sign == '@') header.find(raw) else null
            if (match != null) {
                a = match.groupValues[1].toInt()
                b = match.groupValues[2].toInt()
            }
            Line(
                if (sign in " -" && a > 0) a++ else null,
                if (sign in " +" && b > 0) b++ else null,
                sign,
                raw.drop(1),
            )
        }
    }
}

data class Anchor(
    val path: String,
    val number: Int,
    val left: Boolean,
    val quote: String = "",
    val start: Int = 0,
) : Serializable {
    private companion object {
        const val serialVersionUID = -3242260730913541597L
    }
}

internal fun Line.number(left: Boolean) = if (left) old else new

internal fun Patch.commentRange(lines: List<Line>, first: Int, last: Int, left: Boolean): Anchor? {
    val from = minOf(first, last)
    val to = maxOf(first, last)
    val start = lines.getOrNull(from)?.number(left) ?: return null
    val end = lines.getOrNull(to)?.number(left) ?: return null
    val rows = lines.subList(from, to + 1)
    if (rows.any { it.sign == '@' }) return null
    val selected = rows.filter { it.number(left) != null }
    if (selected.size != end - start + 1) return null
    return Anchor(
        if (left) old else path,
        end,
        left,
        selected.joinToString("\n") { it.text },
        if (start == end) 0 else start,
    )
}

data class Discussion(
    val id: String,
    val anchor: Anchor?,
    val notes: List<String>,
    val done: Boolean = false,
    val resolve: Boolean = false,
    val metadata: List<NoteInfo>? = null,
    val githubThread: String? = null,
    val resolvable: Boolean? = null,
    val outdated: Anchor? = null,
) : Serializable {
    private companion object {
        const val serialVersionUID = 8303982023214443921L
    }
}

val Discussion.unresolved
    get() = !done && (resolvable ?: (githubThread != null || resolve || anchor != null))

data class RequestMeta(
    val state: String,
    val draft: Boolean,
    val updated: String,
    val comments: Int?,
    val source: String,
    val target: String,
    val reviewers: List<String>,
    val labels: List<String>,
    val milestone: String,
    val ci: String = "",
) : Serializable

data class Review(
    val title: String,
    val description: String,
    val base: String,
    val start: String,
    val head: String,
    val ci: String,
    val files: List<Patch>,
    val threads: List<Discussion>,
    val actions: List<String>,
    val partial: Boolean = false,
    val author: String? = null,
    val conflicts: Boolean = false,
    val pipeline: Pipeline? = null,
    val meta: RequestMeta? = null,
    val events: List<Discussion>? = null,
    val assignees: List<String>? = null,
) : Serializable {
    private companion object {
        const val serialVersionUID = -2906136310843034864L
    }
}

data class Draft(
    val sha: String,
    val anchor: Anchor? = null,
    val reply: String = "",
    val body: String = "",
    val cursor: Int = 0,
) : Serializable

data class Entry(
    val repo: String,
    val number: Int,
    val title: String,
    val author: String? = null,
    val stats: LineStats? = null,
    val meta: RequestMeta? = null,
) : Serializable {
    private companion object {
        const val serialVersionUID = 1961588530168155539L
    }

    val key
        get() = "$repo#$number"
}

interface Source {
    fun inbox(page: Int, repo: String = ""): List<Entry>

    fun projects(page: Int, query: String): List<String>

    fun read(e: Entry): Review

    fun file(e: Entry, sha: String, path: String): String

    fun siblings(e: Entry, sha: String, path: String): List<String> = emptyList()

    fun send(e: Entry, r: Review, d: Draft, action: String)
}

class Demo(var pushed: Boolean = false) : Source {
    override fun inbox(page: Int, repo: String) =
        if (page == 1)
            listOf(
                Entry("demo/reader", 7, "Rename parser", "lee").let {
                    it.copy(stats = read(it).lineStats())
                }
            )
        else emptyList()

    override fun projects(page: Int, query: String) =
        if (page == 1 && "demo/reader".contains(query, true)) listOf("demo/reader") else emptyList()

    override fun read(e: Entry): Review {
        val name = if (pushed) "ReadNext" else "Read"
        val patch =
            Patch(
                "old.go",
                "reader.go",
                "@@ -1,3 +1,3 @@\n package reader\n-func Load() { Old() }\n+func Load() { $name() } // " +
                    "данные 🌿 ".repeat(6) +
                    "\n-func Old() {}\n+func $name() {}" +
                    "\n@@ -8,4 +8,6 @@\n func run(a A, b B) {\n-    a.Run()\n+    // Проверяем оба обработчика\n+    a.Run()\n+    b.Run()\n }\n ",
            )
        return Review(
            e.title,
            "Unicode · rename",
            "abc",
            "abc",
            if (pushed) "fed" else "def",
            "passed",
            listOf(patch, Patch("README", "README", "@@ -1 +1 @@\n-old\n+new")),
            listOf(
                Discussion(
                    "1",
                    Anchor("reader.go", 2, false),
                    listOf(
                        "Ada · **Ошибка чтения** в `Load()`?\n\n> Что произойдёт при пустом вводе?\n\n- Вернуть ошибку\n- Добавить *тест*",
                        "review-bot · @ada Можно вернуть ошибку вызывающему коду.\n\n````suggestion:-0+0\nfunc Load() error {\n    return $name()\n}\n````",
                    ),
                    resolve = true,
                    metadata =
                        listOf(
                            NoteInfo("ada", "Ada Morgan", false),
                            NoteInfo("review-bot", "Review Assistant", true),
                        ),
                )
            ),
            listOf("Comment", "Approve", "Request changes"),
        )
    }

    override fun file(e: Entry, sha: String, path: String): String {
        val name =
            when (sha) {
                "abc" -> "Old"
                "fed" -> "ReadNext"
                else -> "Read"
            }
        val suffix = if (sha == "abc") "" else " // " + "данные 🌿 ".repeat(6)
        val block =
            if (sha == "abc") "    a.Run()"
            else "    // Проверяем оба обработчика\n    a.Run()\n    b.Run()"
        return "package reader\nfunc Load() { $name() }$suffix\nfunc $name() {}\nfunc (a A) Run() {}\nfunc (b B) Run() {}\ntype A struct{}\ntype B struct{}\nfunc run(a A, b B) {\n$block\n}\n\n"
    }

    override fun send(e: Entry, r: Review, d: Draft, action: String) {
        require(read(e).head == d.sha)
    }
}

data class Position(
    val repo: String,
    val sha: String,
    val path: String,
    val line: Int,
    val offset: Int,
) : Serializable

data class Tag(val name: String, val line: Int, val exact: Boolean = false) : Serializable

fun tags(path: String, lines: List<String>): ArrayList<Tag> {
    val pattern =
        if (path.endsWith(".go"))
            Regex("""^\s*(?:func(?:\s*\([^)]*\))?|type|var|const)\s+([\p{L}_][\p{L}_\d]*)""")
        else Regex("""^\s*(?:[\w*]+\s+)+([\w]+)\s*\([^;]*\)""")
    return ArrayList(
        lines.mapIndexedNotNull { i, s -> pattern.find(s)?.let { Tag(it.groupValues[1], i + 1) } }
    )
}

data class LineStats(val added: Int, val removed: Int) : Serializable

fun Patch.lineStats(): LineStats? {
    if (incomplete || !diff.startsWith("@@")) return null
    var plus = 0
    var minus = 0
    for (row in diff.lineSequence()) when (row.firstOrNull()) {
        '+' -> plus++
        '-' -> minus++
    }
    return LineStats(plus, minus)
}

fun Review.lineStats(): LineStats? {
    if (partial) return null
    val counts = files.map { it.lineStats() ?: return null }
    return LineStats(counts.sumOf { it.added }, counts.sumOf { it.removed })
}

internal fun List<Line>.threadContext(a: Anchor, extra: Int = 0): List<Line> {
    val last = indexOfFirst { it.number(a.left) == a.number }
    if (last < 0) return emptyList()
    val first =
        (last downTo maxOf(0, last - 9 - extra)).takeWhile { this[it].sign != '@' }.lastOrNull()
            ?: return emptyList()
    val start =
        if (a.start > 0)
            indexOfFirst { it.number(a.left) == a.start }.takeIf { it >= first } ?: first
        else last
    var end = last + 1
    while (end < size && end <= last + extra && this[end].sign != '@') end++
    return subList(maxOf(first, start - 4 - extra), end).toList()
}
