package dev.inkpatch

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.*

// Only line-number gestures can start a comment. A selection cannot cross
// a file boundary, a hunk header, or the two sides of a split diff.
internal fun Reader.commentGutter(
    modifier: Modifier,
    preview: LazyListState,
    feedLayout: DiffLayout,
    n: Int,
    visual: Int,
    i: Int,
    left: Boolean,
    a: Anchor,
    selection: MutableState<Pair<IntRange, Boolean>?>,
    ink: Color,
): Modifier {
    var range by selection
    val f = feedLayout.parts[n].patch
    val parsed = feedLayout.parsed(n)
    return modifier
        .then(
            if (
                range?.second == left &&
                    feedLayout.row(n, i) in (range?.first ?: IntRange.EMPTY) &&
                    a.number > 0
            )
                Modifier.border(1.dp, ink)
            else Modifier
        )
        .pointerInput(preview, feedLayout, i, left, a.number) {
            if (a.number <= 0) return@pointerInput
            awaitEachGesture {
                val down = awaitFirstDown()
                val origin = feedLayout.row(n, i)
                val rows = preview.layoutInfo.visibleItemsInfo
                val top = rows.firstOrNull { it.index == origin }?.offset ?: return@awaitEachGesture
                down.consume()
                var end = i
                var valid = true
                try {
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.singleOrNull() ?: break
                        if (change.id != down.id || change.isConsumed) break
                        change.consume()
                        val y = top + change.position.y
                        val hit = rows.firstOrNull { y >= it.offset && y < it.offset + it.size }
                        val local = (hit?.index ?: -1) - origin + visual
                        val j =
                            if (
                                hit?.key == "code-$n-$local" && local in 0 until feedLayout.count(n)
                            )
                                feedLayout.sourceAt(n, local, !left)
                            else -1
                        valid =
                            parsed.lines.getOrNull(j)?.number(left) != null &&
                                parsed.sections.none { it in minOf(i, j)..maxOf(i, j) }
                        if (valid && end != j) {
                            end = j
                            val dest = feedLayout.row(n, j)
                            range = (minOf(origin, dest)..maxOf(origin, dest)) to left
                        }
                        if (!change.pressed) {
                            val chosen =
                                if (valid) f.commentRange(parsed.lines, i, end, left) else null
                            if (chosen != null) edit(chosen)
                            else message = "Select lines on the same side of one diff hunk"
                            break
                        }
                    }
                } finally {
                    range = null
                }
            }
        }
}
