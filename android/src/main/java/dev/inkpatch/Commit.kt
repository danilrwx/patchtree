package dev.inkpatch

internal data class Revision(
    val sha: String,
    val parent: String,
    val title: String,
    val author: String = "",
    val date: String = "",
)

// Suppress only entire replacement groups, keeping line numbers and thread
// anchors stable, including in the split renderer.
internal fun ParsedPatch.spacingChanges(): Set<Int> {
    val result = mutableSetOf<Int>()
    var i = 0
    while (i < lines.size) {
        if (lines[i].sign != '-') {
            i++
            continue
        }
        val start = i
        while (i < lines.size && lines[i].sign == '-') i++
        val mid = i
        while (i < lines.size && lines[i].sign == '+') i++
        if (i - mid != mid - start) continue
        if (
            (start until mid).all { n ->
                lines[n].text.filterNot(Char::isWhitespace) ==
                    lines[mid + n - start].text.filterNot(Char::isWhitespace)
            }
        )
            result.addAll(start until i)
    }
    return result
}
