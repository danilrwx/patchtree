package dev.inkpatch

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.*

internal enum class Shortcut {
    Description,
    Files,
    Threads,
    Diff,
    Split,
    Unified,
    Search,
    Commits,
    Pipeline,
    Fold,
    Expand,
    Single,
    Wrap,
    Tags,
}

@Composable
internal fun HeaderButton(icon: Shortcut, label: String, click: () -> Unit) {
    IconButton(onClick = click, modifier = Modifier.semantics { contentDescription = label }) {
        Glyph(icon)
    }
}

@Composable
internal fun Glyph(icon: Shortcut) {
    val ink = LocalContentColor.current
    Canvas(Modifier.size(21.dp)) {
        val u = size.width / 24f
        val stroke = 1.8f * u
        fun line(x: Int, y: Int, a: Int, b: Int) =
            drawLine(
                ink,
                Offset(x * u, y * u),
                Offset(a * u, b * u),
                stroke,
                androidx.compose.ui.graphics.StrokeCap.Round,
            )
        when (icon) {
            Shortcut.Description -> {
                line(5, 3, 14, 3)
                line(14, 3, 19, 8)
                line(19, 8, 19, 21)
                line(19, 21, 5, 21)
                line(5, 21, 5, 3)
                line(14, 3, 14, 8)
                line(14, 8, 19, 8)
                line(9, 12, 15, 12)
                line(9, 16, 14, 16)
            }
            Shortcut.Commits -> {
                line(2, 12, 7, 12)
                line(17, 12, 22, 12)
                drawCircle(
                    ink,
                    5 * u,
                    Offset(12 * u, 12 * u),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(stroke),
                )
            }
            Shortcut.Pipeline -> {
                for (x in listOf(5, 19)) drawCircle(
                    ink,
                    3 * u,
                    Offset(x * u, 12 * u),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(stroke),
                )
                line(8, 12, 16, 12)
            }
            Shortcut.Fold,
            Shortcut.Expand -> {
                val y = if (icon == Shortcut.Fold) 9 else 3
                line(7, 12 - y, 12, y)
                line(12, y, 17, 12 - y)
                line(7, 12 + y, 12, 24 - y)
                line(12, 24 - y, 17, 12 + y)
                line(3, 12, 21, 12)
            }
            Shortcut.Single -> {
                line(5, 3, 14, 3)
                line(14, 3, 19, 8)
                line(19, 8, 19, 21)
                line(19, 21, 5, 21)
                line(5, 21, 5, 3)
                line(9, 12, 15, 12)
                line(9, 16, 13, 16)
            }
            Shortcut.Wrap -> {
                line(3, 5, 21, 5)
                line(3, 11, 20, 11)
                line(20, 11, 20, 18)
                line(20, 18, 11, 18)
                line(11, 18, 14, 15)
                line(11, 18, 14, 21)
            }
            Shortcut.Tags -> {
                line(9, 3, 6, 21)
                line(18, 3, 15, 21)
                line(4, 9, 21, 9)
                line(3, 15, 20, 15)
            }
            Shortcut.Files ->
                for (y in listOf(5, 12, 19)) {
                    line(3, y, 5, y)
                    line(9, y, 21, y)
                }
            Shortcut.Threads -> {
                line(3, 4, 21, 4)
                line(21, 4, 21, 17)
                line(21, 17, 11, 17)
                line(11, 17, 6, 21)
                line(6, 21, 6, 17)
                line(6, 17, 3, 17)
                line(3, 17, 3, 4)
                line(7, 9, 17, 9)
                line(7, 13, 13, 13)
            }
            Shortcut.Diff -> {
                line(3, 7, 9, 7)
                line(6, 4, 6, 10)
                line(13, 7, 21, 7)
                line(3, 17, 9, 17)
                line(13, 17, 21, 17)
            }
            Shortcut.Split,
            Shortcut.Unified -> {
                line(2, 4, 22, 4)
                line(22, 4, 22, 20)
                line(22, 20, 2, 20)
                line(2, 20, 2, 4)
                if (icon == Shortcut.Split) line(12, 4, 12, 20) else line(2, 12, 22, 12)
            }
            Shortcut.Search -> {
                drawCircle(
                    ink,
                    7 * u,
                    Offset(10 * u, 10 * u),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(stroke),
                )
                line(15, 15, 21, 21)
            }
        }
    }
}

@Composable
internal fun MenuItems.iconItem(icon: Shortcut, label: String, action: () -> Unit) {
    DropdownMenuItem(
        text = { Text(label) },
        leadingIcon = { Glyph(icon) },
        onClick = {
            close()
            action()
        },
    )
}
