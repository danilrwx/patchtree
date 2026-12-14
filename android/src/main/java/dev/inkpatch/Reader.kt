package dev.inkpatch

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.*
import androidx.core.view.WindowInsetsCompat
import kotlinx.coroutines.*

class Reader(val db: Store, val scope: CoroutineScope) {
    internal val indexes = IndexPool(scope, db.indexes)
    val prefs = db.prefs
    var interfaceSize by
        mutableIntStateOf(prefs.getInt("interfaceSize", 85).takeIf { it in interfaceSizes } ?: 85)
    var keepAwake by mutableStateOf(prefs.getBoolean("keepAwake", true))
    var theme by mutableStateOf(prefs.getInt("theme", 0))
    internal var changedPaths by mutableStateOf(emptySet<String>())
    internal var autoAdvance by mutableStateOf(prefs.getBoolean("autoAdvance", false))
    internal var foldViewed by mutableStateOf(prefs.getBoolean("foldViewed", true))
    internal val onyx = android.os.Build.MANUFACTURER.equals("ONYX", true)
    internal var landscapeMode by
        mutableStateOf(
            LandscapeMode.entries.firstOrNull { it.name == prefs.getString("landscapeMode", null) }
                ?: LandscapeMode.AUTO
        )

    internal fun setLandscape(value: LandscapeMode) {
        landscapeMode = value
        prefs.edit().putString("landscapeMode", value.name).apply()
    }

    internal val overlaps = listOf(20, 25, 30)
    internal var overlap by mutableIntStateOf(prefs.getInt("pageOverlap", 25))
    internal var paged by mutableStateOf(prefs.getBoolean("paged", onyx))

    internal fun setPaging(value: Boolean) {
        paged = value
        prefs.edit().putBoolean("paged", value).apply()
    }

    @Composable
    internal fun pageLineHeight(): Int {
        val sp = font() / LocalInterfaceScale.current
        return with(LocalDensity.current) {
            (sp * 1.43).sp.roundToPx() + if (screen == "File") 2 * 3.dp.roundToPx() else 0
        }
    }

    var wrap by mutableStateOf(prefs.getBoolean("wrap", true))
    internal var singleFile by mutableStateOf(prefs.getBoolean("singleFile", false))
    internal var split by mutableStateOf(prefs.getBoolean("splitDiff", false))
    internal var wordChanges by mutableStateOf(prefs.getBoolean("wordChanges", true))
    internal var filter by mutableStateOf(TreeFilter())
    internal var treeQuery by mutableStateOf("")
    internal var feed by mutableStateOf(DiffLayout(emptyList(), emptySet()))
    internal val foldedSections = mutableStateMapOf<Int, Set<Int>>()
    internal var selectedFile by mutableIntStateOf(-1)

    fun toggleWrap() {
        wrap = !wrap
        prefs.edit().putBoolean("wrap", wrap).apply()
    }

    var mode by mutableStateOf(prefs.getInt("mode", 2))
    internal val tabOptions = listOf(2, 4, 8)
    internal var tabWidth by mutableIntStateOf(prefs.getInt("tabWidth", 4))
    internal var italicComments by mutableStateOf(prefs.getBoolean("italicComments", true))
    internal var syntaxMode by mutableIntStateOf(prefs.getInt("syntaxMode", mode))
    var codeFamily by
        mutableStateOf(
            if (db.codeFont.isFile)
                runCatching { FontFamily(android.graphics.Typeface.createFromFile(db.codeFont)) }
                    .getOrDefault(FontFamily.Monospace)
            else FontFamily.Monospace
        )
    var ligatures by mutableStateOf(prefs.getBoolean("ligatures", false))
    val codeTextStyle by derivedStateOf {
        TextStyle(
            fontFamily = codeFamily,
            fontFeatureSettings = if (ligatures) "liga, calt" else "'liga' 0, 'calt' 0",
        )
    }
    internal var custom by
        mutableStateOf(customPalette(prefs.getString("customTheme", "").orEmpty()))
    internal var paletteName by mutableStateOf(prefs.getString("palette", "").orEmpty())

    internal fun selectPalette(name: String) {
        paletteName = name
        mode = 2
        prefs
            .edit()
            .putString("palette", name)
            .putInt("mode", mode)
            .putInt("syntaxMode", syntaxMode)
            .apply()
        back()
    }

    @Composable
    internal fun codeStyle(): CodeStyle {
        val dark = theme == 2 || theme == 1 && isSystemInDarkTheme()
        return remember(
            mode,
            syntaxMode,
            dark,
            paletteName,
            custom,
            theme,
            tabWidth,
            italicComments,
        ) {
            val p =
                custom?.takeIf { it.name == paletteName && mode == 2 }
                    ?: db.palettes.firstOrNull {
                        it.name == paletteName && (mode == 2 || it.dark == dark)
                    }
                    ?: db.palettes.first { it.name == if (dark) "Github Dark" else "Github Light" }
            val palette =
                if (paletteName.isEmpty() && theme == 2)
                    Palette(p.name, p.colors.toMutableList().apply { set(0, Color.Black) })
                else p
            CodeStyle(
                syntaxMode,
                palette,
                db.syntax,
                if (mode == 2) palette.dark else dark,
                tabWidth,
                italicComments,
            )
        }
    }

    var size by mutableStateOf(prefs.getInt("size", 0))
    var screen by mutableStateOf("patchtree")
    val stack = mutableListOf<String>()
    var id by mutableStateOf("")
    var source: Source = Demo()
    var entries by mutableStateOf(listOf<Entry>())
    internal var inboxScroll = LazyListState()
    internal var projectPage by mutableStateOf(1)
    internal var requestQuery by mutableStateOf("")
    internal var projectQuery by mutableStateOf("")
    internal var catalogJob: Job? = null
    internal var loadingList by mutableStateOf(false)
    internal var listStatus by mutableStateOf("")
    var projects by mutableStateOf(listOf<String>())
    var repo by mutableStateOf("")
    var tab by mutableIntStateOf(0)
    var page by mutableIntStateOf(1)
    var entry by mutableStateOf(Entry("", 0, ""))
    val account
        get() = hash(id)

