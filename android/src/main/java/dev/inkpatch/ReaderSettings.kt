package dev.inkpatch

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.*

@Composable
internal fun Reader.Settings() {
    Column(Modifier.verticalScroll(rememberScrollState())) {
        Section("Interface size")
        Tabs(interfaceSizes.map { "$it%" }, interfaceSizes.indexOf(interfaceSize)) {
            interfaceSize = interfaceSizes[it]
            prefs.edit().putInt("interfaceSize", interfaceSize).apply()
        }
        Section("Default theme")
        Tabs(listOf("Light", "System", "OLED"), theme) {
            theme = it
            if (mode == 2) paletteName = ""
            prefs.edit().putInt("theme", it).putString("palette", paletteName).apply()
        }
        Section("Compare revisions")
        Tabs(listOf("Unified", "Side by side"), if (split) 1 else 0) { switchColumns(it == 1) }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Highlight changes within lines", Modifier.weight(1f))
            Switch(
                wordChanges,
                {
                    wordChanges = it
                    prefs.edit().putBoolean("wordChanges", it).apply()
                },
            )
        }
        Section("Files in diff")
        Tabs(listOf("All files", "One at a time"), if (singleFile) 1 else 0) {
            switchFileMode(it == 1)
        }
        Section("Diff appearance")
        Tabs(listOf("Mono", "Grayscale", "Color"), mode) {
            mode = it
            prefs.edit().putInt("mode", it).putInt("syntaxMode", syntaxMode).apply()
        }
        Section("Syntax · Tree-sitter")
        Tabs(listOf("Mono", "Weight", "Color"), syntaxMode) {
            syntaxMode = it
            prefs.edit().putInt("syntaxMode", it).apply()
        }
        if (syntaxMode == 1)
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Italic comments", Modifier.weight(1f))
                Switch(
                    italicComments,
                    {
                        italicComments = it
                        prefs.edit().putBoolean("italicComments", it).apply()
                    },
                )
            }
        FontSettings()
        Section("Tab width · spaces")
        Tabs(tabOptions.map { it.toString() }, tabOptions.indexOf(tabWidth)) {
            tabWidth = tabOptions[it]
            prefs.edit().putInt("tabWidth", tabWidth).apply()
        }
        Text(
            highlightedBlock("go", "func Read() error {\n\t// Reading\n\treturn nil\n}"),
            Modifier.padding(10.dp),
            style = codeTextStyle,
            fontSize = 13.sp,
        )
        LinkRow(
            "Palettes · " + db.palettes.size,
            if (mode != 2) "Selecting a palette enables color mode"
            else paletteName.ifEmpty { "Auto · " + LocalCode.current.palette.name },
        ) {
            go("Palettes")
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Keep screen on", Modifier.weight(1f))
            Switch(
                keepAwake,
                {
                    keepAwake = it
                    prefs.edit().putBoolean("keepAwake", it).apply()
                },
            )
        }
        Section("Landscape mode")
        Tabs(listOf("Auto", "Standard", "Compact"), landscapeMode.ordinal) {
            setLandscape(LandscapeMode.entries[it])
        }
        Text(
            "Compact layout removes side margins. Auto enables it on phones.",
            Modifier.padding(10.dp),
            style = MaterialTheme.typography.bodySmall,
        )
        Section("Reading code")
        Tabs(listOf("Scrolling", "Pages"), if (paged) 1 else 0) { setPaging(it == 1) }
        if (paged) {
            Section("Page overlap")
            Tabs(overlaps.map { "$it%" }, overlaps.indexOf(overlap)) {
                overlap = overlaps[it]
                prefs.edit().putInt("pageOverlap", overlap).apply()
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Collapse viewed files", Modifier.weight(1f))
            Switch(
                foldViewed,
                {
                    foldViewed = it
                    prefs.edit().putBoolean("foldViewed", it).apply()
                },
            )
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Advance to next unviewed file", Modifier.weight(1f))
            Switch(
                autoAdvance,
                {
                    autoAdvance = it
                    prefs.edit().putBoolean("autoAdvance", it).apply()
                },
            )
        }
        Section("Long lines")
        Tabs(listOf("Wrap", "Scrolling"), if (wrap) 0 else 1) {
            if ((it == 0) != wrap) toggleWrap()
        }
        val actual = font()
        Section("Code · $actual sp" + if (size == 0) " · auto" else "")
        Text(
            highlightedBlock("go", "value := Read()"),
            fontFamily = FontFamily.Monospace,
            fontSize = (actual / LocalInterfaceScale.current).sp,
            lineHeight = ((actual + 4) / LocalInterfaceScale.current).sp,
            modifier = Modifier.padding(10.dp),
        )
        Bar {
            listOf(0, 13, 15, actual - 1, actual + 1).forEachIndexed { i, n ->
                Btn(listOf("Auto", "13", "15", "−", "+")[i]) {
                    size = if (n == 0) 0 else n.coerceIn(6, 32)
                    prefs.edit().putInt("size", size).apply()
                }
            }
        }
        Section("Storage")
        Cell("Clear indexes") {
            indexes.clear()
            message = "Indexes cleared"
        }
        Cell("Clear external package sources") {
            indexes.clear(persistent = false)
            db.cache.clear("public-")
            db.cache.clear("archive-")
            message = "Package cache cleared"
        }
        Cell("Clear code and review cache · 256 MB") {
            indexes.clear()
            db.cache.clear()
            message = "Cache cleared"
        }
        if (id != "" && screen == "Aa" && "Overview" in stack) {
            Cell("Clear ${entry.key}") {
                db.cache.clear(key)
                indexes.clear(key)
            }
            Cell("Clear project ${entry.repo}") {
                db.cache.clear(account + hash(entry.repo))
                indexes.clear(account + hash(entry.repo))
            }
        }
    }
}

@Composable
internal fun Reader.font() =
    if (size != 0) size else if (LocalConfiguration.current.screenWidthDp < 600) 13 else 15
