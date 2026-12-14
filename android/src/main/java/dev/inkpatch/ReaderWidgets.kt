package dev.inkpatch

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import kotlinx.coroutines.*

@Composable internal fun shortWindow() = LocalConfiguration.current.screenHeightDp < 480

@Composable
internal fun RequestDivider(busy: Boolean) {
    var visible by remember(busy) { mutableStateOf(false) }
    if (busy)
        LaunchedEffect(Unit) {
            delay(220)
            visible = true
        }
    val ink = LocalContentColor.current
    Box(Modifier.fillMaxWidth().height(3.dp), contentAlignment = Alignment.Center) {
        if (visible)
            LinearProgressIndicator(
                modifier =
                    Modifier.fillMaxWidth().height(3.dp).semantics {
                        contentDescription = "Request in progress"
                    },
                color = ink,
                trackColor = ink.copy(alpha = .15f),
            )
        else HorizontalDivider(color = ink)
    }
}

internal val interfaceSizes = listOf(75, 85, 100, 115)
internal val LocalInterfaceScale = compositionLocalOf { 1f }

@Composable
internal fun StatsText(stats: LineStats, mode: Int = 0, modifier: Modifier = Modifier) {
    val ink = LocalContentColor.current
    val dark = LocalCode.current.dark
    val plus = if (mode != 2) ink else if (dark) Color(0xff56d364) else Color(0xff116329)
    val minus = if (mode != 2) ink else if (dark) Color(0xffff7b72) else Color(0xffb4232a)
    Text(
        buildAnnotatedString {
            withStyle(SpanStyle(color = plus)) { append("+${stats.added}") }
            append("  ")
            withStyle(SpanStyle(color = minus)) { append("−${stats.removed}") }
        },
        modifier,
        fontFamily = FontFamily.Monospace,
        fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
    )
}

@Composable
fun Cell(label: String, stats: LineStats? = null, click: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = click).heightIn(min = 48.dp).padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f))
        stats?.let { StatsText(it) }
    }
    HorizontalDivider()
}

@Composable
fun Field(value: String, hint: String, secret: Boolean = false, change: (String) -> Unit) {
    OutlinedTextField(
        value,
        change,
        Modifier.fillMaxWidth(),
        label = { Text(hint) },
        singleLine = true,
        visualTransformation =
            if (secret) PasswordVisualTransformation() else VisualTransformation.None,
    )
}

@Composable
fun Section(title: String) {
    Text(
        title.uppercase(),
        Modifier.padding(start = 10.dp, top = 20.dp, bottom = 10.dp),
        style = MaterialTheme.typography.labelMedium,
        letterSpacing = 1.2.sp,
    )
}

@Composable
fun LinkRow(title: String, subtitle: String, action: () -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .clickable(onClick = action)
            .padding(horizontal = 10.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Text(subtitle, style = MaterialTheme.typography.bodySmall)
        }
        Text("›", fontSize = 24.sp)
    }
    HorizontalDivider()
}

@Composable
fun Tabs(labels: List<String>, active: Int, select: (Int) -> Unit) {
    Row {
        labels.forEachIndexed { i, title ->
            Column(
                Modifier.weight(1f).clickable { select(i) },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(Modifier.heightIn(min = 48.dp), contentAlignment = Alignment.Center) {
                    Text(
                        title,
                        fontSize = 14.sp,
                        fontWeight = if (i == active) FontWeight.Bold else FontWeight.Normal,
                    )
                }
                HorizontalDivider(
                    thickness = if (i == active) 3.dp else 1.dp,
                    color =
                        if (i == active) LocalContentColor.current
                        else MaterialTheme.colorScheme.outline,
                )
            }
        }
    }
}

class MenuItems(val close: () -> Unit) {
    @Composable
    fun item(title: String, action: () -> Unit) {
        DropdownMenuItem(
            text = { Text(title) },
            onClick = {
                close()
                action()
            },
        )
    }
}

@Composable
fun Bar(block: @Composable RowScope.() -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), content = block)
    HorizontalDivider()
}

@Composable
fun Btn(label: String, click: () -> Unit) {
    TextButton(onClick = click) { Text(label) }
}

@Composable
fun Reader.ActionButton(
    label: String,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    enabled: Boolean = true,
    click: () -> Unit,
) {
    val ink = MaterialTheme.colorScheme.onSurface
    val solid = primary && mode == 2
    val fill = if (solid) MaterialTheme.colorScheme.primary else ink
    Button(
        enabled = enabled,
        onClick = click,
        modifier = modifier.heightIn(min = 48.dp),
        shape = RoundedCornerShape(6.dp),
        border = BorderStroke(1.dp, if (enabled) fill else ink.copy(alpha = .45f)),
        colors =
            ButtonDefaults.buttonColors(
                disabledContainerColor = Color.Transparent,
                containerColor = if (solid) fill else Color.Transparent,
                contentColor = if (solid) MaterialTheme.colorScheme.surface else ink,
            ),
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
    ) {
        Text(label, fontWeight = FontWeight.Bold, fontSize = 13.sp, textAlign = TextAlign.Center)
    }
}

@Composable
fun Options(content: @Composable MenuItems.() -> Unit) {
    var show by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { show = true }) { Text("⋮", fontSize = 26.sp) }
        DropdownMenu(expanded = show, onDismissRequest = { show = false }) {
            OverlayBars()
            MenuItems { show = false }.content()
        }
    }
}
