package dev.inkpatch

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal enum class LandscapeMode {
    AUTO,
    NORMAL,
    COMPACT;

    fun compact(width: Int, height: Int, onyx: Boolean): Boolean =
        width > height &&
            when (this) {
                AUTO -> !onyx && height < 600
                NORMAL -> false
                COMPACT -> true
            }
}

internal fun autoHideTabs(smallestWidth: Int, onyx: Boolean) = !onyx && smallestWidth in 1 until 600

// Consume only the distance moved by the tabs. The remaining drag scrolls the
// document, so its first visible line follows the finger without a jump.
internal class ReviewTabScroll : NestedScrollConnection {
    var height = 0
    var hidden by mutableFloatStateOf(0f)
        private set

    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        if (source != NestedScrollSource.UserInput || available.y == 0f) return Offset.Zero
        val before = hidden
        hidden = (hidden - available.y).coerceIn(0f, height.toFloat())
        return Offset(0f, before - hidden)
    }

    override suspend fun onPreFling(available: Velocity): Velocity {
        if (hidden > 0f && hidden < height) {
            val collapse = if (abs(available.y) > height) available.y < 0 else hidden > height / 2f
            settle(collapse)
        }
        return Velocity.Zero
    }

    suspend fun settle(collapse: Boolean) {
        val end = if (collapse) height.toFloat() else 0f
        if (hidden != end)
            animate(hidden, end, animationSpec = tween(110)) { value, _ -> hidden = value }
    }
}

internal fun Modifier.collapsingTabs(tabs: ReviewTabScroll?): Modifier {
    if (tabs == null) return this
    return clipToBounds().layout { measurable, constraints ->
        val child = measurable.measure(constraints)
        tabs.height = child.height
        val y = tabs.hidden.roundToInt().coerceIn(0, child.height)
        layout(child.width, child.height - y) { child.placeRelative(0, -y) }
    }
}

// Page in pixels so wrapped text and discussions taller than the screen remain readable.
internal fun pageStep(height: Int, header: Int, line: Int, overlap: Int): Int {
    val body = (height - header).coerceAtLeast(0)
    val unit = line.coerceAtLeast(1)
    val step = body * ((100 - overlap) / 100f)
    // Align to whole text rows unless rounding would obscure too much context.
    val aligned = (step / unit).roundToInt() * unit
    return if (abs(aligned - step) <= body * 0.05f && aligned > 0) aligned
    else step.roundToInt().coerceAtLeast(1)
}

internal fun CoroutineScope.turnPage(
    list: LazyListState,
    direction: Int,
    lineHeight: Int,
    overlap: Int,
) {
    val info = list.layoutInfo
    if (list.isScrollInProgress || info.visibleItemsInfo.isEmpty()) return
    val header =
        info.visibleItemsInfo
            .firstOrNull {
                it.offset <= info.viewportStartOffset &&
                    (it.key as? String)?.startsWith("header-") == true
            }
            ?.size ?: 0
    val height = info.viewportEndOffset - info.viewportStartOffset
    val distance = pageStep(height, header, lineHeight, overlap)
    launch { list.scrollBy(direction * distance.toFloat()) }
}

internal fun Modifier.pageSwipes(
    enabled: Boolean,
    list: LazyListState,
    scope: CoroutineScope,
    lineHeight: Int,
    overlap: Int,
    tabs: ReviewTabScroll? = null,
): Modifier {
    if (!enabled) return this
    return pointerInput(list, lineHeight, overlap, tabs) {
        var drag = 0f
        detectVerticalDragGestures(
            onDragStart = { drag = 0f },
            onVerticalDrag = { _, amount -> drag += amount },
            onDragEnd = {
                if (abs(drag) >= 24.dp.toPx()) {
                    val forward = drag < 0
                    if (tabs != null && (!forward || list.canScrollForward))
                        scope.launch { tabs.settle(forward) }
                    scope.turnPage(list, if (forward) 1 else -1, lineHeight, overlap)
                }
            },
        )
    }
}
