// Port of src/diff.ts wordDiff. Work is bounded per visible pair.
package dev.inkpatch

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontWeight

internal data class WordChanges(val removed: List<IntRange>, val added: List<IntRange>)

private val wordToken = Regex("""[\p{L}\p{M}\p{N}_]+|\s+|[^\s\p{L}\p{M}\p{N}_]""")

internal fun wordDiff(before: String, after: String): WordChanges? {
    if (
        before == after ||
            before.isEmpty() ||
            after.isEmpty() ||
            maxOf(before.length, after.length) > 4096
    )
        return null
    val a = wordToken.findAll(before).toList()
    val b = wordToken.findAll(after).toList()
    if (a.size * b.size > 40000 || minOf(a.size, b.size) * 10 < maxOf(a.size, b.size) * 3)
        return null
    val stride = b.size + 1
    val table = ShortArray((a.size + 1) * stride)
    val av = a.map { it.value }
    val bv = b.map { it.value }
    for (i in a.indices.reversed()) for (j in b.indices.reversed()) {
        val k = i * stride + j
        table[k] =
            if (av[i] == bv[j]) (1 + table[k + stride + 1]).toShort()
            else maxOf(table[k + stride], table[k + 1])
    }
    if (table[0] * 10 < maxOf(a.size, b.size) * 3) return null
    var i = 0
    var j = 0
    val removed = mutableListOf<IntRange>()
    val added = mutableListOf<IntRange>()
    fun MutableList<IntRange>.mark(r: IntRange) {
        if (isNotEmpty() && last().last + 1 == r.first) this[lastIndex] = last().first..r.last
        else add(r)
    }
    while (i < a.size || j < b.size) {
        val k = i * stride + j
        when {
            i < a.size && j < b.size && av[i] == bv[j] -> {
                i++
                j++
            }
            j == b.size || (i < a.size && table[k + stride] >= table[k + 1]) ->
                removed.mark(a[i++].range)
            else -> added.mark(b[j++].range)
        }
    }
    return WordChanges(removed, added)
}

internal fun AnnotatedString.Builder.markWords(
    line: CodeLine,
    changes: WordChanges?,
    added: Boolean,
    style: CodeStyle,
    mode: Int,
    offset: Int = 0,
) {
    if (changes == null) return
    val span =
        when (mode) {
            2 -> SpanStyle(background = if (added) style.palette.wordAdd else style.palette.wordDel)
            1 -> SpanStyle(background = if (style.dark) Color(0xff505050) else Color(0xffbcbcbc))
            else -> SpanStyle(fontWeight = FontWeight.Bold)
        }
    for (r in if (added) changes.added else changes.removed) addStyle(
        span,
        offset + line.display(r.first),
        offset + line.display(r.last + 1),
    )
}
