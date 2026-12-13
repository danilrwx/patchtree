// Adapted from patchtree's theme.ts and ThemeGallery.tsx, Copyright 2026 Daniil Antoshin.
// Apache-2.0. Android rendering, grayscale styles and gallery layout for patchtree.
package dev.inkpatch

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.*
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import java.io.File
import kotlin.math.abs
import org.json.JSONArray

private fun Color.brightness() = 0.2126f * red + 0.7152f * green + 0.0722f * blue

internal class Palette(val name: String, val colors: List<Color>) {
    val bg = colors[0]
    val fg =
        if (abs(colors[5].brightness() - bg.brightness()) < 0.38f) {
            if (bg.brightness() > 0.5f) Color(0xff202020) else Color(0xffefefef)
        } else colors[5]
    val dark = bg.brightness() <= 0.5f

    private fun distance(i: Int) = abs(colors[i].brightness() - bg.brightness())

    private fun mix(c: Color, t: Float) = c.copy(alpha = t).compositeOver(bg)

    val header = if (distance(1) in 0.008f..0.15f) colors[1] else mix(fg, 0.06f)
    val border = if (distance(2) in 0.02f..0.35f) colors[2] else mix(fg, 0.18f)
    val muted = if (distance(4) >= 0.25f) colors[4] else mix(fg, 0.65f)
    val comment = if (distance(3) >= 0.35f) colors[3] else mix(fg, 0.75f)

    // Some terminal palettes use nearly identical shades for text and a diff background.
    fun readable(color: Color): Color {
        val backgrounds = listOf(bg, add, del)
        fun enough(c: Color) = backgrounds.all { abs(c.brightness() - it.brightness()) >= 0.29f }
        if (enough(color)) return color
        for (step in 1..5) {
            val mixed = fg.copy(alpha = step * 0.16f).compositeOver(color)
            if (enough(mixed)) return mixed
        }
        return fg
    }

    private val github = name == "Github Light" || name == "Github Dark"
    val add =
        if (github) (if (dark) Color(0xff12261e) else Color(0xffe6ffec))
        else mix(colors[11], if (dark) 0.14f else 0.20f)
    val del =
        if (github) (if (dark) Color(0xff2c171c) else Color(0xffffebe9))
        else mix(colors[8], if (dark) 0.12f else 0.16f)
    val wordAdd =
        if (github && !dark) Color(0xffabf2bc) else mix(colors[11], if (dark) .38f else .30f)
    val wordDel =
        if (github && !dark) Color(0xffffc2bd) else mix(colors[8], if (dark) .38f else .30f)
    val hunk =
        if (github) (if (dark) Color(0xff15263a) else Color(0xffddf4ff))
        else mix(colors[13], if (dark) 0.12f else 0.15f)
    val accent = if (dark && colors.size > 22) colors[22] else colors[13]

    fun scheme(): ColorScheme {
        val base = if (dark) darkColorScheme() else lightColorScheme()
        return base.copy(
            primary = if (abs(accent.brightness() - bg.brightness()) > 0.3f) accent else fg,
            onPrimary = bg,
            background = bg,
            onBackground = fg,
            surface = bg,
            onSurface = fg,
            surfaceVariant = header,
            onSurfaceVariant = muted,
            outline = muted,
            outlineVariant = border,
            surfaceContainer = header,
            surfaceContainerHigh = header,
            surfaceContainerHighest = header,
            surfaceContainerLow = header,
            surfaceContainerLowest = bg,
            surfaceTint = bg,
            secondary = fg,
            onSecondary = bg,
            tertiary = accent,
            onTertiary = bg,
            tertiaryContainer = hunk,
            onTertiaryContainer = fg,
            inverseSurface = fg,
            inverseOnSurface = bg,
            inversePrimary = bg,
            surfaceDim = header,
            surfaceBright = bg,
            primaryContainer = hunk,
            onPrimaryContainer = fg,
            secondaryContainer = hunk,
            onSecondaryContainer = fg,
        )
    }
}

internal fun readPalettes(raw: String) =
    JSONArray(raw).objects().map {
        Palette(
            it.getString("name"),
            it.getString("palette").split(" ").map { hex ->
                Color(hex.toInt(16) or 0xff000000.toInt())
            },
        )
    }