    val key
        get() = account + hash(entry.repo) + "-${entry.number}-"

    var review by mutableStateOf(Demo().read(Demo().inbox(1).first()))
    var fileIndex by mutableIntStateOf(0)
    var scroll by mutableStateOf(LazyListState())
    var opened by mutableStateOf("")
    var resolved by mutableStateOf(prefs.getBoolean("resolved", false))
    var thread by mutableStateOf<Discussion?>(null)
    internal var remoteDrafts by mutableStateOf(emptyList<ServerDraft>())
    var drafts by mutableStateOf(listOf<Draft>())
    var draftIndex = -1

    fun persistDrafts() {
        db.work.save(key + "draft", ArrayList(drafts))
    }

    fun dropDraft() {
        drafts = drafts.filterIndexed { i, _ -> i != draftIndex }
        draft = null
        draftIndex = -1
        persistDrafts()
    }

    var draft by mutableStateOf<Draft?>(null)
    var editing by mutableStateOf(TextFieldValue())
    var reanchor by mutableStateOf(false)
    var pending by mutableStateOf<Pair<Draft, String>?>(null)
    var message by mutableStateOf("")
    var busy by mutableStateOf(false)
    var seen by mutableStateOf(setOf<String>())
    var updated by mutableStateOf(setOf<String>())
    var symbol by mutableStateOf<Anchor?>(null)
    var word by mutableStateOf("")
    var full by mutableStateOf(listOf<String>())

    internal var diffX = HorizontalPosition()
    internal var fileX = HorizontalPosition()

    internal data class FileVisit(
        val position: Position,
        val lines: List<String>,
        val column: Int,
        val selectedLine: Int,
        val scroll: LazyListState,
        val horizontal: HorizontalPosition,
        val query: String?,
        val name: String,
    )

    internal val visits = mutableListOf<FileVisit>()
    internal var fileScroll by mutableStateOf(LazyListState())
    internal var fileQuery by mutableStateOf<String?>(null)
    internal var fileWord by mutableStateOf("")
    internal var fileSymbol by mutableStateOf<Position?>(null)
    var pos by mutableStateOf(Position("", "", "", 0, 0))
    var location by mutableStateOf("")
    var target by mutableIntStateOf(0)
    var selected by mutableStateOf<Pair<Int, IntRange>?>(null)

    fun go(name: String) {
        stack.add(screen)
        screen = name
    }

    internal var commit by mutableStateOf<Revision?>(null)
    internal var restoreDiff: (() -> Unit)? = null
    internal var revisions by mutableStateOf<List<Revision>?>(null)
    internal var ignoreSpacing by mutableStateOf(false)

    internal var mine by mutableStateOf(false)

    internal var reviewGeneration by mutableIntStateOf(0)
    internal var offlineReview by mutableStateOf(false)

    var reviewAction by mutableStateOf("Comment")

    internal var loginRequest: GitlabLogin? = null

    internal var overviewPosition = ScrollState(0)
    internal var commitPosition = LazyListState()
    internal var threadLimit by mutableIntStateOf(10)
    internal var showAllThreads by mutableStateOf(false)

    internal var reviewSummary = ""

    internal val loadingContext = mutableStateMapOf<Int, Job>()

    internal var showTags by mutableStateOf(false)

    var destinationColumn by mutableIntStateOf(-1)

    fun back() {
        if (busy) return
        if (screen == "Diff" && commit != null) {
            restoreDiff?.invoke()
            screen = "Commits"
            return
        }
        if (screen == "Review requested") {
            if (tab == 0 && repo.isNotEmpty()) {
                showProjects()
                return
            }
            if (tab == 1 && (projectQuery.isNotEmpty() || projectPage > 1)) {
                searchProjects("")
                return
            }
            catalogJob?.cancel()
        }
        if (screen == "Editor" && draft != null) {
            if (editing.text.isBlank()) dropDraft() else save()
        }
        if (screen == "File" && visits.isNotEmpty()) {
            val v = visits.removeAt(visits.lastIndex)
            pos = v.position
            full = v.lines
            destinationColumn = v.column
            target = v.selectedLine
            fileScroll = v.scroll
            fileX = v.horizontal
            fileQuery = v.query
            fileWord = v.name
            location = pos.path + " · " + pos.sha.take(10)
            return
        }
        if (screen == "Files") reanchor = false
        screen = stack.removeLastOrNull() ?: "patchtree"
        if (screen == "patchtree") {
            indexes.clear(account, persistent = false)
            id = ""
        }
        message = ""
    }

    fun <T> task(work: () -> T, done: (T) -> Unit) {
        if (busy) return
        busy = true
        message = ""
        scope.launch {
            try {
                done(withContext(Dispatchers.IO) { work() })
            } catch (e: Exception) {
                message =
                    when (e) {
                        is IllegalStateException -> e.message ?: "Error"
                        is java.io.IOException -> "Check the network and VPN"
                        else -> "Check details and permissions"
                    }
            } finally {
                busy = false
            }
        }
    }

    internal val reviewPage
        get() = screen == "Overview" || screen == "Commits" || screen == "Diff"

    @Composable
    internal fun hiddenBars(): Int {
        return when {
            reviewPage || screen == "File" -> WindowInsetsCompat.Type.systemBars()
            onyx -> WindowInsetsCompat.Type.navigationBars()
            else -> 0
        }
    }
}
