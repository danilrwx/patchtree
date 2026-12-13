package dev.inkpatch

import android.graphics.Typeface
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import java.io.File

// Base16 and Base24 use the same base00..base0F keys, optionally nested under palette.
internal fun yamlColors(text: String): List<String> {
    val re =
        Regex(
            """(?im)^\s*["']?base([0-9a-f]{2})["']?\s*:\s*["']?#?([0-9a-f]{6})["']?\s*(?:#.*)?$"""
        )
    val values = re.findAll(text).associate { it.groupValues[1].toInt(16) to it.groupValues[2] }
    val count = if ((16..23).all { it in values }) 24 else 16
    return List(count) { values[it] ?: error("Нужны цвета base00–base0F") }
}

internal fun customPalette(raw: String): Palette? =
    runCatching {
            Palette(
                "Моя тема",
                yamlColors(raw).map {
                    androidx.compose.ui.graphics.Color(it.toInt(16) or 0xff000000.toInt())
                },
            )
        }
        .getOrNull()

@Composable
internal fun Reader.FontSettings() {
    val ctx = LocalContext.current
    val chooser =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null)
                task({
                    val tmp = File.createTempFile("code", ".font", ctx.cacheDir)
                    try {
                        ctx.contentResolver.openInputStream(uri)!!.use { input ->
                            tmp.outputStream().use { out ->
                                val buf = ByteArray(8192)
                                var size = 0
                                while (true) {
                                    val n = input.read(buf)
                                    if (n < 0) break
                                    size += n
                                    check(size <= 24 * 1024 * 1024) { "Шрифт больше 24 МБ" }
                                    out.write(buf, 0, n)
                                }
                            }
                        }
                        val face = Typeface.createFromFile(tmp)
                        val paint =
                            android.graphics.Paint().apply {
                                typeface = face
                                textSize = 32f
                            }
                        check(paint.measureText("i") == paint.measureText("W")) {
                            "Выберите моноширинный шрифт"
                        }
                        check(tmp.renameTo(db.codeFont))
                        FontFamily(face)
                    } finally {
                        tmp.delete()
                    }
                }) {
                    codeFamily = it
                }
        }
    Section("Шрифт кода")
    Bar {
        Btn("Выбрать TTF / OTF") { chooser.launch(arrayOf("*/*")) }
        if (codeFamily != FontFamily.Monospace)
            Btn("Системный") {
                db.codeFont.delete()
                codeFamily = FontFamily.Monospace
            }
    }
    Row(Modifier.fillMaxWidth().padding(10.dp)) {
        Text("Лигатуры", Modifier.weight(1f))
        Switch(
            ligatures,
            {
                ligatures = it
                prefs.edit().putBoolean("ligatures", it).apply()
            },
        )
    }
}
