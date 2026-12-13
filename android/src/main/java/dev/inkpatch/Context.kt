package dev.inkpatch

internal data class Expanded(val rows: ParsedPatch, val gaps: Set<Int>, val full: Boolean)

private val coordinates = Regex("""^@@ -(\d+)(?:,(\d+))? \+(\d+)(?:,(\d+))? @@""")

// Header ordinals stay stable when earlier gaps are inserted. A zero-length
// range points at the preceding line, unlike a nonempty unified diff range.
internal fun Patch.expand(raw: String, gaps: Set<Int>, full: Boolean): Expanded {
    val source = raw.removeSuffix("\n").lines()
    val size = if (raw.isEmpty()) 0 else source.size
    val out = ArrayList<Line>()
    var old = 1
    var new = 1
    var ordinal = 0
    fun fill(end: Int) {
        check(end in new..size + 1) { "Контекст не совпадает с диффом" }
        if (full || ordinal in gaps) {
            while (new < end) {
                out.add(Line(old++, new, ' ', source[new - 1]))
                new++
            }
        }
        ordinal++
    }
    for (row in lines()) {
        if (row.sign == '@') {
            val m = coordinates.find("@" + row.text) ?: error("Неверный заголовок диффа")
            fun start(i: Int) = m.groupValues[i].toInt() + if (m.groupValues[i + 1] == "0") 1 else 0
            val a = start(1)
            val b = start(3)
            check(a - old == b - new) { "Неполный дифф" }
            fill(b)
            old = a
            new = b
            if (!full) out.add(row)
        } else {
            if (row.old != null) old++
            if (row.new != null) {
                check(new <= size && source[new - 1] == row.text) { "Файл не совпадает с диффом" }
                new++
            }
            out.add(row)
        }
    }
    fill(size + 1)
    return Expanded(ParsedPatch(out), gaps, full)
}
