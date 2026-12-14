package dev.inkpatch

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.*
import androidx.compose.ui.unit.*
import kotlinx.coroutines.*

// A wider viewport can clamp the horizontal offset to zero. Retain the last
// user-selected position until the reader scrolls again.
internal class HorizontalPosition(var reveal: Boolean = false) {
    var requested by mutableFloatStateOf(0f)
    var viewport = 0
}

internal fun Modifier.gutterRule(width: Dp, color: Color, columns: Int = 1) = drawBehind {
    val x = width.roundToPx() * columns - 0.5f
    drawLine(color, Offset(x, 0f), Offset(x, size.height), strokeWidth = 1f)
}

@Composable
internal fun Reader.ruleColor() =
    when {
        mode != 2 -> LocalContentColor.current
        MaterialTheme.colorScheme.surface.luminance() < 0.5f -> Color(0xff565d66)
        else -> Color(0xffd0d7de)
    }

// A search jump runs once. Recomposition or scrolling back to the row must not recenter it.
@Composable
internal fun RevealMatch(
    list: LazyListState,
    row: Int,
    position: HorizontalPosition,
    layout: TextLayoutResult?,
    range: IntRange?,
    wrap: Boolean,
) {
    if (!position.reveal || layout == null) return
    LaunchedEffect(list, row, layout, range) {
        val info = list.layoutInfo
        val item = info.visibleItemsInfo.firstOrNull { it.index == row } ?: return@LaunchedEffect
        val header =
            info.visibleItemsInfo
                .firstOrNull {
                    (it.key as? String)?.startsWith("header-") == true && it.offset <= 0
                }
                ?.size ?: 0
        val start = range?.first?.takeIf { it in layout.layoutInput.text.indices }
        val box = start?.let { layout.getBoundingBox(it) }
        if (!wrap && box != null) {
            val end = range.last.coerceIn(start, layout.layoutInput.text.lastIndex)
            position.requested =
                revealX(box.left, layout.getBoundingBox(end).right, position.viewport)
        }
        position.reveal = false
        val top = item.offset + (box?.top ?: 0f)
        list.scrollBy(top - readingAnchor(info.viewportSize.height, header))
    }
}

internal val identifier = Regex("[\\p{L}\\p{N}_]+")

// Keep visible rows aligned. A long line outside the viewport must not enable scrolling.
internal class VisibleWidths(list: LazyListState, val position: HorizontalPosition) {
    val overflow = mutableStateMapOf<Int, Int>()
    val limit by
        derivedStateOf(structuralEqualityPolicy()) {
            list.layoutInfo.visibleItemsInfo.maxOfOrNull {
                maxOf(overflow[it.index] ?: 0, overflow[it.index.inv()] ?: 0)
            } ?: 0
        }
    val offset
        get() = position.requested.coerceAtMost(limit.toFloat())
}

// One gesture handler per viewport. Rows read the offset only during placement.
@Composable
internal fun Modifier.codePan(wrap: Boolean, widths: VisibleWidths): Modifier {
    if (wrap) return this
    val pan = rememberScrollableState { delta ->
        val old = widths.offset
        val next = (old - delta).coerceIn(0f, widths.limit.toFloat())
        widths.position.requested = next
        old - next
    }
    return scrollable(pan, Orientation.Horizontal, enabled = widths.limit > 0)
}

internal fun Modifier.codeScroll(
    wrap: Boolean,
    widths: VisibleWidths,
    index: Int,
    right: Boolean = false,
): Modifier {
    val row = if (right) index.inv() else index
    if (wrap) return this
    return clipToBounds().layout { measurable, constraints ->
        val child =
            measurable.measure(constraints.copy(minWidth = 0, maxWidth = Constraints.Infinity))
        widths.position.viewport = constraints.maxWidth
        val extra = (child.width - constraints.maxWidth).coerceAtLeast(0)
        if (extra != (widths.overflow[row] ?: 0)) widths.overflow[row] = extra
        layout(constraints.maxWidth, child.height) { child.place(-widths.offset.toInt(), 0) }
    }
}

// A horizontal drag may be unconsumed when the entire line fits.
internal suspend fun PointerInputScope.detectCodeTap(onTap: (Offset) -> Unit) {
    awaitEachGesture {
        val down = awaitFirstDown()
        while (true) {
            val change = awaitPointerEvent().changes.singleOrNull() ?: break
            if (
                change.id != down.id ||
                    change.isConsumed ||
                    (change.position - down.position).getDistance() > viewConfiguration.touchSlop
            )
                break
            if (!change.pressed) {
                change.consume()
                onTap(change.position)
                break
            }
        }
    }
}
