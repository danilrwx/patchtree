package dev.inkpatch

import java.io.File
import java.io.Serializable
import org.json.JSONObject

data class Destination(val path: String, val line: Int, val column: Int, val exact: Boolean) :
    Serializable

data class Usage(val row: Int, val start: Int, val end: Int, val target: Destination) :
    Serializable

fun resolvePoint(
    point: Position,
    line: String,
    name: String,
    refs: List<Usage>,
): List<Destination> {
    if (!line.startsWith(name, point.offset)) return emptyList()
    val start = line.substring(0, point.offset).toByteArray().size
    val end = start + name.toByteArray().size
    return refs
        .filter { it.row == point.line && it.start == start && it.end == end }
        .map { it.target }
        .distinct()
}

fun checkGo(
    binary: File,
    path: String,
    sources: Map<String, String>,
    imports: Map<String, String>,
): ArrayList<Usage> {
    val input =
        JSONObject()
            .put("path", path)
            .put("sources", JSONObject(sources))
            .put("imports", JSONObject(imports))
            .toString()
            .toByteArray()
    val raw = runGo(binary, input)
    if (raw.trim() == "null") return arrayListOf()
    return parseUsages(JSONObject(raw))
}

internal fun runGo(binary: File, data: ByteArray, vararg args: String): String {
    val process =
        ProcessBuilder(binary.absolutePath, *args)
            .redirectError(ProcessBuilder.Redirect.to(File("/dev/null")))
            .start()
    try {
        process.outputStream.use { it.write(data) }
        val raw = process.inputStream.bufferedReader().use { it.readText() }
        check(process.waitFor() == 0) { "Не удалось выполнить анализ Go" }
        return raw
    } finally {
        process.destroy()
    }
}

internal fun parseUsages(rows: JSONObject): ArrayList<Usage> {
    val result = arrayListOf<Usage>()
    for (line in rows.keys()) {
        for (span in rows.getJSONObject(line).getJSONArray("spans").objects()) {
            for (target in span.getJSONArray("targets").objects()) {
                result.add(
                    Usage(
                        line.toInt(),
                        span.getInt("start"),
                        span.getInt("end"),
                        Destination(
                            target.getString("path"),
                            target.getInt("line"),
                            target.getInt("column"),
                            true,
                        ),
                    )
                )
            }
        }
    }
    return result
}
