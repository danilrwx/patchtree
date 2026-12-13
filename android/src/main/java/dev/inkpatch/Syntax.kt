package dev.inkpatch

import androidx.compose.runtime.*
import androidx.compose.ui.text.*
import java.io.File
import kotlinx.coroutines.*

internal data class Token(val start: Int, val end: Int, val kind: String)

internal typealias Tokens = Map<Int, List<Token>>

internal fun grammar(path: String): String? {
    val file = path.substringAfterLast('/').lowercase()
    if (file.startsWith("dockerfile")) return "dockerfile"
    return when (val ext = file.substringAfterLast('.')) {
        "js",
        "mjs",
        "cjs",
        "jsx" -> "javascript"
        "ts",
        "tsx",
        "mts",
        "cts" -> "typescript"
        "py",
        "pyi" -> "python"
        "sh",
        "zsh" -> "bash"
        "rb" -> "ruby"
        "rs" -> "rust"
        "cc",
        "hpp",
        "cxx",
        "hh" -> "cpp"
        "h" -> "c"
        "yml" -> "yaml"
        "htm" -> "html"
        "cs" -> "c_sharp"
        "kt",
        "kts" -> "kotlin"
        "tf",
        "tfvars" -> "hcl"
        "md" -> "markdown"
        "hs" -> "haskell"
        "ex",
        "exs" -> "elixir"
        "tpl",
        "tmpl" -> "gotmpl"
        "go",
        "javascript",
        "typescript",
        "python",
        "bash",
        "json",
        "rust",
        "c",
        "css",
        "html",
        "yaml",
        "cpp",
        "java",
        "ruby",
        "php",
        "c_sharp",
        "lua",
        "toml",
        "hcl",
        "zig",
        "elixir",
        "scala",
        "haskell",
        "gotmpl",
        "dockerfile",
        "groovy",
        "kotlin",
        "markdown",
        "dart" -> ext
        else -> null
    }
}

internal fun parseTokens(binary: File, lang: String, lines: List<String>): Tokens {
    if (lines.isEmpty() || lines.sumOf { it.length.toLong() + 1 } > 2097152) return emptyMap()
    val proc =
        ProcessBuilder(binary.absolutePath, lang)
            .redirectError(ProcessBuilder.Redirect.to(File("/dev/null")))
            .start()
    try {
        proc.outputStream.bufferedWriter(Charsets.UTF_16LE).use { out ->
            lines.forEach {
                out.write(it)
                out.newLine()
            }
        }
        val result = mutableMapOf<Int, MutableList<Token>>()
        var count = 0
        proc.inputStream.bufferedReader().useLines { output ->
            for (record in output) {
                val parts = record.split(' ')
                val from = parts[0].toInt()
                val to = parts[2].toInt()
                val kind = parts[4]
                if (from !in lines.indices || to !in from..lines.size || kind.startsWith("_"))
                    continue
                for (i in from..minOf(to, lines.lastIndex)) {
                    val a = if (i == from) parts[1].toInt() else 0
                    val b = if (i == to) parts[3].toInt() else lines[i].length
                    if (a < b && b <= lines[i].length) {
                        if (++count > 100000) return emptyMap()
                        result.getOrPut(i) { mutableListOf() }.add(Token(a, b, kind))
                    }
                }
            }
        }
        check(proc.waitFor() == 0)
        // A generic identifier capture must not override a function or type.
        result.values.forEach { row -> row.sortBy { if (it.kind == "variable") 0 else 1 } }
        return result
    } finally {
        proc.destroy()
    }
}

internal fun parseDiff(binary: File, lang: String, lines: List<Line>): Tokens {
    val result = mutableMapOf<Int, List<Token>>()
    for (old in listOf(false, true)) {
        if (old && lines.none { it.sign == '-' }) continue
        val side =
            lines.map { if (it.sign == ' ' || it.sign == (if (old) '-' else '+')) it.text else "" }
        for ((i, tokens) in parseTokens(binary, lang, side)) {
            if ((lines[i].sign == '-') == old) result[i] = tokens
        }
    }
    return result
}

@OptIn(ExperimentalCoroutinesApi::class)
private val parserThread = Dispatchers.IO.limitedParallelism(1)

@Composable
internal fun syntaxRows(
    path: String,
    lines: List<String>? = null,
    diff: List<Line>? = null,
): Tokens {
    val style = LocalCode.current
    if (style.mode == 0) return emptyMap()
    val lang = grammar(path) ?: return emptyMap()
    val binary = style.binary
    return key(lang, lines, diff) {
        produceState<Tokens>(emptyMap()) {
                if (diff != null) delay(100)
                value =
                    withContext(parserThread) {
                        try {
                            if (!binary.canExecute()) emptyMap()
                            else if (diff != null) parseDiff(binary, lang, diff)
                            else parseTokens(binary, lang, lines.orEmpty())
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            emptyMap()
                        }
                    }
            }
            .value
    }
}

internal fun AnnotatedString.Builder.paint(
    tokens: List<Token>?,
    style: CodeStyle,
    line: CodeLine,
    offset: Int = 0,
) {
    tokens?.forEach { t ->
        if (t.start < 0 || t.end <= t.start || t.end > line.sourceLength) return@forEach
        addStyle(style.span(t.kind), line.display(t.start) + offset, line.display(t.end) + offset)
    }
}

@Composable
internal fun highlightedBlock(path: String, code: String): AnnotatedString {
    val lines = remember(code) { code.lines() }
    val rows = syntaxRows(path, lines)
    val style = LocalCode.current
    return buildAnnotatedString {
        lines.forEachIndexed { i, line ->
            if (i > 0) append('\n')
            val start = length
            val display = CodeLine(line, style.tabWidth)
            append(display.text)
            paint(rows[i], style, display, start)
        }
    }
}

// Source offsets stay in UTF-16 for Compose, selection and navigation.
// Only the displayed string expands tabs, independently of the line number.
internal class CodeLine(source: String, width: Int) {
    val sourceLength = source.length
    private val offsets = if ('\t' in source) IntArray(source.length + 1) else null
    val text =
        if (offsets == null) source
        else
            buildString {
                var column = 0
                source.forEachIndexed { index, c ->
                    offsets[index] = length
                    if (c == '\t') {
                        val n = width - column % width
                        repeat(n) { append(' ') }
                        column += n
                    } else {
                        append(c)
                        if (!c.isLowSurrogate()) column++
                    }
                }
                offsets[source.length] = length
            }

    fun display(index: Int) = offsets?.get(index) ?: index

    fun original(index: Int): Int {
        val found = offsets?.binarySearch(index) ?: return index
        return if (found >= 0) found else -found - 2
    }
}