internal class CodeStyle(
    val mode: Int,
    val palette: Palette,
    val binary: File,
    val dark: Boolean,
    val tabWidth: Int = 4,
    private val italicComments: Boolean = true,
) {
    private val spans = mutableMapOf<String, SpanStyle>()

    fun span(name: String): SpanStyle =
        spans.getOrPut(name) {
            val kind =
                when {
                    name.startsWith("variable.other.member") -> "property"
                    name == "string.escape" -> "escape"
                    name.startsWith("text.title") -> "keyword"
                    name == "text.literal" -> "string"
                    else -> name.substringBefore('.')
                }
            val bold =
                kind in
                    setOf(
                        "keyword",
                        "function",
                        "type",
                        "constructor",
                        "tag",
                        "strong",
                        "conditional",
                        "repeat",
                        "exception",
                        "include",
                    )
            val italic = kind in setOf("comment", "em")
            val color =
                when (mode) {
                    0,
                    1 -> Color.Unspecified
                    else ->
                        with(palette) {
                            when (kind) {
                                "keyword",
                                "conditional",
                                "repeat",
                                "exception",
                                "include" -> colors[14]
                                "string",
                                "character" -> colors[11]
                                "comment" -> comment
                                "function",
                                "method",
                                "property",
                                "field" -> colors[13]
                                "type",
                                "constructor",
                                "attribute",
                                "label",
                                "module",
                                "namespace" -> colors[10]
                                "constant",
                                "number",
                                "boolean",
                                "float" -> colors[9]
                                "variable",
                                "tag" -> colors[8]
                                "punctuation" -> muted
                                "embedded" -> colors[15]
                                "escape" -> colors[12]
                                else -> fg
                            }
                        }
                }
            SpanStyle(
                color = if (mode == 2) palette.readable(color) else color,
                fontWeight =
                    when {
                        mode != 1 -> null
                        bold -> FontWeight.Bold
                        kind in setOf("number", "constant", "string", "property", "method") ->
                            FontWeight.Medium
                        else -> null
                    },
                fontStyle =
                    if ((mode == 2 && italic) || (mode == 1 && italicComments && kind == "comment"))
                        FontStyle.Italic
                    else null,
            )
        }
}

internal val LocalCode = staticCompositionLocalOf<CodeStyle> { error("No reader theme") }

@Composable
internal fun Reader.ThemeGallery() {
    var query by remember { mutableStateOf("") }
    var variant by remember { mutableIntStateOf(0) }
    val selected = LocalCode.current.palette
    val schemes =
        remember(query, variant, custom) {
            (listOfNotNull(custom) + db.palettes).filter {
                it.name.contains(query.trim(), true) && (variant == 0 || it.dark == (variant == 2))
            }
        }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) { Field(query, "Поиск тем") { query = it } }
        var yaml by remember { mutableStateOf<String?>(null) }
        Btn("YAML") { yaml = "" }
        yaml?.let { raw ->
            val palette = remember(raw) { customPalette(raw) }
            AlertDialog(
                onDismissRequest = { yaml = null },
                title = { Text("Base16 / Base24") },
                text = {
                    OutlinedTextField(
                        raw,
                        { yaml = it.take(32768) },
                        label = { Text("Вставьте YAML") },
                        maxLines = 10,
                        isError = raw.isNotEmpty() && palette == null,
                    )
                },
                confirmButton = {
                    TextButton(
                        enabled = palette != null,
                        onClick = {
                            prefs.edit().putString("customTheme", raw).apply()
                            custom = palette
                            selectPalette("Моя тема")
                        },
                    ) {
                        Text("Применить")
                    }
                },
                dismissButton = { Btn("Отмена") { yaml = null } },
            )
        }
        Btn("Авто") { selectPalette("") }
    }
    Tabs(listOf("Все", "Светлые", "Тёмные"), variant) { variant = it }
    if (schemes.isEmpty()) Text("Нет подходящих тем", Modifier.padding(16.dp))
    key(query, variant) {
        LazyVerticalGrid(
            GridCells.Adaptive(164.dp),
            contentPadding = PaddingValues(vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(9.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(schemes, key = { it.name }) { p ->
                val active = p.name == selected.name
                val shape = RoundedCornerShape(8.dp)
                Column(
                    Modifier.border(
                            if (active) 2.dp else 1.dp,
                            if (active) LocalContentColor.current
                            else MaterialTheme.colorScheme.outlineVariant,
                            shape,
                        )
                        .background(p.bg, shape)
                        .clickable { selectPalette(p.name) }
                        .padding(vertical = 9.dp)
                ) {
                    Text(
                        (if (active) "✓ " else "") + p.name,
                        Modifier.padding(horizontal = 9.dp),
                        color = p.fg,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        fontSize = 14.sp,
                    )
                    Spacer(Modifier.height(7.dp))
                    for (i in 0..2) {
                        val sample = buildAnnotatedString {
                            if (i == 0) {
                                withStyle(SpanStyle(color = p.colors[14])) { append("func ") }
                                withStyle(SpanStyle(color = p.colors[13])) { append("read") }
                                append("() {")
                            } else {
                                append(if (i == 1) "− " else "+ ")
                                withStyle(SpanStyle(color = p.colors[14])) { append("return ") }
                                withStyle(SpanStyle(color = p.colors[11])) {
                                    append(if (i == 1) "\"old\"" else "\"new\"")
                                }
                            }
                        }
                        Text(
                            sample,
                            Modifier.fillMaxWidth()
                                .background(
                                    when (i) {
                                        1 -> p.del
                                        2 -> p.add
                                        else -> p.bg
                                    }
                                )
                                .padding(horizontal = 9.dp, vertical = 2.dp),
                            color = p.fg,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}
