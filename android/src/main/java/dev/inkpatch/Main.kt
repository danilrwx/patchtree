package dev.inkpatch

import android.os.Bundle
import androidx.activity.*
import androidx.activity.compose.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import java.net.URI
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

@Composable private fun shortWindow() = LocalConfiguration.current.screenHeightDp < 480

// A wider viewport can clamp the horizontal offset to zero. Retain the last
// user-selected position until the reader scrolls again.
private class HorizontalPosition(var reveal: Boolean = false) {
    var requested by mutableFloatStateOf(0f)
    var viewport = 0
}

private fun Modifier.gutterRule(width: Dp, color: Color, columns: Int = 1) = drawBehind {
    val x = width.roundToPx() * columns - 0.5f
    drawLine(color, Offset(x, 0f), Offset(x, size.height), strokeWidth = 1f)
}

@Composable
private fun Reader.ruleColor() =
    when {
        mode != 2 -> LocalContentColor.current
        MaterialTheme.colorScheme.surface.luminance() < 0.5f -> Color(0xff565d66)
        else -> Color(0xffd0d7de)
    }

// A search jump runs once. Recomposition or scrolling back to the row must not recenter it.
@Composable
private fun RevealMatch(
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

private val identifier = Regex("[\\p{L}\\p{N}_]+")

@Composable
private fun RequestDivider(busy: Boolean) {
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
                        contentDescription = "Выполняется запрос"
                    },
                color = ink,
                trackColor = ink.copy(alpha = .15f),
            )
        else HorizontalDivider(color = ink)
    }
}

private val interfaceSizes = listOf(75, 85, 100, 115)
internal val LocalInterfaceScale = compositionLocalOf { 1f }

class Main : ComponentActivity() {
    private var callback by mutableStateOf<android.net.Uri?>(null)

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        callback = intent.data
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        enableEdgeToEdge()
        val store = Store(this)
        setContent {
            val scope = rememberCoroutineScope()
            val ui = remember { Reader(store, scope).apply { openHome() } }
            LaunchedEffect(callback) {
                callback?.let { ui.completeGitlab(it) }
                callback = null
            }
            val system = LocalDensity.current
            val scale = ui.interfaceSize / 100f
            val density =
                remember(system, scale) { Density(system.density * scale, system.fontScale) }
            CompositionLocalProvider(
                LocalDensity provides density,
                LocalInterfaceScale provides scale,
                LocalCode provides ui.codeStyle(),
                LocalHiddenBars provides ui.hiddenBars(),
            ) {
                ui.App()
            }
        }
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
private fun StatsText(stats: LineStats, mode: Int = 0, modifier: Modifier = Modifier) {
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

class Reader(val db: Store, val scope: CoroutineScope) {
    private val indexes = IndexPool(scope, db.indexes)
    val prefs = db.prefs
    var interfaceSize by
        mutableIntStateOf(prefs.getInt("interfaceSize", 85).takeIf { it in interfaceSizes } ?: 85)
    var keepAwake by mutableStateOf(prefs.getBoolean("keepAwake", true))
    var theme by mutableStateOf(prefs.getInt("theme", 0))
    private var changedPaths by mutableStateOf(emptySet<String>())
    private var autoAdvance by mutableStateOf(prefs.getBoolean("autoAdvance", false))
    private var foldViewed by mutableStateOf(prefs.getBoolean("foldViewed", true))
    private val onyx = android.os.Build.MANUFACTURER.equals("ONYX", true)
    private var landscapeMode by
        mutableStateOf(
            LandscapeMode.entries.firstOrNull { it.name == prefs.getString("landscapeMode", null) }
                ?: LandscapeMode.AUTO
        )

    private fun setLandscape(value: LandscapeMode) {
        landscapeMode = value
        prefs.edit().putString("landscapeMode", value.name).apply()
    }

    private val overlaps = listOf(20, 25, 30)
    private var overlap by mutableIntStateOf(prefs.getInt("pageOverlap", 25))
    private var paged by mutableStateOf(prefs.getBoolean("paged", onyx))

    private fun setPaging(value: Boolean) {
        paged = value
        prefs.edit().putBoolean("paged", value).apply()
    }

    @Composable
    private fun pageLineHeight(): Int {
        val sp = font() / LocalInterfaceScale.current
        return with(LocalDensity.current) {
            (sp * 1.43).sp.roundToPx() + if (screen == "Файл") 2 * 3.dp.roundToPx() else 0
        }
    }

    var wrap by mutableStateOf(prefs.getBoolean("wrap", true))
    private var singleFile by mutableStateOf(prefs.getBoolean("singleFile", false))
    private var split by mutableStateOf(prefs.getBoolean("splitDiff", false))
    private var wordChanges by mutableStateOf(prefs.getBoolean("wordChanges", true))
    private var filter by mutableStateOf(TreeFilter())
    private var treeQuery by mutableStateOf("")
    private var feed by mutableStateOf(DiffLayout(emptyList(), emptySet()))
    private val foldedSections = mutableStateMapOf<Int, Set<Int>>()
    private var selectedFile by mutableIntStateOf(-1)

    fun toggleWrap() {
        wrap = !wrap
        prefs.edit().putBoolean("wrap", wrap).apply()
    }

    var mode by mutableStateOf(prefs.getInt("mode", 2))
    private val tabOptions = listOf(2, 4, 8)
    private var tabWidth by mutableIntStateOf(prefs.getInt("tabWidth", 4))
    private var italicComments by mutableStateOf(prefs.getBoolean("italicComments", true))
    private var syntaxMode by mutableIntStateOf(prefs.getInt("syntaxMode", mode))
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
    private var paletteName by mutableStateOf(prefs.getString("palette", "").orEmpty())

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
    private var inboxScroll = LazyListState()
    private var projectPage by mutableStateOf(1)
    private var requestQuery by mutableStateOf("")
    private var projectQuery by mutableStateOf("")
    private var catalogJob: Job? = null
    private var loadingList by mutableStateOf(false)
    private var listStatus by mutableStateOf("")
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

    private var diffX = HorizontalPosition()
    private var fileX = HorizontalPosition()

    private data class FileVisit(
        val position: Position,
        val lines: List<String>,
        val column: Int,
        val selectedLine: Int,
        val scroll: LazyListState,
        val horizontal: HorizontalPosition,
        val query: String?,
        val name: String,
    )

    private val visits = mutableListOf<FileVisit>()
    private var fileScroll by mutableStateOf(LazyListState())
    private var fileQuery by mutableStateOf<String?>(null)
    private var fileWord by mutableStateOf("")
    private var fileSymbol by mutableStateOf<Position?>(null)
    var pos by mutableStateOf(Position("", "", "", 0, 0))
    var location by mutableStateOf("")
    var target by mutableIntStateOf(0)
    var selected by mutableStateOf<Pair<Int, IntRange>?>(null)

    fun go(name: String) {
        stack.add(screen)
        screen = name
    }

    private var commit by mutableStateOf<Revision?>(null)
    private var restoreDiff: (() -> Unit)? = null
    private var revisions by mutableStateOf<List<Revision>?>(null)
    private var ignoreSpacing by mutableStateOf(false)

    private fun chooseCommit(rev: Revision) {
        val api = source as Api
        val e = entry
        task({
            val files = api.commitFiles(e, rev)
            check(files.isNotEmpty()) { "В коммите нет изменений" }
            files to files.map { DiffPart(it) }
        }) { (files, parts) ->
            val oldReview = review
            val oldFeed = feed
            val oldScroll = scroll
            val oldIndex = fileIndex
            val oldX = diffX
            fun reset() {
                loadingContext.values.toList().forEach { it.cancel() }
                loadingContext.clear()
                selected = null
                selectedFile = -1
                foldedSections.clear()
            }
            restoreDiff = {
                reset()
                review = oldReview
                fileIndex = oldIndex
                val next = oldFeed.columns(split).showing(if (singleFile) oldIndex else null)
                feed = next
                scroll =
                    LazyListState(
                        oldFeed.remap(oldScroll.firstVisibleItemIndex, next),
                        oldScroll.firstVisibleItemScrollOffset,
                    )
                diffX = oldX
                commit = null
                restoreDiff = null
            }
            reset()
            screen = "Дифф"
            commit = rev
            review =
                review.copy(
                    head = rev.sha,
                    base = rev.parent,
                    files = files,
                    threads = emptyList(),
                    actions = emptyList(),
                )
            feed =
                DiffLayout(parts, emptySet(), split = split)
                    .withViewed(emptySet())
                    .showing(if (singleFile) 0 else null)
            fileIndex = 0
            scroll = LazyListState()
            diffX = HorizontalPosition()
        }
    }

    fun back() {
        if (busy) return
        if (screen == "Дифф" && commit != null) {
            restoreDiff?.invoke()
            screen = "Коммиты"
            return
        }
        if (screen == "На ревью у меня") {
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
        if (screen == "Редактор" && draft != null) {
            if (editing.text.isBlank()) dropDraft() else save()
        }
        if (screen == "Файл" && visits.isNotEmpty()) {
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
        if (screen == "Файлы") reanchor = false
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
                        is IllegalStateException -> e.message ?: "Ошибка"
                        is java.io.IOException -> "Проверьте сеть и VPN"
                        else -> "Проверьте данные и доступ"
                    }
            } finally {
                busy = false
            }
        }
    }

    private var mine by mutableStateOf(false)

    private fun loadList(force: Boolean = false, debounce: Boolean = false) {
        catalogJob?.cancel()
        val adapter = source
        val selected = repo
        val p = page
        val catalog = tab == 1
        val term = projectQuery.trim()
        val search = requestQuery.trim()
        val index = projectPage
        val authored = mine && selected.isEmpty()
        val prefix = account
        listStatus = ""
        loadingList = true
        catalogJob =
            scope.launch {
                var displayed = false
                try {
                    if (debounce) delay(350)
                    if (catalog)
                        db.cache.catalog(
                            prefix + "-stars-$index-" + hash(term),
                            String::class.java,
                            force,
                            { withContext(Dispatchers.IO) { adapter.projects(index, term) } },
                        ) {
                            projects = it
                            displayed = true
                        }
                    else
                        db.cache.catalog(
                            prefix +
                                hash(if (search.isEmpty()) selected else selected + "?" + search) +
                                (if (authored) "-mine-$p" else "-inbox-stats-$p"),
                            Entry::class.java,
                            force,
                            {
                                val fresh =
                                    withContext(Dispatchers.IO) {
                                        if (adapter is Api && (authored || search.isNotEmpty()))
                                            adapter.requests(p, selected, authored, search)
                                        else adapter.inbox(p, selected)
                                    }
                                entries = fresh
                                displayed = true
                                if (adapter is Api)
                                    withContext(Dispatchers.IO) { adapter.withStats(fresh) }
                                else fresh
                            },
                        ) {
                            entries = it
                            displayed = true
                        }
                    listStatus = ""
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    listStatus =
                        if (displayed) "Не удалось обновить · данные из кэша"
                        else (e as? IllegalStateException)?.message ?: "Не удалось загрузить список"
                } finally {
                    if (isActive) loadingList = false
                }
            }
    }

    private fun searchProjects(query: String, index: Int = 1) {
        projectQuery = query
        projectPage = index
        projects = emptyList()
        loadList(debounce = query.isNotBlank() && index == 1)
    }

    private fun showProjects() {
        requestQuery = ""
        tab = 1
        repo = ""
        loadList()
    }

    private fun list(p: Int = 1, selected: String = "", query: String = "") {
        requestQuery = if (selected.isBlank()) "" else query
        inboxScroll = LazyListState()
        tab = 0
        repo = selected
        page = p
        entries = emptyList()
        loadList(debounce = requestQuery.isNotBlank())
    }

    fun openHome() {
        val name = homeAccount(prefs.all.keys, prefs.getString("lastAccount", null))
        if (name != null) choose(name, db.api(name))
        else {
            catalogJob?.cancel()
            if (id.isNotEmpty()) indexes.clear(account, persistent = false)
            id = ""
            stack.clear()
            screen = "patchtree"
        }
    }

    fun choose(name: String, adapter: Source) {
        if (id.isNotEmpty() && id != name) indexes.clear(account, persistent = false)
        if (name != "Demo") prefs.edit().putString("lastAccount", name).apply()
        stack.clear()
        message = ""

        id = name
        mine = false
        tab = 0
        page = 1
        source = adapter
        projects = emptyList()
        projectPage = 1
        projectQuery = ""
        entries = emptyList()
        repo = ""
        screen = "На ревью у меня"
        list()
    }

    @Suppress("UNCHECKED_CAST")
    fun recent() = (db.work.load(account + "recent") as? List<Entry>).orEmpty()

    internal var offlineReview by mutableStateOf(false)

    fun read(e: Entry, refresh: Boolean = false, offline: Boolean = false) {
        val k = account + hash(e.repo) + "-${e.number}-"
        task({
            val snapshot = db.cache.reviewSnapshot(k, offline, refresh) { source.read(e) }
            val parts = snapshot.first.files.map(::DiffPart)
            val layout = DiffLayout(parts, emptySet(), split = split)
            val stats =
                if (snapshot.first.partial || parts.any { it.stats == null }) null
                else LineStats(parts.sumOf { it.stats!!.added }, parts.sumOf { it.stats!!.removed })
            val previousPaths =
                prefs.getStringSet(k + "markedPaths", null)
                    ?: run {
                        val marks = prefs.getStringSet(k, null).orEmpty()
                        if (marks.isEmpty()) emptySet()
                        else
                            snapshot.second
                                ?.files
                                .orEmpty()
                                .filter { it.fingerprint in marks }
                                .map { it.path }
                                .toSet()
                    }
            Triple(snapshot, layout, stats to previousPaths)
        }) { (snapshot, layout, progress) ->
            val (stats, previously) = progress
            val (r, old, local) = snapshot
            offlineReview = local
            if (!refresh) {
                filter = TreeFilter()
                treeQuery = ""
            }
            if (!refresh || review.head != r.head) reviewSummary = ""
            entry =
                e.copy(
                    title = r.title,
                    author = r.author ?: e.author,
                    stats = stats ?: e.stats,
                    meta = r.meta ?: e.meta,
                )
            db.work.save(
                account + "recent",
                ArrayList((listOf(entry) + recent()).distinctBy { it.key }.take(100)),
            )
            updated =
                r.files
                    .filter { f -> old != null && old.files.none { it == f } }
                    .map { it.path }
                    .toSet()
            review =
                if (source is Demo) r
                else if (prefs.getBoolean("write:" + account, false)) {
                    // Older GitLab snapshots tied resolution to merge permissions.
                    if (
                        (source as? Api)?.gh == false &&
                            r.threads.any { it.resolvable == true && !it.resolve }
                    )
                        r.copy(
                            threads =
                                r.threads.map {
                                    if (it.resolvable == true) it.copy(resolve = true) else it
                                }
                        )
                    else r
                } else
                    r.copy(
                        actions = emptyList(),
                        threads = r.threads.map { it.copy(resolve = false) },
                    )
            seen =
                prefs
                    .getStringSet(key, null)
                    .orEmpty()
                    .intersect(
                        layout.parts
                            .filterNot { it.patch.incomplete }
                            .map { it.fingerprint }
                            .toSet()
                    )
            changedPaths =
                layout.parts
                    .filter { it.patch.path in previously && it.fingerprint !in seen }
                    .map { it.patch.path }
                    .toSet()
            saveProgress(layout)
            drafts =
                when (val value = db.work.load(key + "draft")) {
                    is Draft -> listOf(value)
                    is List<*> -> value.filterIsInstance<Draft>()
                    else -> emptyList()
                }
            remoteDrafts = emptyList()
            draft = null
            draftIndex = -1
            opened = ""
            feed =
                layout
                    .withViewed(seen, foldViewed)
                    .showing(if (singleFile && layout.parts.isNotEmpty()) 0 else null)
            loadingContext.values.toList().forEach { it.cancel() }
            loadingContext.clear()
            foldedSections.clear()
            selectedFile = -1
            fileIndex = 0
            diffX = HorizontalPosition()
            scroll = LazyListState()
            selected = null
            reanchor = false
            revisions = null
            if (!refresh) {
                overviewPosition = ScrollState(0)
                commitPosition = LazyListState()
                showAllThreads = false
                threadLimit = 10
                go("Обзор")
            }
            if (local) message = "Локальная копия"
        }
    }

    fun save() {
        draft = draft?.copy(body = editing.text, cursor = editing.selection.end)
        draft?.let { d ->
            if (draftIndex == -1) {
                draftIndex = drafts.size
                drafts = drafts + d
            } else drafts = drafts.toMutableList().apply { set(draftIndex, d) }
            persistDrafts()
        }
    }

    var reviewAction by mutableStateOf("Comment")

    fun edit(
        a: Anchor? = null,
        reply: String = "",
        existing: Boolean = false,
        action: String = "Comment",
    ) {
        if (commit != null) {
            message = "Комментарии доступны в общем диффе"
            return
        }
        reviewAction = action
        if (reanchor && reply.isNotEmpty()) {
            message = "Выберите номер строки"
            return
        }
        if (!existing && !reanchor) {
            draftIndex =
                drafts.indexOfFirst { it.sha == review.head && it.anchor == a && it.reply == reply }
            draft = drafts.getOrNull(draftIndex)
        }
        val d =
            if (reanchor) draft!!.copy(sha = review.head, anchor = a, reply = "")
            else draft ?: Draft(review.head, a, reply)
        reanchor = false
        draft = d
        editing = TextFieldValue(d.body, TextRange(d.cursor))
        save()
        go("Редактор")
    }

    private fun switchColumns(enabled: Boolean) {
        if (enabled == split) return
        split = enabled
        prefs.edit().putBoolean("splitDiff", enabled).apply()
        if (feed.parts.isEmpty()) return
        val next = feed.columns(enabled)
        scroll =
            LazyListState(
                feed.remap(scroll.firstVisibleItemIndex, next),
                scroll.firstVisibleItemScrollOffset,
            )
        diffX = HorizontalPosition()
        feed = next
    }

    private fun switchFileMode(enabled: Boolean) {
        singleFile = enabled
        prefs.edit().putBoolean("singleFile", enabled).apply()
        if (feed.parts.isEmpty()) return
        val first = scroll.firstVisibleItemIndex
        fileIndex = feed.fileAt(first)
        val next = feed.showing(if (enabled) fileIndex else null)
        scroll = LazyListState(feed.remap(first, next), scroll.firstVisibleItemScrollOffset)
        feed = next
    }

    fun jump(i: Int, line: Int = -1, match: IntRange? = null) {
        if (singleFile) feed = feed.showing(i)
        if (i in feed.closed) feed = feed.toggle(i)
        foldedSections.remove(i)
        fileIndex = i
        selectedFile = i
        selected = match?.let { line to it }
        diffX = HorizontalPosition(reveal = line >= 0)
        scroll = LazyListState(if (line < 0) feed.starts[i] else feed.row(i, line))
        if (screen == "Файлы" && stack.lastOrNull() == "Дифф") {
            stack.removeAt(stack.lastIndex)
            screen = "Дифф"
        } else if (screen != "Дифф") go("Дифф")
    }

    fun send() {
        val (d, action) = pending!!
        pending = null
        val lock = key + "pending"
        prefs.edit().putBoolean(lock, true).commit()
        task({ source.send(entry, review, d, action) }) {
            prefs.edit().remove(lock).apply()
            if (screen == "Обзор" && action in listOf("Comment", "Add to review") && d in drafts) {
                drafts = drafts - d
                persistDrafts()
            }
            if (screen == "Редактор") {
                dropDraft()
                screen = stack.removeAt(stack.lastIndex)
            }
            while (screen != "Обзор" && stack.isNotEmpty()) screen = stack.removeAt(stack.lastIndex)
            busy = false
            read(entry, true)
        }
    }

    private val reviewPage
        get() = screen == "Обзор" || screen == "Коммиты" || screen == "Дифф"

    @Composable
    internal fun hiddenBars(): Int {
        return when {
            reviewPage || screen == "Файл" -> WindowInsetsCompat.Type.systemBars()
            onyx -> WindowInsetsCompat.Type.navigationBars()
            else -> 0
        }
    }

    @Composable
    fun App() {
        val dark = LocalCode.current.dark
        val view = androidx.compose.ui.platform.LocalView.current
        DisposableEffect(view, keepAwake) {
            val before = view.keepScreenOn
            view.keepScreenOn = keepAwake
            onDispose { view.keepScreenOn = before }
        }
        DisposableEffect(view, dark) {
            val window = (view.context as ComponentActivity).window
            val bars = androidx.core.view.WindowCompat.getInsetsController(window, view)
            bars.isAppearanceLightStatusBars = !dark
            bars.isAppearanceLightNavigationBars = !dark
            onDispose {}
        }
        MaterialTheme(
            colorScheme =
                if (mode == 2) LocalCode.current.palette.scheme()
                else if (dark)
                    darkColorScheme(
                        primary = Color.White,
                        onPrimary = Color.Black,
                        background = Color.Black,
                        surface = Color.Black,
                        onSurface = Color.White,
                    )
                else
                    lightColorScheme(
                        primary = Color.Black,
                        onPrimary = Color.White,
                        background = Color.White,
                        surface = Color.White,
                        onSurface = Color.Black,
                    )
        ) {
            val inbox = screen == "На ревью у меня"
            val nestedInbox =
                inbox &&
                    (repo.isNotEmpty() ||
                        (tab == 1 && (projectQuery.isNotEmpty() || projectPage > 1)))
            BackHandler(stack.isNotEmpty() || nestedInbox) { back() }
            Surface(Modifier.fillMaxSize()) {
                val reading = screen == "Дифф" || screen == "Файл"
                val hidden = LocalHiddenBars.current
                val config = LocalConfiguration.current
                val compactReader =
                    landscapeMode.compact(config.screenWidthDp, config.screenHeightDp, onyx)
                val bars =
                    remember(view) {
                        WindowCompat.getInsetsController(
                            (view.context as ComponentActivity).window,
                            view,
                        )
                    }
                ApplyBars(bars, hidden)
                val mobileTabs =
                    if (
                        reviewPage &&
                            commit == null &&
                            autoHideTabs(config.smallestScreenWidthDp, onyx)
                    )
                        remember(screen, key, config.orientation) { ReviewTabScroll() }
                    else null
                val camera =
                    if ((reviewPage || reading) && autoHideTabs(config.smallestScreenWidthDp, onyx))
                        cameraSpace()
                    else null
                val safeInsets =
                    if (camera == null) WindowInsets.safeDrawing
                    else
                        WindowInsets.safeDrawing.only(
                            WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom
                        )
                Row(Modifier.fillMaxSize().imePadding()) {
                    Column(
                        Modifier.weight(1f)
                            .fillMaxHeight()
                            .windowInsetsPadding(safeInsets)
                            .then(
                                if (mobileTabs != null) Modifier.nestedScroll(mobileTabs)
                                else Modifier
                            )
                            .padding(
                                horizontal =
                                    if (compactReader && (reading || reviewPage)) 0.dp else 8.dp
                            )
                    ) {
                        val identity =
                            id.replace("https://", "") +
                                if ("Обзор" in stack) " · " + entry.key else ""
                        if (screen == "Дифф") DiffTools(camera)
                        else if (!reading) {
                            Row(
                                Modifier.fillMaxWidth()
                                    .heightIn(
                                        min = camera?.height ?: if (reviewPage) 48.dp else 56.dp
                                    ),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (stack.isNotEmpty())
                                    IconButton(onClick = { back() }) {
                                        Text(
                                            if (screen == "Редактор") "×" else "←",
                                            fontSize = 26.sp,
                                        )
                                    }
                                val title =
                                    when (screen) {
                                        "На ревью у меня" -> "Входящие"
                                        "Дифф" ->
                                            review.files[fileIndex].path.substringAfterLast('/')
                                        "Aa" -> "Чтение"
                                        "Редактор" ->
                                            if (draft?.reply?.isNotEmpty() == true) "Ответ"
                                            else "Комментарий"
                                        "Обзор" ->
                                            if (id.startsWith("GitLab")) "Обзор !" + entry.number
                                            else "Обзор #" + entry.number
                                        else -> screen
                                    }
                                Column(
                                    (if (camera != null) Modifier.width(camera.start - 48.dp)
                                        else Modifier.weight(1f))
                                        .padding(start = 6.dp)
                                ) {
                                    Text(
                                        title,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        style =
                                            if (reviewPage) MaterialTheme.typography.labelLarge
                                            else MaterialTheme.typography.titleLarge,
                                        fontWeight = FontWeight.Bold,
                                    )
                                    if (reviewPage || inbox)
                                        Text(
                                            identity,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            style = MaterialTheme.typography.labelSmall,
                                        )
                                }
                                if (camera != null) Spacer(Modifier.weight(1f))
                                if (inbox) Btn("Подключения") { if (!busy) go("Подключения") }
                                if (reviewPage) ReviewShortcuts()
                                if (screen != "Aa" && screen != "Редактор" && screen != "Палитры")
                                    AppearanceButton()
                                ReaderMenu()
                            }
                        }
                        if ((!reading && !reviewPage) || busy) RequestDivider(busy)
                        if (
                            id != "" &&
                                !inbox &&
                                screen != "Подключения" &&
                                !reading &&
                                !reviewPage &&
                                screen != "Палитры"
                        )
                            Text(
                                identity,
                                Modifier.padding(start = 8.dp, top = 6.dp, bottom = 6.dp),
                                style = MaterialTheme.typography.labelMedium,
                            )
                        if (commit == null && reviewPage) ReviewTabs(mobileTabs)
                        if (message != "") Cell(message) { message = "" }
                        key(screen) {
                            when (screen) {
                                "patchtree",
                                "Подключения" -> Login()
                                "Aa" -> Settings()
                                "Палитры" -> ThemeGallery()
                                "На ревью у меня" -> Inbox()
                                "Обзор" -> Overview()
                                "Ревьюеры",
                                "CI" -> ReviewTools(source as Api, screen == "CI")
                                "Файлы" -> Files()
                                "Дифф" -> Diff(dark, mobileTabs)
                                "Файл" -> Full(camera)
                                "Коммиты" -> Commits()
                                "Тред" -> ThreadScreen(thread!!)
                                "Редактор" -> Editor()
                            }
                        }
                    }
                }
                if (busy)
                    Box(
                        Modifier.fillMaxSize().clickable(
                            interactionSource =
                                remember {
                                    androidx.compose.foundation.interaction
                                        .MutableInteractionSource()
                                },
                            indication = null,
                        ) {}
                    )
            }
            pending?.let { (d, action) ->
                AlertDialog(
                    onDismissRequest = { pending = null },
                    title = { Text(action) },
                    text = {
                        Column(
                            Modifier.verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(id, style = MaterialTheme.typography.labelMedium)
                            Text(entry.key + " · CI " + review.ci, fontWeight = FontWeight.Bold)
                            Text(
                                "HEAD " + d.sha,
                                fontFamily = FontFamily.Monospace,
                                style = MaterialTheme.typography.bodySmall,
                            )
                            if (d.reply != "") Text("Обсуждение · " + d.reply)
                            d.anchor?.let { Text(it.label(), fontWeight = FontWeight.SemiBold) }
                            if (d.body.isNotBlank()) {
                                HorizontalDivider()
                                Markdown(d.body, context = suggestionContext(d.anchor))
                            }
                        }
                    },
                    confirmButton = { ActionButton("Подтвердить", primary = true) { send() } },
                    dismissButton = { Btn("Отмена") { pending = null } },
                )
            }
        }
    }

    private var loginRequest: GitlabLogin? = null

    fun completeGitlab(callback: android.net.Uri) {
        val request = loginRequest ?: return
        loginRequest = null
        task({
            val token = request.exchange(callback)
            val client = Api(false, Http(request.base) { token.getString("access_token") })
            val name = "GitLab " + request.base + " " + client.identity()
            db.connect(name, "oauth:" + token)
            prefs.edit().putBoolean("write:" + hash(name), request.write).apply()
            name
        }) {
            choose(it, db.api(it))
        }
    }

    @Composable
    fun Login() {
        val context = androidx.compose.ui.platform.LocalContext.current
        var clientId by remember { mutableStateOf("") }
        var gitlabOauth by remember { mutableStateOf(false) }
        DisposableEffect(Unit) { onDispose { loginRequest = null } }
        var gh by remember { mutableStateOf(false) }
        var host by remember { mutableStateOf("") }
        var writes by remember { mutableStateOf(false) }
        var pat by remember { mutableStateOf("") }
        var device by remember { mutableStateOf(false) }
        var manual by remember { mutableStateOf(false) }
        if (device) {
            GithubLogin(writes) { device = false }
            return
        }
        Column(Modifier.verticalScroll(rememberScrollState())) {
            val accounts = prefs.all.keys.filter { it.startsWith("account:") }.sorted()
            var adding by remember { mutableStateOf(accounts.isEmpty()) }
            if (screen == "patchtree") Section("Подключения")
            accounts.forEach {
                val name = it.substringAfter(':')
                val parts = name.split(" ")
                LinkRow(parts.last(), parts.first() + "  ·  " + parts[1].removePrefix("https://")) {
                    choose(name, db.api(name))
                }
            }
            LinkRow("Демо", "Локальный запрос без подключения") {
                choose("Demo", Demo(prefs.getBoolean("push", false)))
            }
            if (accounts.isNotEmpty())
                Btn(if (adding) "Свернуть" else "＋ Добавить подключение") { adding = !adding }
            if (!adding) return@Column
            Tabs(listOf("GitLab", "GitHub"), if (gh) 1 else 0) {
                manual = false
                gh = it == 1
                pat = ""
                writes = false
            }
            Spacer(Modifier.height(12.dp))
            if (!gh)
                Field(host, "https://gitlab.example.org") {
                    host = it
                    pat = ""
                }
            val oauth = gh && BuildConfig.GITHUB_CLIENT_ID.isNotEmpty()
            if (oauth && !manual)
                Text(
                    "GitHub запросит доступ repo к публичным и приватным репозиториям, включая запись. Галочка ниже ограничивает действия только в Patchtree.",
                    Modifier.padding(10.dp),
                    style = MaterialTheme.typography.bodySmall,
                )
            else if (!gh && gitlabOauth) {
                Field(clientId, "Application ID GitLab") { clientId = it }
                androidx.compose.foundation.text.selection.SelectionContainer {
                    Text(
                        "Redirect URI · $redirect",
                        Modifier.padding(10.dp),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            } else Field(pat, "PAT", true) { pat = it }
            Row {
                Checkbox(writes, { writes = it })
                Text(
                    "Разрешить запись ревью, управление ревьюерами и CI",
                    Modifier.padding(top = 10.dp),
                )
            }
            if (!gh) {
                Btn(if (gitlabOauth) "Использовать PAT" else "Войти через GitLab") {
                    gitlabOauth = !gitlabOauth
                    pat = ""
                    loginRequest = null
                }
                if (gitlabOauth) {
                    ActionButton(
                        "Открыть GitLab",
                        Modifier.fillMaxWidth(),
                        primary = true,
                        enabled = !busy && clientId.isNotBlank() && host.isNotBlank(),
                    ) {
                        runCatching {
                                val request = GitlabLogin(origin(host), clientId.trim(), writes)
                                loginRequest = request
                                context.startActivity(
                                    android.content.Intent(
                                        android.content.Intent.ACTION_VIEW,
                                        android.net.Uri.parse(request.url),
                                    )
                                )
                            }
                            .onFailure {
                                loginRequest = null
                                message = "Проверьте адрес GitLab и доступность браузера"
                            }
                    }
                    return@Column
                }
            }
            if (oauth) {
                if (!manual)
                    ActionButton(
                        "Войти через GitHub",
                        Modifier.fillMaxWidth(),
                        primary = true,
                        enabled = !busy,
                    ) {
                        device = true
                    }
                Btn(if (manual) "Войти по коду GitHub" else "Использовать PAT") {
                    manual = !manual
                    pat = ""
                }
                if (!manual) return@Column
            }
            ActionButton(
                "Проверить и подключить",
                primary = true,
                click = {
                    val secret = pat.trim()
                    pat = ""
                    task({
                        require(secret.isNotEmpty())
                        val base = if (gh) "https://github.com" else origin(host)
                        val api =
                            Api(gh, Http(if (gh) "https://api.github.com" else base) { secret })
                        val name = (if (gh) "GitHub " else "GitLab ") + base + " " + api.identity()
                        db.connect(name, secret)
                        prefs.edit().putBoolean("write:" + hash(name), writes).apply()
                        name
                    }) {
                        choose(it, db.api(it))
                    }
                },
                enabled = pat.isNotBlank() && (gh || host.isNotBlank()),
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            )
        }
    }

    @Composable
    fun Settings() {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Section("Размер интерфейса")
            Tabs(interfaceSizes.map { "$it%" }, interfaceSizes.indexOf(interfaceSize)) {
                interfaceSize = interfaceSizes[it]
                prefs.edit().putInt("interfaceSize", interfaceSize).apply()
            }
            Section("Тема по умолчанию")
            Tabs(listOf("Светлая", "Система", "OLED"), theme) {
                theme = it
                if (mode == 2) paletteName = ""
                prefs.edit().putInt("theme", it).putString("palette", paletteName).apply()
            }
            Section("Сравнение версий")
            Tabs(listOf("В одну колонку", "Рядом"), if (split) 1 else 0) { switchColumns(it == 1) }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Выделять изменения внутри строк", Modifier.weight(1f))
                Switch(
                    wordChanges,
                    {
                        wordChanges = it
                        prefs.edit().putBoolean("wordChanges", it).apply()
                    },
                )
            }
            Section("Файлы в диффе")
            Tabs(listOf("Все файлы", "По одному"), if (singleFile) 1 else 0) {
                switchFileMode(it == 1)
            }
            Section("Оформление диффа")
            Tabs(listOf("Моно", "Серый", "Цвет"), mode) {
                mode = it
                prefs.edit().putInt("mode", it).putInt("syntaxMode", syntaxMode).apply()
            }
            Section("Синтаксис · Tree-sitter")
            Tabs(listOf("Моно", "Жирность", "Цвет"), syntaxMode) {
                syntaxMode = it
                prefs.edit().putInt("syntaxMode", it).apply()
            }
            if (syntaxMode == 1)
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Комментарии курсивом", Modifier.weight(1f))
                    Switch(
                        italicComments,
                        {
                            italicComments = it
                            prefs.edit().putBoolean("italicComments", it).apply()
                        },
                    )
                }
            FontSettings()
            Section("Табуляция · пробелы")
            Tabs(tabOptions.map { it.toString() }, tabOptions.indexOf(tabWidth)) {
                tabWidth = tabOptions[it]
                prefs.edit().putInt("tabWidth", tabWidth).apply()
            }
            Text(
                highlightedBlock("go", "func Read() error {\n\t// Чтение\n\treturn nil\n}"),
                Modifier.padding(10.dp),
                style = codeTextStyle,
                fontSize = 13.sp,
            )
            LinkRow(
                "Палитры · " + db.palettes.size,
                if (mode != 2) "Выбор палитры включит цветной режим"
                else paletteName.ifEmpty { "Авто · " + LocalCode.current.palette.name },
            ) {
                go("Палитры")
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Не выключать экран", Modifier.weight(1f))
                Switch(
                    keepAwake,
                    {
                        keepAwake = it
                        prefs.edit().putBoolean("keepAwake", it).apply()
                    },
                )
            }
            Section("Горизонтальный режим")
            Tabs(listOf("Авто", "Обычный", "Компактный"), landscapeMode.ordinal) {
                setLandscape(LandscapeMode.entries[it])
            }
            Text(
                "Компактный вид убирает боковые отступы. Авто включает его на телефонах.",
                Modifier.padding(10.dp),
                style = MaterialTheme.typography.bodySmall,
            )
            Section("Чтение кода")
            Tabs(listOf("Прокрутка", "По страницам"), if (paged) 1 else 0) { setPaging(it == 1) }
            if (paged) {
                Section("Оставлять с предыдущей страницы")
                Tabs(overlaps.map { "$it%" }, overlaps.indexOf(overlap)) {
                    overlap = overlaps[it]
                    prefs.edit().putInt("pageOverlap", overlap).apply()
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Сворачивать просмотренные", Modifier.weight(1f))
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
                Text("После отметки к непросмотренному", Modifier.weight(1f))
                Switch(
                    autoAdvance,
                    {
                        autoAdvance = it
                        prefs.edit().putBoolean("autoAdvance", it).apply()
                    },
                )
            }
            Section("Длинные строки")
            Tabs(listOf("Перенос", "Прокрутка"), if (wrap) 0 else 1) {
                if ((it == 0) != wrap) toggleWrap()
            }
            val actual = font()
            Section("Код · $actual sp" + if (size == 0) " · авто" else "")
            Text(
                highlightedBlock("go", "value := Read()"),
                fontFamily = FontFamily.Monospace,
                fontSize = (actual / LocalInterfaceScale.current).sp,
                lineHeight = ((actual + 4) / LocalInterfaceScale.current).sp,
                modifier = Modifier.padding(10.dp),
            )
            Bar {
                listOf(0, 13, 15, actual - 1, actual + 1).forEachIndexed { i, n ->
                    Btn(listOf("Авто", "13", "15", "−", "+")[i]) {
                        size = if (n == 0) 0 else n.coerceIn(6, 32)
                        prefs.edit().putInt("size", size).apply()
                    }
                }
            }
            Section("Хранилище")
            Cell("Очистить индексы") {
                indexes.clear()
                message = "Индексы очищены"
            }
            Cell("Очистить исходники внешних пакетов") {
                indexes.clear(persistent = false)
                db.cache.clear("public-")
                db.cache.clear("archive-")
                message = "Кэш пакетов очищен"
            }
            Cell("Очистить кэш кода и обзоров · 256 МБ") {
                indexes.clear()
                db.cache.clear()
                message = "Кэш очищен"
            }
            if (id != "" && screen == "Aa" && "Обзор" in stack) {
                Cell("Очистить ${entry.key}") {
                    db.cache.clear(key)
                    indexes.clear(key)
                }
                Cell("Очистить проект ${entry.repo}") {
                    db.cache.clear(account + hash(entry.repo))
                    indexes.clear(account + hash(entry.repo))
                }
            }
        }
    }

    @Composable
    fun font() =
        if (size != 0) size else if (LocalConfiguration.current.screenWidthDp < 600) 13 else 15

    @Composable
    private fun ProjectStar(api: Api, path: String) {
        val prefix = account
        var starred by remember(prefix, path) { mutableStateOf<Boolean?>(null) }
        var retry by remember { mutableIntStateOf(0) }
        var failed by remember { mutableStateOf(false) }
        LaunchedEffect(api, path, retry) {
            failed = false
            try {
                starred = withContext(Dispatchers.IO) { api.starred(path) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                failed = true
            }
        }
        val active = starred
        val label =
            when {
                failed -> "Повторить проверку избранного"
                active == true -> "Убрать из избранного"
                else -> "Добавить в избранное"
            }
        IconButton(
            enabled = !busy && (active != null || failed),
            modifier = Modifier.semantics { contentDescription = label },
            onClick = {
                if (failed) {
                    retry++
                } else if (active != null)
                    task({
                        api.star(path, !active)
                        db.cache.clear(prefix + "-stars-")
                    }) {
                        starred = !active
                        message =
                            if (active) "Проект удалён из избранного"
                            else "Проект добавлен в избранное"
                    }
            },
        ) {
            Text(
                when {
                    failed -> "↻"
                    active == null -> "…"
                    active -> "★"
                    else -> "☆"
                },
                fontSize = 24.sp,
            )
        }
    }

    @Composable
    fun Inbox() {
        var purge by remember { mutableStateOf(false) }
        if (purge)
            AlertDialog(
                onDismissRequest = { purge = false },
                title = { Text("Удалить все черновики, прогресс и кэш учётной записи?") },
                confirmButton = {
                    Btn("Удалить") {
                        catalogJob?.cancel()
                        loadingList = false
                        projects = emptyList()
                        entries = emptyList()
                        listStatus = ""
                        db.work.clear(account)
                        db.cache.clear(account)
                        indexes.clear(account)
                        val changes = prefs.edit()
                        prefs.all.keys
                            .filter { it.startsWith(account) }
                            .forEach { changes.remove(it) }
                        changes.apply()
                        purge = false
                    }
                },
                dismissButton = { Btn("Отмена") { purge = false } },
            )
        var input by remember { mutableStateOf("") }
        var opening by remember { mutableStateOf(false) }
        Tabs(
            listOf("На ревью", "Мои", "Проекты", "Недавние"),
            if (tab == 0) {
                if (repo.isNotEmpty()) 2 else if (mine) 1 else 0
            } else tab + 1,
        ) { n ->
            when (n) {
                0,
                1 -> {
                    mine = n == 1
                    list()
                }
                2 -> showProjects()
                else -> {
                    catalogJob?.cancel()
                    loadingList = false
                    listStatus = ""
                    requestQuery = ""
                    tab = 2
                    inboxScroll = LazyListState()
                    repo = ""
                }
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (
                tab == 1 && (projectQuery.isNotEmpty() || projectPage > 1) ||
                    tab == 0 && repo.isNotEmpty()
            )
                IconButton(onClick = { back() }) { Text("←", fontSize = 22.sp) }
            Text(
                if (tab == 2) "На устройстве"
                else if (tab == 1) "Проекты"
                else repo.ifEmpty { if (mine) "Созданы мной" else "На моё ревью" },
                Modifier.weight(1f).padding(start = 8.dp),
                fontWeight = FontWeight.SemiBold,
            )
            if (tab == 0 && repo.isNotBlank()) (source as? Api)?.let { ProjectStar(it, repo) }
            Btn(if (opening) "Скрыть" else "Открыть…") { opening = !opening }
            Options {
                if (tab != 2) item("Обновить") { loadList(true) }
                item("Удалить данные") { purge = true }
                if (id != "Demo")
                    item("Выйти") {
                        tab = 0
                        repo = ""
                        catalogJob?.cancel()
                        db.disconnect(id)
                        prefs.edit().remove("write:" + account).remove("lastAccount").apply()
                        openHome()
                    }
            }
        }
        HorizontalDivider()
        if (opening) {
            Field(input, "URL или !IID / #number") { input = it }
            Btn("Открыть") {
                runCatching {
                        val url = URI(input.trim().removePrefix("#").removePrefix("!"))
                        val parts =
                            if (url.isAbsolute) {
                                require(
                                    "https://" + url.rawAuthority == id.split(' ')[1] &&
                                        url.scheme == "https"
                                )
                                url.path
                                    .trim('/')
                                    .split(
                                        if (id.startsWith("GitHub")) "/pull/"
                                        else "/-/merge_requests/"
                                    )
                                    .also { require(it.size == 2) }
                            } else listOf(repo, url.path)
                        require(parts.first().isNotBlank())
                        read(Entry(parts.first(), parts.last().toInt(), ""))
                    }
                    .onFailure { message = "Проверьте хост, проект и номер" }
            }
        }
        if (tab == 0 && repo.isNotBlank() && source is Api)
            Field(requestQuery, "Поиск по названию или номеру") {
                list(selected = repo, query = it)
            }
        if (loadingList) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (listStatus.isNotEmpty())
            Text(listStatus, Modifier.padding(8.dp), style = MaterialTheme.typography.labelMedium)
        if (tab == 1) {
            Field(projectQuery, "Поиск проектов") { searchProjects(it) }
            val recentRepos =
                remember(account, projects, projectQuery, projectPage) {
                    if (projectQuery.isBlank() && projectPage == 1)
                        recent().map { it.repo }.distinct().filterNot { it in projects }.take(5)
                    else emptyList()
                }
            key(projectPage, projectQuery) {
                LazyColumn {
                    if (projects.isNotEmpty())
                        item {
                            Section(
                                if (projectQuery.isBlank()) "Избранное" else "Результаты поиска"
                            )
                        }
                    items(projects) { path ->
                        LinkRow(path.substringAfterLast('/'), path.substringBeforeLast('/', "")) {
                            list(selected = path)
                        }
                    }
                    if (!loadingList && projects.isEmpty() && listStatus.isBlank())
                        item {
                            Text(
                                if (projectQuery.isBlank() && projectPage == 1)
                                    "В избранном пока пусто. Найдите проект через поиск."
                                else "Нет проектов",
                                Modifier.padding(16.dp),
                            )
                        }
                    if (recentRepos.isNotEmpty()) item { Section("Недавние") }
                    items(recentRepos) { path ->
                        LinkRow(path.substringAfterLast('/'), path.substringBeforeLast('/', "")) {
                            list(selected = path)
                        }
                    }
                    if (projectPage > 1 || projects.size >= projectPageSize)
                        item {
                            Bar {
                                if (projectPage > 1)
                                    Btn("Назад") { searchProjects(projectQuery, projectPage - 1) }
                                if (projects.size >= projectPageSize)
                                    Btn("Далее") { searchProjects(projectQuery, projectPage + 1) }
                            }
                        }
                }
            }
            return
        }
        val rows = if (tab == 2) recent() else entries
        if (rows.isEmpty() && !loadingList && listStatus.isBlank())
            Text(
                if (tab == 2) "Открытые запросы появятся здесь"
                else if (requestQuery.isNotBlank()) "Запрос не найден"
                else "На этой странице пока пусто",
                Modifier.padding(16.dp),
            )
        if (tab == 0 && (page > 1 || rows.size >= 30))
            Bar {
                for (n in listOf(page - 1, page + 1)) if (n > 0 && (n < page || rows.size >= 30))
                    Btn("стр. $n") { list(n, repo, requestQuery) }
            }
        LazyColumn(Modifier.fillMaxSize(), state = inboxScroll) {
            items(rows) { e -> ReviewRow(e) { read(e, offline = tab == 2) } }
        }
    }

    @Composable
    private fun RequestAuthor(author: String?, meta: RequestMeta?) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (author != null) {
                val initials =
                    author
                        .split('.', '-', '_')
                        .filter { it.isNotEmpty() }
                        .take(2)
                        .joinToString("") { it.take(1) }
                        .uppercase()
                val shape = androidx.compose.foundation.shape.CircleShape
                Box(
                    Modifier.size(28.dp)
                        .then(
                            if (mode == 2)
                                Modifier.background(LocalCode.current.palette.hunk, shape)
                            else Modifier.border(1.dp, LocalContentColor.current, shape)
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        initials,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Text(
                    "@$author",
                    Modifier.weight(1f, false),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.labelMedium,
                )
            }
            meta?.comments?.let {
                Glyph(Shortcut.Threads)
                Text(it.toString(), style = MaterialTheme.typography.labelMedium)
            }
        }
    }

    @Composable
    private fun OverviewDetails(meta: RequestMeta?) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Ревьюеры",
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                )
                if (source is Api) Btn("Изменить") { go("Ревьюеры") }
            }
            if (meta?.reviewers.isNullOrEmpty())
                Text("Не назначены", style = MaterialTheme.typography.bodySmall)
            meta?.reviewers?.forEach { RequestAuthor(it, null) }
            ReviewEditors()
            if (!meta?.labels.isNullOrEmpty()) {
                HorizontalDivider(Modifier.padding(vertical = 4.dp))
                Text(
                    "Метки",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                )
                for (label in meta!!.labels) {
                    Text(
                        label,
                        Modifier.border(
                                1.dp,
                                MaterialTheme.colorScheme.outlineVariant,
                                RoundedCornerShape(14.dp),
                            )
                            .padding(horizontal = 9.dp, vertical = 3.dp),
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
            if (meta != null) {
                HorizontalDivider(Modifier.padding(vertical = 4.dp))
                MilestoneEditor(meta)
            }
        }
    }

    @Composable
    private fun MilestoneEditor(meta: RequestMeta) {
        val api = source as? Api
        val writeKey = "write:" + account
        val snapshot = key
        val r = review
        val current = entry
        var open by remember(snapshot) { mutableStateOf(false) }
        var page by remember(snapshot) { mutableIntStateOf(1) }
        var rows by remember(snapshot) { mutableStateOf(emptyList<Milestone>()) }
        var choice by remember(snapshot) { mutableStateOf<Milestone?>(null) }
        var confirming by remember(snapshot) { mutableStateOf(false) }
        fun load(n: Int) {
            if (api == null) return
            task({ ReviewApi(api, current, r.head).milestones(n) }) { result ->
                rows = result
                page = n
                open = true
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Версия",
                Modifier.weight(1f),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
            )
            if (api != null && !offlineReview && prefs.getBoolean(writeKey, false))
                Btn(if (open) "Отмена" else "Изменить") {
                    if (open) {
                        open = false
                        confirming = false
                    } else load(1)
                }
        }
        Text(meta.milestone.ifBlank { "Не назначена" }, style = MaterialTheme.typography.bodyMedium)
        if (!open || api == null) return
        if (confirming) {
            Text(
                choice?.let { "Назначить ${it.title}?" } ?: "Снять версию?",
                style = MaterialTheme.typography.bodyMedium,
            )
            Btn("Сохранить") {
                val selected = choice
                task({
                    check(prefs.getBoolean(writeKey, false)) { "Нет прав на запись" }
                    val title =
                        ReviewApi(api, current, r.head).setMilestone(meta.milestone, selected)
                    val cached = db.cache.load(snapshot) as? SavedReview
                    if (cached != null && cached.value.head == r.head)
                        db.cache.save(
                            snapshot,
                            cached.copy(
                                value =
                                    cached.value.copy(
                                        meta = cached.value.meta?.copy(milestone = title)
                                    )
                            ),
                        )
                    title
                }) { title ->
                    if (key == snapshot && review.head == r.head)
                        review = review.copy(meta = review.meta?.copy(milestone = title))
                    open = false
                    confirming = false
                }
            }
            return
        }
        if (meta.milestone.isNotBlank())
            Btn("Снять версию") {
                choice = null
                confirming = true
            }
        if (rows.isEmpty()) Text("Нет активных версий")
        for (row in rows) Btn(row.title) {
            choice = row
            confirming = true
        }
        Row {
            if (page > 1) Btn("Назад") { load(page - 1) }
            if (rows.size == 20) Btn("Далее") { load(page + 1) }
        }
    }

    @Composable
    private fun OverviewHeading(r: Review) {
        val meta = r.meta
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(entry.repo, Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
                entry.stats?.let { StatsText(it, mode) }
            }
            Text(r.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (meta != null) {
                    val status =
                        when {
                            meta.draft -> "Черновик"
                            meta.state == "opened" || meta.state == "open" -> "Открыт"
                            meta.state == "merged" -> "Слит"
                            meta.state == "closed" -> "Закрыт"
                            else -> meta.state
                        }
                    if (status.isNotBlank())
                        Text(
                            status,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                        )
                }
                Box(Modifier.weight(1f)) { RequestAuthor(entry.author, null) }
                if (meta != null)
                    Text(requestAge(meta.updated), style = MaterialTheme.typography.labelSmall)
            }
            if (meta != null && meta.source.isNotBlank())
                Text(
                    meta.source + " → " + meta.target,
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.bodySmall,
                    color =
                        if (mode == 2) LocalCode.current.palette.accent
                        else LocalContentColor.current,
                )
        }
    }

    @Composable
    private fun ReviewRow(e: Entry, open: () -> Unit) {
        val shape = RoundedCornerShape(10.dp)
        Column(
            Modifier.fillMaxWidth()
                .padding(5.dp)
                .border(
                    1.dp,
                    if (mode == 0) LocalContentColor.current
                    else MaterialTheme.colorScheme.outlineVariant,
                    shape,
                )
                .clickable(onClick = open)
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Glyph(Shortcut.Description)
                Text(
                    e.repo + " " + (if (id.startsWith("GitLab")) "!" else "#") + e.number,
                    Modifier.weight(1f).padding(horizontal = 6.dp),
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    requestAge(e.meta?.updated.orEmpty()),
                    style = MaterialTheme.typography.labelSmall,
                )
            }
            Text(
                e.title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            RequestAuthor(e.author, e.meta)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                e.stats?.let { StatsText(it, mode) }
                if (e.meta?.draft == true)
                    Text("Черновик", style = MaterialTheme.typography.labelMedium)
                Spacer(Modifier.weight(1f))
                e.meta
                    ?.ci
                    ?.takeIf { it.isNotBlank() }
                    ?.let {
                        Status(it, mode == 2)
                        Text(ciLabel(it), style = MaterialTheme.typography.labelMedium)
                    }
            }
        }
    }

    private var overviewPosition = ScrollState(0)
    private var commitPosition = LazyListState()
    private var threadLimit by mutableIntStateOf(10)
    private var showAllThreads by mutableStateOf(false)

    private fun switchReviewTab(destination: String) {
        if (screen == destination || busy) return
        if (destination == "Дифф" && review.files.isEmpty()) {
            message = "Нет доступного диффа"
            return
        }
        val overview = stack.lastIndexOf("Обзор")
        if (overview >= 0) stack.subList(overview, stack.size).clear()
        screen = "Обзор"
        if (destination != "Обзор") go(destination)
    }

    @Composable
    private fun ReviewTabs(mobileTabs: ReviewTabScroll?) {
        val ink = LocalContentColor.current
        val active = if (mode == 2) LocalCode.current.palette.accent else ink
        BoxWithConstraints(Modifier.fillMaxWidth().collapsingTabs(mobileTabs)) {
            val icons = maxWidth >= 370.dp
            val compact = maxWidth < 345.dp
            Row(Modifier.fillMaxWidth().selectableGroup()) {
                @Composable
                fun RowScope.reviewTab(page: String, label: String, icon: Shortcut, weight: Float) {
                    val current = screen == page
                    val tint =
                        if (current) active else if (mode == 0) ink else ink.copy(alpha = .78f)
                    Column(
                        Modifier.weight(weight)
                            .selectable(
                                selected = current,
                                role = androidx.compose.ui.semantics.Role.Tab,
                                onClick = { switchReviewTab(page) },
                            )
                    ) {
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 42.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center,
                        ) {
                            if (icons) {
                                CompositionLocalProvider(LocalContentColor provides tint) {
                                    Glyph(icon)
                                }
                                Spacer(Modifier.width(6.dp))
                            }
                            Text(
                                label,
                                maxLines = 1,
                                fontSize = if (compact) 12.sp else 14.sp,
                                color = tint,
                                fontWeight = if (current) FontWeight.Bold else FontWeight.Medium,
                            )
                        }
                        Box(
                            Modifier.fillMaxWidth().height(3.dp),
                            contentAlignment = Alignment.BottomCenter,
                        ) {
                            HorizontalDivider(
                                thickness = if (current) 3.dp else 1.dp,
                                color =
                                    if (current) active
                                    else MaterialTheme.colorScheme.outlineVariant,
                            )
                        }
                    }
                }
                reviewTab("Обзор", "Описание", Shortcut.Description, 1f)
                reviewTab("Коммиты", "Коммиты", Shortcut.Commits, 1f)
                reviewTab("Дифф", "Дифф", Shortcut.Diff, 1f)
            }
        }
    }

    @Composable
    fun Overview() {
        val r = review
        var locked by remember { mutableStateOf(prefs.getBoolean(key + "pending", false)) }
        Column(Modifier.verticalScroll(overviewPosition)) {
            OverviewHeading(r)
            if (r.partial) Text("Возможен неполный дифф")
            if (locked) {
                Cell(
                    "Результат неизвестен. Сверьте тред или ревью на сервере. Уже проверено вручную"
                ) {
                    prefs.edit().remove(key + "pending").apply()
                    locked = false
                    message = "Проверка отмечена"
                }
            }
            val progress =
                remember(seen, review) {
                    val total = entry.stats.takeUnless { review.partial }
                    val done =
                        feed.parts
                            .filter { it.fingerprint in seen }
                            .sumOf { (it.stats?.added ?: 0) + (it.stats?.removed ?: 0) }
                    if (total == null || total.added + total.removed == 0) ""
                    else " · ${100L * done / (total.added + total.removed)}% строк"
                }
            HorizontalDivider()
            var expanded by remember(key) { mutableStateOf(false) }
            val details =
                source is Api ||
                    r.meta?.let {
                        it.reviewers.isNotEmpty() ||
                            it.labels.isNotEmpty() ||
                            it.milestone.isNotBlank()
                    } == true
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val wide = maxWidth >= 760.dp
                val sideWidth = (maxWidth * 0.28f).coerceIn(220.dp, 320.dp)
                Column {
                    if (!wide) {
                        OverviewProgress(progress)
                        HorizontalDivider()
                    }
                    if (details && !wide) {
                        Row(
                            Modifier.fillMaxWidth()
                                .clickable { expanded = !expanded }
                                .heightIn(min = 44.dp)
                                .padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "Ревьюеры и детали",
                                Modifier.weight(1f),
                                style = MaterialTheme.typography.titleSmall,
                            )
                            Text(if (expanded) "−" else "+", fontSize = 20.sp)
                        }
                        if (expanded) {
                            OverviewDetails(r.meta)
                            Spacer(Modifier.height(12.dp))
                        }
                        HorizontalDivider()
                    }
                    Row(Modifier.fillMaxWidth()) {
                        Column(Modifier.weight(1f)) { OverviewBody(r) }
                        if (wide)
                            Column(Modifier.width(sideWidth).padding(top = 6.dp)) {
                                OverviewProgress(progress)
                                if (details) {
                                    HorizontalDivider(Modifier.padding(horizontal = 12.dp))
                                    OverviewDetails(r.meta)
                                }
                            }
                    }
                }
            }
        }
    }

    @Composable
    private fun OverviewProgress(progress: String) {
        val r = review
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "${seen.size} из ${r.files.size} просмотрено$progress" +
                    if (updated.isEmpty()) "" else " · ${updated.size} обновлено",
                Modifier.weight(1f).padding(vertical = 6.dp),
                style = MaterialTheme.typography.labelMedium,
            )
            if ((source as? Api)?.gh == false) Btn("Обновить") { read(entry, true) }
        }
    }

    @Composable
    private fun OverviewBody(r: Review) {
        val general =
            drafts.indexOfFirst { it.sha == r.head && it.anchor == null && it.reply.isEmpty() }
        val others = drafts.size - (if (general >= 0) 1 else 0)
        if (others > 0) Section("Черновики · " + others)
        drafts.forEachIndexed { i, d ->
            if (i == general) return@forEachIndexed
            fun selectDraft() {
                draftIndex = i
                draft = d
            }
            LinkRow(
                d.anchor?.label() ?: if (d.reply != "") "Ответ" else "Общий комментарий",
                summary(" · " + d.body).text.take(80).ifBlank { "Пустой черновик" },
            ) {
                selectDraft()
                edit(existing = true)
            }
            if (d.sha != r.head) {
                Text("HEAD изменился. Черновик остался на ${d.sha.take(10)}")
                Cell("Выбрать новый номер строки") {
                    selectDraft()
                    reanchor = true
                    go("Файлы")
                }
                Cell("Сделать общим") {
                    selectDraft()
                    reanchor = true
                    edit()
                }
            }
        }
        val api = source as? Api
        val writeKey = "write:" + account
        val snapshotKey = key
        val currentEntry = entry
        Markdown(
            r.description,
            Modifier.padding(12.dp),
            context = SuggestionContext(null, null, emptyList(), mode == 2, 13),
            onTask =
                if (api == null || busy || !prefs.getBoolean(writeKey, false)) null
                else
                    { item ->
                        task({
                            check(prefs.getBoolean(writeKey, false)) { "Нет прав на запись" }
                            val next =
                                ReviewApi(api, currentEntry, r.head).toggleTask(r.description, item)
                            val cached = db.cache.load(snapshotKey) as? SavedReview
                            if (
                                cached != null &&
                                    cached.value.head == r.head &&
                                    cached.value.description == r.description
                            )
                                db.cache.save(
                                    snapshotKey,
                                    cached.copy(value = cached.value.copy(description = next)),
                                )
                            next
                        }) { next ->
                            if (key == snapshotKey && review.head == r.head)
                                review = review.copy(description = next)
                        }
                    },
        )
        val gitlab = (source as? Api)?.takeUnless { it.gh }
        if (gitlab != null) {
            OverviewPipeline(gitlab, entry, r, mode == 2, offlineReview) { go("CI") }
        } else
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (source is Api) Btn("CI · ${r.ci} ›") { go("CI") }
                else Text("CI · ${r.ci}", Modifier.padding(horizontal = 10.dp))
                Text(
                    r.head.take(10),
                    Modifier.weight(1f).padding(horizontal = 6.dp),
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.bodySmall,
                )
                Btn("Обновить") { read(entry, true) }
                if (source is Demo)
                    Btn("Force-push") {
                        val demo = source as Demo
                        demo.pushed = !demo.pushed
                        prefs.edit().putBoolean("push", demo.pushed).apply()
                        read(entry, true)
                    }
            }
        if (r.conflicts)
            Text("Есть конфликты слияния", Modifier.padding(8.dp), fontWeight = FontWeight.Bold)
        Threads()
        OutlinedTextField(
            value = drafts.getOrNull(general)?.body.orEmpty(),
            onValueChange = { text ->
                val next = drafts.toMutableList()
                val index =
                    next.indexOfFirst {
                        it.sha == r.head && it.anchor == null && it.reply.isEmpty()
                    }
                if (index >= 0) next.removeAt(index)
                if (text.isNotEmpty()) next.add(Draft(r.head, body = text, cursor = text.length))
                drafts = next
                persistDrafts()
            },
            label = {
                Text(if ("Comment" in r.actions) "Новый комментарий" else "Локальный черновик")
            },
            minLines = 2,
            maxLines = 6,
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Btn("Открыть редактор") { edit() }
            val comment = drafts.getOrNull(general)
            if (comment != null && comment.body.isNotBlank() && "Comment" in r.actions)
                Btn("Отправить") { confirm(comment, "Comment") }
        }
        if (r.actions.isNotEmpty()) {
            var showVerdict by remember { mutableStateOf(false) }
            ActionButton("Завершить ревью", Modifier.fillMaxWidth(), primary = true) {
                showVerdict = true
            }
            if (showVerdict) FinishReview { showVerdict = false }
        }
    }

    internal var reviewSummary = ""

    fun confirm(d: Draft, action: String) {
        if (prefs.getBoolean(key + "pending", false))
            message = "Сначала проверьте предыдущую отправку"
        else pending = d to action
    }

    @Composable
    fun Files() {
        val query = treeQuery
        if (reanchor) Text("Выберите файл и нажмите на номер строки")
        var filtering by remember { mutableStateOf(false) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { Field(query, "Путь или код") { treeQuery = it } }
            Tool(if (filter == TreeFilter()) "Фильтр" else "Фильтр •") { filtering = true }
        }
        if (filtering) {
            val types =
                remember(review) {
                    review.files.groupingBy { it.extension }.eachCount().toSortedMap()
                }
            AlertDialog(
                onDismissRequest = { filtering = false },
                title = { Text("Показывать в дереве") },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        @Composable
                        fun Option(label: String, checked: Boolean, toggle: (Boolean) -> Unit) {
                            Row(
                                Modifier.fillMaxWidth().clickable { toggle(!checked) },
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(checked, toggle)
                                Text(label)
                            }
                        }
                        if (commit == null)
                            Option(
                                "Изменились после просмотра · ${changedPaths.size}",
                                filter.changed,
                            ) {
                                filter = filter.copy(changed = it)
                            }
                        Option("Просмотренные", filter.viewed) { filter = filter.copy(viewed = it) }
                        Option("Удалённые", filter.deleted) { filter = filter.copy(deleted = it) }
                        HorizontalDivider()
                        for ((ext, count) in types) Option("$ext · $count", ext !in filter.hidden) {
                            filter =
                                filter.copy(
                                    hidden = if (it) filter.hidden - ext else filter.hidden + ext
                                )
                        }
                    }
                },
                confirmButton = { Btn("Готово") { filtering = false } },
                dismissButton = { Btn("Сбросить") { filter = TreeFilter() } },
            )
        }
        var closed by remember(review) { mutableStateOf(emptySet<String>()) }
        val visible =
            remember(review, query, filter, seen, changedPaths) {
                review.fileTree(query, emptySet()) {
                    (!filter.changed ||
                        commit != null ||
                        feed.parts[it].patch.path in changedPaths) &&
                        filter.matches(feed.parts[it], seen)
                }
            }
        val groups =
            remember(visible) {
                val map = mutableMapOf<String, MutableSet<Int>>()
                for (row in visible) {
                    val n = row.file ?: continue
                    if (feed.parts[n].patch.incomplete) continue
                    for (i in row.path.indices) if (row.path[i] == '/')
                        map.getOrPut(row.path.take(i)) { mutableSetOf() }.add(n)
                }
                map
            }
        val rows =
            remember(visible, closed) {
                visible.filter { row -> closed.none { row.path.startsWith(it + "/") } }
            }
        if (rows.isEmpty()) Text("Нет подходящих файлов", Modifier.padding(12.dp))
        LazyColumn {
            items(rows, key = { it.file?.let { n -> "file-$n" } ?: "folder-" + it.path }) { row ->
                val i = row.file
                Column(Modifier.padding(start = (row.depth.coerceAtMost(5) * 8).dp)) {
                    if (i == null) {
                        val folded = row.path in closed
                        val group = groups[row.path].orEmpty()
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                (if (folded) "▸ " else "▾ ") + row.path.substringAfterLast('/'),
                                Modifier.weight(1f)
                                    .clickable {
                                        closed =
                                            if (folded) closed - row.path else closed + row.path
                                    }
                                    .padding(vertical = 12.dp),
                            )
                            if (commit == null && group.isNotEmpty()) {
                                val ids = group.map { feed.parts[it].fingerprint }.toSet()
                                val count = ids.count { it in seen }
                                val state =
                                    when (count) {
                                        0 -> ToggleableState.Off
                                        ids.size -> ToggleableState.On
                                        else -> ToggleableState.Indeterminate
                                    }
                                TriStateCheckbox(
                                    state,
                                    {
                                        val check = count != ids.size
                                        seen = if (check) seen + ids else seen - ids
                                        saveProgress(feed)
                                        if (foldViewed) {
                                            val next = feed.foldGroup(group, check)
                                            val first = scroll.firstVisibleItemIndex
                                            scroll =
                                                LazyListState(
                                                    feed.remap(first, next),
                                                    if (check && feed.fileAt(first) in group) 0
                                                    else scroll.firstVisibleItemScrollOffset,
                                                )
                                            feed = next
                                        }
                                    },
                                    Modifier.semantics {
                                        contentDescription = "Просмотрено · " + row.path
                                    },
                                )
                            }
                        }
                        HorizontalDivider()
                    } else
                        FileRow(i, false) {
                            val hit =
                                if (query.isBlank()) null else feed.parsed(i).firstMatch(query)
                            jump(i, hit?.first ?: -1, hit?.second)
                        }
                }
            }
        }
    }

    @Composable
    private fun FileRow(i: Int, header: Boolean, click: () -> Unit) {
        val part = feed.parts[i]
        val f = part.patch
        val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
        val name =
            if (f.old == f.path) (if (header) f.path else f.path.substringAfterLast('/'))
            else f.old + " → " + f.path
        val label =
            when {
                f.incomplete -> "Неполный · "
                part.generated -> "Generated · "
                f.path in updated && f.path !in changedPaths -> "Обновлён · "
                else -> ""
            }
        Column(Modifier.background(MaterialTheme.colorScheme.surface)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Row(
                    Modifier.weight(1f)
                        .clickable(onClick = click)
                        .heightIn(min = 46.dp)
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (header)
                        Text(if (i in feed.closed) "▸  " else "▾  ", fontWeight = FontWeight.Bold)
                    val style = LocalCode.current
                    val pathChange =
                        remember(f.old, f.path, wordChanges) {
                            if (wordChanges && f.old != f.path && '\t' !in name)
                                wordDiff(f.old, f.path)
                            else null
                        }
                    Text(
                        buildAnnotatedString {
                            append(label)
                            if (commit == null && f.path in changedPaths) append("Изменён · ")
                            append(name)
                            if (pathChange != null) {
                                markWords(
                                    CodeLine(f.old, style.tabWidth),
                                    pathChange,
                                    false,
                                    style,
                                    mode,
                                    label.length,
                                )
                                markWords(
                                    CodeLine(f.path, style.tabWidth),
                                    pathChange,
                                    true,
                                    style,
                                    mode,
                                    label.length + f.old.length + 3,
                                )
                            }
                        },
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    val comments =
                        remember(review.threads, f) {
                            review.threads
                                .filter { it.anchor?.path == f.path || it.anchor?.path == f.old }
                                .sumOf { it.notes.size }
                        }
                    if (comments > 0)
                        Text(" · $comments комм.", style = MaterialTheme.typography.labelSmall)
                    part.stats?.let { StatsText(it, mode, Modifier.padding(start = 8.dp)) }
                }
                if (!header)
                    Btn("Путь") {
                        clipboard.setText(AnnotatedString(f.path))
                        message = "Путь скопирован"
                    }
                if (
                    header &&
                        i !in feed.closed &&
                        !part.fullWidth &&
                        !f.incomplete &&
                        f.diff.startsWith("@@")
                ) {
                    if (i in loadingContext) Text("Загрузка…")
                    else
                        Btn(if (part.expanded?.full == true) "Дифф" else "Весь файл") { context(i) }
                }
                if (header && singleFile && feed.parts.size > 1) {
                    IconButton(onClick = { jump(i - 1) }, enabled = i > 0) {
                        Text(
                            "‹",
                            fontSize = 24.sp,
                            modifier = Modifier.semantics { contentDescription = "Предыдущий файл" },
                        )
                    }
                    Btn("${i+1} / ${feed.parts.size}") { moveDiff(0) }
                    IconButton(onClick = { jump(i + 1) }, enabled = i < feed.parts.lastIndex) {
                        Text(
                            "›",
                            fontSize = 24.sp,
                            modifier = Modifier.semantics { contentDescription = "Следующий файл" },
                        )
                    }
                }
                if (commit == null && !f.incomplete) {
                    val checked = part.fingerprint in seen
                    Checkbox(
                        checked,
                        { toggleViewed(i) },
                        Modifier.semantics { contentDescription = "Просмотрено · $name" },
                    )
                }
            }
            HorizontalDivider()
        }
    }

    fun matches(f: Patch, l: Line, a: Anchor?) =
        a != null &&
            if (a.left) a.number == l.old && (a.path == f.old || a.path == f.path)
            else a.number == l.new && a.path == f.path

    private val loadingContext = mutableStateMapOf<Int, Job>()

    private fun context(file: Int, gap: Int? = null) {
        if (file in loadingContext) return
        val part = feed.parts[file]
        val patch = part.patch
        val current = part.expanded
        val snapshot = review
        val adapter = source
        val request = entry
        val prefix = key
        val job =
            scope.launch(start = CoroutineStart.LAZY) {
                try {
                    val nextPart =
                        withContext(Dispatchers.IO) {
                            val gaps = current?.gaps.orEmpty()
                            val chosen =
                                when {
                                    gap == null -> emptySet()
                                    gap in gaps -> gaps - gap
                                    else -> gaps + gap
                                }
                            val fullFile = gap == null && current?.full != true
                            if (!fullFile && chosen.isEmpty()) DiffPart(patch)
                            else {
                                val raw =
                                    contents(
                                        patch,
                                        false,
                                        adapter,
                                        request,
                                        prefix,
                                        snapshot.head,
                                        patch.path,
                                    )
                                DiffPart(patch, patch.expand(raw, chosen, fullFile))
                            }
                        }
                    if (review !== snapshot || key != prefix || feed.parts[file] !== part)
                        return@launch
                    if (symbol != null) {
                        message = "Закройте переход и повторите"
                        return@launch
                    }
                    val next = feed.replaced(file, nextPart)
                    val first = scroll.firstVisibleItemIndex
                    val visible = feed.fileAt(first)
                    val local = first - feed.starts[visible]
                    val mapped =
                        if (visible != file || local <= 0) next.starts[visible] + local
                        else {
                            val line = feed.parsed(file).lines[feed.sourceAt(file, local - 1)]
                            val index =
                                next.parsed(file).lines.indexOfFirst {
                                    if (line.new != null) it.new != null && it.new >= line.new
                                    else if (line.old != null) it.old == line.old else it == line
                                }
                            if (index < 0) next.starts[file] else next.row(file, index)
                        }
                    foldedSections.remove(file)
                    if (selectedFile == file) selected = null
                    scroll = LazyListState(mapped, scroll.firstVisibleItemScrollOffset)
                    feed = next
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    message = e.message ?: "Не удалось загрузить файл"
                } finally {
                    if (loadingContext[file] === coroutineContext[Job]) loadingContext.remove(file)
                }
            }
        loadingContext[file] = job
        job.start()
    }

    private fun closeFile(file: Int, close: Boolean) {
        val next = feed.setClosed(file, close)
        if (next === feed) return
        val first = scroll.firstVisibleItemIndex
        val mapped = feed.remap(first, next)
        if (mapped != first) {
            val offset = if (feed.fileAt(first) == file) 0 else scroll.firstVisibleItemScrollOffset
            scroll = LazyListState(mapped, offset)
        }
        feed = next
    }

    private fun saveProgress(layout: DiffLayout) {
        val marked = layout.parts.filter { it.fingerprint in seen }.map { it.patch.path }.toSet()
        changedPaths = changedPaths - marked
        prefs
            .edit()
            .putStringSet(key, seen)
            .putStringSet(key + "markedPaths", marked + changedPaths)
            .apply()
    }

    private fun nextUnseen(from: Int) {
        val files = review.files
        (1..files.size)
            .asSequence()
            .map { (from + it) % files.size }
            .firstOrNull {
                files[it].fingerprint !in seen &&
                    (!filter.changed || files[it].path in changedPaths)
            }
            ?.let { jump(it) } ?: run { message = "Непросмотренных файлов нет" }
    }

    private fun toggleViewed(file: Int) {
        if (commit != null) return
        val fingerprint = feed.parts[file].fingerprint
        val checked = fingerprint !in seen
        seen = if (checked) seen + fingerprint else seen - fingerprint
        saveProgress(feed)
        if (foldViewed) closeFile(file, checked)
        if (checked && autoAdvance && screen == "Дифф") nextUnseen(file)
    }

    private fun moveDiff(dir: Int) {
        if (dir == 0) {
            if (stack.lastOrNull() == "Файлы") back() else go("Файлы")
        } else {
            val pos =
                feed.sourceAt(fileIndex, scroll.firstVisibleItemIndex - feed.starts[fileIndex] - 1)
            val next =
                feed
                    .parsed(fileIndex)
                    .sections
                    .filter { (it - pos) * dir > 0 }
                    .minByOrNull { kotlin.math.abs(it - pos) }
            if (next != null && fileIndex !in feed.closed)
                scope.launch { scroll.scrollToItem(feed.row(fileIndex, next)) }
            else if (fileIndex + dir in review.files.indices) jump(fileIndex + dir)
            else message = if (dir > 0) "Конец диффа" else "Начало диффа"
        }
    }

    @Composable
    private fun MenuItems.readingOptions() {
        val config = LocalConfiguration.current
        HorizontalDivider()
        item(if (paged) "Плавная прокрутка" else "Читать по страницам") { setPaging(!paged) }
        if (config.screenWidthDp > config.screenHeightDp) {
            val compact = landscapeMode.compact(config.screenWidthDp, config.screenHeightDp, onyx)
            item(if (compact) "Обычный вид" else "Компактный вид") {
                setLandscape(if (compact) LandscapeMode.NORMAL else LandscapeMode.COMPACT)
            }
        }
    }

    @Composable
    private fun ReaderMenu() {
        if (screen == "Файл")
            Options {
                iconItem(Shortcut.Tags, "Теги файла") { showTags = true }
                iconItem(Shortcut.Search, "Найти в файле") { fileQuery = fileWord }
                iconItem(Shortcut.Wrap, if (wrap) "Горизонтальная прокрутка" else "Перенос строк") {
                    toggleWrap()
                }
                readingOptions()
            }
        if (screen == "Дифф")
            Options {
                if (commit == null && review.threads.any { it.unresolved })
                    iconItem(Shortcut.Threads, "Нерешённые обсуждения") {
                        thread = ordered().first { it.unresolved }
                        go("Тред")
                    }
                if (source is Api)
                    iconItem(Shortcut.Commits, if (commit == null) "Коммиты" else "Все коммиты") {
                        chooseRevision()
                    }
                if (commit == null && source is Api)
                    iconItem(Shortcut.Pipeline, "CI · " + review.ci) { go("CI") }
                HorizontalDivider()
                iconItem(
                    if (split) Shortcut.Unified else Shortcut.Split,
                    if (split) "Дифф в одну колонку" else "Сравнить рядом",
                ) {
                    switchColumns(!split)
                }
                iconItem(Shortcut.Tags, "Теги файла") { showTags = true }
                iconItem(
                    Shortcut.Single,
                    if (singleFile) "Показать все файлы" else "По одному файлу",
                ) {
                    switchFileMode(!singleFile)
                }
                iconItem(Shortcut.Wrap, if (wrap) "Горизонтальная прокрутка" else "Перенос строк") {
                    toggleWrap()
                }
                if (!singleFile) {
                    val collapse = feed.closed.size < feed.parts.size
                    iconItem(
                        if (collapse) Shortcut.Fold else Shortcut.Expand,
                        if (collapse) "Свернуть все файлы" else "Раскрыть все файлы",
                    ) {
                        foldFiles(collapse)
                    }
                }
                readingOptions()
                item("Предыдущий блок") { moveDiff(-1) }
                item("Следующий блок") { moveDiff(1) }
                item(
                    if (ignoreSpacing) "Показывать пробельные изменения"
                    else "Скрыть пробельные изменения"
                ) {
                    ignoreSpacing = !ignoreSpacing
                }
                val folded = foldedSections[fileIndex].orEmpty()
                item(if (folded.isEmpty()) "Свернуть все блоки" else "Раскрыть все блоки") {
                    foldedSections[fileIndex] =
                        if (folded.isEmpty()) feed.parsed(fileIndex).sections.toSet()
                        else emptySet()
                }
                item(if (resolved) "Скрыть решённые" else "Показать решённые") {
                    resolved = !resolved
                    prefs.edit().putBoolean("resolved", resolved).apply()
                }
                item("Следующий непросмотренный") { nextUnseen(fileIndex) }
            }
    }

    private var showTags by mutableStateOf(false)

    private fun chooseRevision() {
        if (commit != null) {
            restoreDiff?.invoke()
            return
        }
        switchReviewTab("Коммиты")
    }

    @Composable
    private fun Commits() {
        val api = source as? Api
        var retry by remember { mutableIntStateOf(0) }
        var failed by remember { mutableStateOf(false) }
        val e = entry
        LaunchedEffect(key, review.head, retry) {
            if (api == null || revisions != null) return@LaunchedEffect
            failed = false
            try {
                revisions = withContext(Dispatchers.IO) { api.revisions(e) }
            } catch (ex: CancellationException) {
                throw ex
            } catch (_: Exception) {
                failed = true
            }
        }
        val rows = revisions
        when {
            api == null -> Text("Коммиты доступны в GitLab и GitHub", Modifier.padding(12.dp))
            failed -> Cell("Не удалось загрузить коммиты · Повторить") { retry++ }
            rows == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
            rows.isEmpty() -> Text("Нет коммитов", Modifier.padding(12.dp))
            else ->
                LazyColumn(state = commitPosition) {
                    items(rows, key = { it.sha }) { rev ->
                        Column(
                            Modifier.fillMaxWidth()
                                .clickable(enabled = !busy) { chooseCommit(rev) }
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(rev.title, fontWeight = FontWeight.Bold)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    listOf(rev.author, requestAge(rev.date))
                                        .filter { it.isNotBlank() }
                                        .joinToString(" · "),
                                    Modifier.weight(1f),
                                    style = MaterialTheme.typography.labelMedium,
                                )
                                Text(
                                    rev.sha.take(8),
                                    fontFamily = FontFamily.Monospace,
                                    style = MaterialTheme.typography.labelMedium,
                                )
                            }
                        }
                        HorizontalDivider()
                    }
                }
        }
    }

    @Composable
    private fun Tool(label: String, action: () -> Unit) {
        val ink = LocalContentColor.current
        Box(
            Modifier.clickable(onClick = action).heightIn(min = 44.dp).padding(horizontal = 3.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                label,
                Modifier.border(
                        1.dp,
                        ink.copy(alpha = if (mode == 0) 1f else .45f),
                        androidx.compose.foundation.shape.RoundedCornerShape(6.dp),
                    )
                    .padding(horizontal = 9.dp, vertical = 5.dp),
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
            )
        }
    }

    private enum class Shortcut {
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
    private fun HeaderButton(icon: Shortcut, label: String, click: () -> Unit) {
        IconButton(onClick = click, modifier = Modifier.semantics { contentDescription = label }) {
            Glyph(icon)
        }
    }

    @Composable
    private fun Glyph(icon: Shortcut) {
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
    private fun MenuItems.iconItem(icon: Shortcut, label: String, action: () -> Unit) {
        DropdownMenuItem(
            text = { Text(label) },
            leadingIcon = { Glyph(icon) },
            onClick = {
                close()
                action()
            },
        )
    }

    @Composable
    private fun RowScope.ReviewShortcuts(cameraGap: Boolean = false) {
        if (screen == "Файл")
            HeaderButton(Shortcut.Search, "Найти в файле") { fileQuery = fileWord }
        if (cameraGap) Spacer(Modifier.weight(1f))
        if (review.files.isNotEmpty()) HeaderButton(Shortcut.Files, "Список файлов") { moveDiff(0) }
    }

    @Composable
    private fun AppearanceButton() {
        IconButton(
            onClick = { go("Aa") },
            modifier = Modifier.semantics { contentDescription = "Размер и оформление" },
        ) {
            Text("Aa", fontSize = 18.sp)
        }
    }

    private data class CameraSpace(val start: Dp, val height: Dp)

    @Composable
    private fun cameraSpace(): CameraSpace? {
        val density = LocalDensity.current
        val insets = WindowInsets.displayCutout
        val top = insets.getTop(density)
        if (
            top == 0 ||
                insets.getLeft(density, androidx.compose.ui.unit.LayoutDirection.Ltr) > 0 ||
                insets.getRight(density, androidx.compose.ui.unit.LayoutDirection.Ltr) > 0
        )
            return null
        val view = androidx.compose.ui.platform.LocalView.current
        val bounds =
            androidx.core.view.ViewCompat.getRootWindowInsets(view)
                ?.displayCutout
                ?.boundingRects
                ?.filter { it.top == 0 && it.bottom > 0 }
                .orEmpty()
        if (bounds.isEmpty()) return null
        val rtl =
            androidx.compose.ui.platform.LocalLayoutDirection.current ==
                androidx.compose.ui.unit.LayoutDirection.Rtl
        return with(density) {
            // Account for the outer margin, a gap at the cutout and three buttons per side.
            val left = bounds.minOf { it.left }.toDp() - 16.dp
            val right = (view.width - bounds.maxOf { it.right }).toDp() - 16.dp
            if (minOf(left, right) < 144.dp) return null
            CameraSpace(if (rtl) right else left, maxOf(48.dp, top.toDp()))
        }
    }

    @Composable
    private fun DiffTools(camera: CameraSpace?) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val slots = (maxWidth / 48.dp).toInt()
            val collapse = feed.closed.size < feed.parts.size
            Row(
                Modifier.fillMaxWidth().heightIn(min = camera?.height ?: 48.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = { back() }) {
                    Text("←", Modifier.semantics { contentDescription = "Назад" }, fontSize = 22.sp)
                }
                if (camera != null) {
                    if (!singleFile) FoldButton(collapse)
                    SplitButton()
                    Spacer(Modifier.weight(1f))
                } else {
                    if (slots >= 10) {
                        Column(Modifier.weight(1f).padding(start = 4.dp)) {
                            Text(
                                entry.key,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.labelMedium,
                            )
                            if (commit == null)
                                Text(
                                    (if (review.conflicts) "⚠ " else "") +
                                        seen.size +
                                        "/" +
                                        review.files.size +
                                        " · " +
                                        review.ci,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.labelSmall,
                                )
                        }
                    } else Spacer(Modifier.weight(1f))
                    if (slots >= 12 && source is Api && commit == null)
                        HeaderButton(Shortcut.Pipeline, "CI · " + review.ci) { go("CI") }
                    if (slots >= 9 && commit == null && review.threads.any { it.unresolved })
                        HeaderButton(Shortcut.Threads, "Нерешённые обсуждения") {
                            thread = ordered().first { it.unresolved }
                            go("Тред")
                        }
                    if (slots >= 8 && !singleFile) FoldButton(collapse)
                    if (slots >= 5) SplitButton()
                }
                HeaderButton(Shortcut.Files, "Список файлов") { moveDiff(0) }
                AppearanceButton()
                ReaderMenu()
            }
        }
    }

    @Composable
    private fun FoldButton(collapse: Boolean) {
        HeaderButton(
            if (collapse) Shortcut.Fold else Shortcut.Expand,
            if (collapse) "Свернуть все файлы" else "Раскрыть все файлы",
        ) {
            foldFiles(collapse)
        }
    }

    @Composable
    private fun SplitButton() {
        HeaderButton(
            if (split) Shortcut.Unified else Shortcut.Split,
            if (split) "Одна колонка" else "Сравнить рядом",
        ) {
            switchColumns(!split)
        }
    }

    private fun foldFiles(collapse: Boolean) {
        val next = feed.allClosed(collapse)
        scroll = LazyListState(next.starts[fileIndex])
        feed = next
    }

    @Composable
    private fun ReadingIndex(index: FileIndex?) {
        if (index == null) {
            if (showTags)
                LaunchedEffect(Unit) {
                    showTags = false
                    message = "Раскройте файл для просмотра тегов"
                }
            return
        }
        if (showTags) TagSheet(index)
        if (index.running) {
            val progress = index.progress
            val modifier =
                Modifier.fillMaxWidth().height(2.dp).semantics { contentDescription = index.stage }
            if (progress == null) LinearProgressIndicator(modifier = modifier)
            else LinearProgressIndicator(progress = { progress }, modifier = modifier)
        }
    }

    @Composable
    private fun MinimalHeader(camera: CameraSpace?) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = camera?.height ?: 48.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = { back() }) {
                Text("←", Modifier.semantics { contentDescription = "Назад" }, fontSize = 22.sp)
            }
            Text(
                pos.path.substringAfterLast('/') + " · " + pos.sha.take(8),
                if (camera != null) Modifier.width(camera.start - 96.dp) else Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            ReviewShortcuts(camera != null)
            AppearanceButton()
            ReaderMenu()
        }
    }

    @OptIn(ExperimentalFoundationApi::class)
    @Composable
    private fun Diff(dark: Boolean, mobileTabs: ReviewTabScroll?) {
        var range by remember(feed) { mutableStateOf<Pair<IntRange, Boolean>?>(null) }
        commit?.let { Cell(it.sha.take(8) + "  " + it.title + "   ×") { restoreDiff?.invoke() } }
        val server = gitlabWriter()
        LaunchedEffect(server, entry, review.head) {
            val e = entry
            if (server != null)
                try {
                    remoteDrafts = withContext(Dispatchers.IO) { server.serverDrafts(e) }
                } catch (ex: CancellationException) {
                    throw ex
                } catch (_: Exception) {
                    message = "Черновики GitLab недоступны"
                }
        }
        val pendingLines =
            remember(remoteDrafts, review, server) {
                if (server == null) emptyMap()
                else
                    remoteDrafts
                        .mapNotNull { row -> row.anchorFor(review)?.let { it to row } }
                        .groupBy { it.first.number }
            }
        val feedLayout = feed
        val colors = LocalCode.current
        LaunchedEffect(scroll, feedLayout) {
            snapshotFlow { feedLayout.fileAt(scroll.firstVisibleItemIndex) }
                .collect { fileIndex = it }
        }
        val visible by
            remember(scroll, feedLayout) {
                derivedStateOf(structuralEqualityPolicy()) {
                    val start = scroll.firstVisibleItemIndex
                    val end = scroll.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: start
                    feedLayout.fileAt(start)..feedLayout.fileAt(end)
                }
            }
        val tokenRows = remember(feedLayout, colors) { mutableStateMapOf<Int, Tokens>() }
        for (n in visible) if (n !in feedLayout.closed)
            key(n) {
                val part = feedLayout.parts[n]
                val parsed = syntaxRows(part.patch.path, diff = feedLayout.parsed(n).lines)
                SideEffect {
                    if (parsed.isNotEmpty() && tokenRows[n] !== parsed) tokenRows[n] = parsed
                }
                DisposableEffect(n, tokenRows) { onDispose { tokenRows.remove(n) } }
            }
        val byLine =
            remember(review.threads, resolved) {
                review.threads.filter { !it.done || resolved }.groupBy { it.anchor?.number }
            }
        val scale = LocalInterfaceScale.current
        val sp = font() / scale
        val horizontal = diffX
        val density = LocalDensity.current
        val index =
            if (fileIndex in feedLayout.closed || feedLayout.parts[fileIndex].image) null
            else {
                val part = feedLayout.parts[fileIndex]
                val left =
                    remember(part) { feedLayout.parsed(fileIndex).lines.none { it.new != null } }
                activeIndex(
                    if (left) review.base else review.head,
                    if (left) part.patch.old else part.patch.path,
                )
            }
        val space = with(density) { sp.sp.toDp() * 0.61f }
        val leading = space * 3
        val rule = ruleColor()
        val ink = LocalContentColor.current
        val soft =
            when {
                mode == 0 -> Color.Transparent
                mode == 2 -> colors.palette.header
                dark -> Color(0xff141414)
                else -> Color(0xfff1f1ed)
            }

        ReadingIndex(index)
        if (reanchor) Text("Нажмите на новый номер строки")
        HorizontalDivider()
        Column(Modifier.fillMaxSize()) {
            val focus =
                if (symbol == null) null
                else selected?.let { feedLayout.row(selectedFile, it.first) }
            val preview = previewScroll(scroll, focus)
            val widths =
                remember(preview, feedLayout, sp, wrap, tabWidth) {
                    VisibleWidths(preview, horizontal)
                }
            val lineHeight = pageLineHeight()
            if (horizontal.reveal && selected == null) {
                LaunchedEffect(preview) {
                    val current = preview.firstVisibleItemIndex
                    val height =
                        snapshotFlow { preview.layoutInfo.viewportSize.height }.first { it > 0 }
                    horizontal.reveal = false
                    preview.scrollToItem(current, -height / 4)
                }
            }
            LazyColumn(
                Modifier.weight(1f)
                    .codePan(wrap, widths)
                    .pageSwipes(paged, preview, scope, lineHeight, overlap, mobileTabs),
                userScrollEnabled = !paged,
                state = preview,
                contentPadding = previewSpace(preview, scroll),
            ) {
                feedLayout.visibleFiles.forEach { n ->
                    val part = feedLayout.parts[n]
                    stickyHeader(key = "header-$n") {
                        FileRow(n, true) { closeFile(n, n !in feed.closed) }
                    }
                    if (n in feedLayout.closed) return@forEach
                    if (part.image) {
                        item(key = "image-$n") { ImageDiff(part.patch) }
                        return@forEach
                    }
                    items(feedLayout.count(n), key = { i -> "code-$n-$i" }) { visual ->
                        val i = feedLayout.sourceAt(n, visual)
                        val other = feedLayout.sourceAt(n, visual, true)
                        val f = part.patch
                        val parsed = remember(part) { feedLayout.parsed(n) }
                        val l = parsed.lines[i]
                        if (
                            ignoreSpacing &&
                                i in parsed.spacing &&
                                pendingLines[l.old].isNullOrEmpty() &&
                                pendingLines[parsed.lines[other].new].isNullOrEmpty() &&
                                !(selectedFile == n && selected?.first == i) &&
                                byLine[l.old].isNullOrEmpty() &&
                                byLine[parsed.lines[other].new].isNullOrEmpty()
                        )
                            return@items
                        val folded = foldedSections[n].orEmpty()
                        val sections = parsed.sections
                        val tokens = tokenRows[n].orEmpty()
                        val gutter =
                            with(density) {
                                (sp - 2 / scale).sp.toDp() * (parsed.digits * 0.64f) + space + 2.dp
                            }

                        if (l.sign == '@') {
                            val ordinal = sections.binarySearch(i)
                            if (
                                !part.fullWidth &&
                                    !f.incomplete &&
                                    (ordinal > 0 ||
                                        !l.text.startsWith("@ -1,") && !l.text.startsWith("@ -1 "))
                            ) {
                                Btn(
                                    if (ordinal in part.expanded?.gaps.orEmpty()) "Скрыть контекст"
                                    else "↑ Контекст"
                                ) {
                                    context(n, ordinal)
                                }
                            }
                            Text(
                                (if (i in folded) "▸  " else "▾  ") +
                                    "@" +
                                    l.text +
                                    "   ·   ${sections.binarySearch(i)+1}/${sections.size}",
                                Modifier.fillMaxWidth()
                                    .clickable {
                                        foldedSections[n] =
                                            if (i in folded) folded - i else folded + i
                                    }
                                    .background(if (mode == 2) colors.palette.hunk else soft)
                                    .padding(vertical = 5.dp, horizontal = 6.dp),
                                style = MaterialTheme.typography.bodySmall,
                            )
                            HorizontalDivider()
                            return@items
                        }
                        if (
                            folded.isNotEmpty() &&
                                sections.getOrNull(-sections.binarySearch(i) - 2) in folded
                        )
                            return@items
                        fun backgroundFor(l: Line) =
                            when {
                                l.sign !in "+-" || mode == 0 -> Color.Transparent
                                mode == 1 && l.sign == '+' ->
                                    if (dark) Color(0xff151515) else Color(0xffe9e9e4)
                                mode == 1 -> if (dark) Color(0xff242424) else Color(0xffdeded8)
                                l.sign == '+' -> colors.palette.add
                                else -> colors.palette.del
                            }
                        val two = feedLayout.split && !part.fullWidth
                        val changes =
                            if (wordChanges && l.sign in "+-")
                                remember(part, i) {
                                    val row = part.pairs.rowOf(i)
                                    val oldRow = part.pairs.sourceAt(row)
                                    val newRow = part.pairs.sourceAt(row, true)
                                    if (oldRow == newRow) null
                                    else
                                        wordDiff(
                                            parsed.lines[oldRow].text,
                                            parsed.lines[newRow].text,
                                        )
                                }
                            else null
                        @Composable
                        fun RowScope.CodeCell(i: Int, side: Boolean?) {
                            val l = parsed.lines[i]
                            if (side != null && l.number(side) == null) {
                                Spacer(Modifier.weight(1f))
                                return
                            }
                            fun anchor(left: Boolean) =
                                Anchor(
                                    if (left) f.old else f.path,
                                    (if (left) l.old else l.new) ?: 0,
                                    left,
                                    l.text,
                                )
                            // One traversal target per line. Both gutter actions stay available to
                            // screen readers.
                            Row(
                                Modifier.weight(1f)
                                    .then(
                                        if (two) Modifier
                                        else
                                            Modifier.background(backgroundFor(l))
                                                .gutterRule(
                                                    gutter,
                                                    rule,
                                                    if (part.fullWidth) 1 else 2,
                                                )
                                    )
                                    .clearAndSetSemantics {
                                        val change =
                                            when (l.sign) {
                                                '+' -> "добавлено"
                                                '-' -> "удалено"
                                                else -> ""
                                            }
                                        contentDescription =
                                            listOfNotNull(
                                                    (if (side == true) l.old else l.new ?: l.old)
                                                        ?.toString(),
                                                    change,
                                                    l.text,
                                                )
                                                .filter(String::isNotBlank)
                                                .joinToString(" ")
                                        customActions = buildList {
                                            if (l.old != null && side != false)
                                                add(
                                                    CustomAccessibilityAction(
                                                        "Комментарий к старой строке ${l.old}"
                                                    ) {
                                                        edit(anchor(true))
                                                        true
                                                    }
                                                )
                                            if (l.new != null && side != true)
                                                add(
                                                    CustomAccessibilityAction(
                                                        "Комментарий к новой строке ${l.new}"
                                                    ) {
                                                        edit(anchor(false))
                                                        true
                                                    }
                                                )
                                        }
                                    }
                            ) {
                                for (left in
                                    if (side != null) listOf(side)
                                    else if (part.fullWidth) listOf(l.new == null)
                                    else listOf(true, false)) {
                                    val a = anchor(left)
                                    Text(
                                        if (a.number > 0) a.number.toString() else "",
                                        Modifier.width(gutter)
                                            .then(
                                                if (
                                                    range?.second == left &&
                                                        feedLayout.row(n, i) in
                                                            (range?.first ?: IntRange.EMPTY) &&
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
                                                    val top =
                                                        rows
                                                            .firstOrNull { it.index == origin }
                                                            ?.offset ?: return@awaitEachGesture
                                                    down.consume()
                                                    var end = i
                                                    var valid = true
                                                    try {
                                                        while (true) {
                                                            val event = awaitPointerEvent()
                                                            val change =
                                                                event.changes.singleOrNull()
                                                                    ?: break
                                                            if (
                                                                change.id != down.id ||
                                                                    change.isConsumed
                                                            )
                                                                break
                                                            change.consume()
                                                            val y = top + change.position.y
                                                            val hit =
                                                                rows.firstOrNull {
                                                                    y >= it.offset &&
                                                                        y < it.offset + it.size
                                                                }
                                                            val local =
                                                                (hit?.index ?: -1) - origin + visual
                                                            val j =
                                                                if (
                                                                    hit?.key == "code-$n-$local" &&
                                                                        local in
                                                                            0 until
                                                                                feedLayout.count(n)
                                                                )
                                                                    feedLayout.sourceAt(
                                                                        n,
                                                                        local,
                                                                        !left,
                                                                    )
                                                                else -1
                                                            valid =
                                                                parsed.lines
                                                                    .getOrNull(j)
                                                                    ?.number(left) != null &&
                                                                    parsed.sections.none {
                                                                        it in
                                                                            minOf(i, j)..maxOf(i, j)
                                                                    }
                                                            if (valid && end != j) {
                                                                end = j
                                                                val dest = feedLayout.row(n, j)
                                                                range =
                                                                    (minOf(origin, dest)..maxOf(
                                                                            origin,
                                                                            dest,
                                                                        )) to left
                                                            }
                                                            if (!change.pressed) {
                                                                val chosen =
                                                                    if (valid)
                                                                        f.commentRange(
                                                                            parsed.lines,
                                                                            i,
                                                                            end,
                                                                            left,
                                                                        )
                                                                    else null
                                                                if (chosen != null) edit(chosen)
                                                                else
                                                                    message =
                                                                        "Выберите строки одной стороны в одном фрагменте диффа"
                                                                break
                                                            }
                                                        }
                                                    } finally {
                                                        range = null
                                                    }
                                                }
                                            }
                                            .padding(end = space),
                                        textAlign = TextAlign.End,
                                        lineHeight = (sp * 1.43).sp,
                                        fontSize = (sp - 2 / scale).sp,
                                        fontFamily = FontFamily.Monospace,
                                    )
                                }
                                if (mode == 2) Spacer(Modifier.width(space))
                                else
                                    Text(
                                        l.sign.toString(),
                                        Modifier.width(if (two) space * 2 else leading),
                                        lineHeight = (sp * 1.43).sp,
                                        textAlign = TextAlign.Center,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = sp.sp,
                                    )
                                var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
                                val line = remember(l.text, tabWidth) { CodeLine(l.text, tabWidth) }
                                val marked =
                                    selected
                                        ?.takeIf { selectedFile == n && it.first == i }
                                        ?.second
                                        ?.takeIf { it.last < l.text.length }
                                        ?.let {
                                            line.display(it.first) until line.display(it.last + 1)
                                        }
                                if (
                                    horizontal.reveal &&
                                        selectedFile == n &&
                                        selected?.first == i &&
                                        (side == null || side == (l.new == null))
                                ) {
                                    RevealMatch(
                                        preview,
                                        feedLayout.row(n, i),
                                        horizontal,
                                        layout,
                                        marked,
                                        wrap,
                                    )
                                }
                                val text = buildAnnotatedString {
                                    append(line.text)
                                    paint(tokens[i], colors, line)
                                    markWords(line, changes, l.sign == '+', colors, mode)
                                    if (marked != null && marked.last < length)
                                        addStyle(
                                            SpanStyle(
                                                fontWeight = FontWeight.Bold,
                                                background =
                                                    if (mode == 2) ink else Color.Unspecified,
                                                color =
                                                    if (mode == 2)
                                                        MaterialTheme.colorScheme.background
                                                    else Color.Unspecified,
                                            ),
                                            marked.first,
                                            marked.last + 1,
                                        )
                                }
                                Text(
                                    text,
                                    Modifier.weight(1f)
                                        .codeScroll(
                                            wrap,
                                            widths,
                                            feedLayout.row(n, i),
                                            side == false,
                                        )
                                        .drawBehind {
                                            if (
                                                mode != 2 &&
                                                    marked != null &&
                                                    marked.last < line.text.length
                                            ) {
                                                layout
                                                    ?.getPathForRange(marked.first, marked.last + 1)
                                                    ?.let {
                                                        drawPath(
                                                            it,
                                                            ink,
                                                            style =
                                                                androidx.compose.ui.graphics
                                                                    .drawscope
                                                                    .Stroke(1.dp.toPx()),
                                                        )
                                                    }
                                            }
                                        }
                                        .pointerInput(l, tabWidth, side, n, i) {
                                            detectCodeTap { p ->
                                                val offset =
                                                    line.original(
                                                        layout?.getOffsetForPosition(p)
                                                            ?: return@detectCodeTap
                                                    )
                                                val match =
                                                    identifier.findAll(l.text).firstOrNull {
                                                        offset in it.range
                                                    } ?: return@detectCodeTap
                                                selectedFile = n
                                                selected = i to match.range
                                                word = match.value
                                                symbol = anchor(side ?: (l.new == null))
                                            }
                                        },
                                    style = codeTextStyle,
                                    fontSize = sp.sp,
                                    lineHeight = (sp * 1.43).sp,
                                    softWrap = wrap,
                                    onTextLayout = { layout = it },
                                )
                            }
                        }
                        Row(
                            Modifier.fillMaxWidth()
                                .then(
                                    if (two)
                                        Modifier.drawBehind {
                                            val x = size.width / 2f
                                            val right = parsed.lines[other]
                                            val half =
                                                androidx.compose.ui.geometry.Size(x, size.height)
                                            drawRect(
                                                if (l.old == null) soft else backgroundFor(l),
                                                size = half,
                                            )
                                            drawRect(
                                                if (right.new == null) soft
                                                else backgroundFor(right),
                                                Offset(x, 0f),
                                                half,
                                            )
                                            val g = gutter.roundToPx() - .5f
                                            if (l.old != null)
                                                drawLine(
                                                    rule,
                                                    Offset(g, 0f),
                                                    Offset(g, size.height),
                                                    1f,
                                                )
                                            if (right.new != null)
                                                drawLine(
                                                    rule,
                                                    Offset(x + g, 0f),
                                                    Offset(x + g, size.height),
                                                    1f,
                                                )
                                            drawLine(
                                                rule,
                                                Offset(x, 0f),
                                                Offset(x, size.height),
                                                strokeWidth = 1f,
                                            )
                                        }
                                    else Modifier
                                )
                        ) {
                            if (two) {
                                CodeCell(i, true)
                                CodeCell(other, false)
                            } else CodeCell(i, null)
                        }
                        val rightLine = parsed.lines[other]
                        if (pendingLines.isNotEmpty()) {
                            (pendingLines[l.old].orEmpty() + pendingLines[rightLine.new].orEmpty())
                                .distinctBy { it.second.id }
                                .forEach { (anchor, row) ->
                                    if (matches(f, l, anchor) || matches(f, rightLine, anchor))
                                        key(row.id) {
                                            DraftCard(row) { updated ->
                                                remoteDrafts =
                                                    remoteDrafts.mapNotNull {
                                                        if (it.id == row.id) updated else it
                                                    }
                                            }
                                        }
                                }
                        }
                        (byLine[l.old].orEmpty() + byLine[rightLine.new].orEmpty())
                            .distinctBy { it.id }
                            .filter { matches(f, l, it.anchor) || matches(f, rightLine, it.anchor) }
                            .forEach { t ->
                                val leftThread = t.anchor?.left == true
                                Box(
                                    Modifier.fillMaxWidth()
                                        .background(if (two) soft else Color.Transparent)
                                ) {
                                    Column(
                                        Modifier.align(
                                                if (leftThread) Alignment.TopStart
                                                else Alignment.TopEnd
                                            )
                                            .fillMaxWidth(if (two) .5f else 1f)
                                            .background(MaterialTheme.colorScheme.surface)
                                    ) {
                                        HorizontalDivider(color = LocalContentColor.current)
                                        Row(
                                            Modifier.fillMaxWidth()
                                                .clickable {
                                                    opened = if (opened == t.id) "" else t.id
                                                }
                                                .heightIn(min = 48.dp)
                                                .padding(8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Text(
                                                if (opened == t.id) "▾  " else "▸  ",
                                                fontSize = 18.sp,
                                            )
                                            Text(
                                                (if (t.done) "✓ " else "○ ") +
                                                    t.info(0).name +
                                                    (if (t.info(0).bot) " · Бот" else "") +
                                                    "   ",
                                                Modifier.widthIn(max = 112.dp),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                fontWeight = FontWeight.Bold,
                                            )
                                            Text(
                                                remember(t) { summary(t.notes.first()) },
                                                Modifier.weight(1f),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            Text(
                                                "  +" + (t.notes.size - 1),
                                                style = MaterialTheme.typography.labelMedium,
                                            )
                                        }
                                        HorizontalDivider()
                                        if (opened == t.id) Conversation(t)
                                    }
                                }
                            }
                        if (
                            visual == feedLayout.count(n) - 1 &&
                                part.expanded?.full != true &&
                                !part.fullWidth &&
                                !f.incomplete &&
                                sections.isNotEmpty()
                        ) {
                            Btn(
                                if (sections.size in part.expanded?.gaps.orEmpty())
                                    "Скрыть конец файла"
                                else "↓ До конца файла"
                            ) {
                                context(n, sections.size)
                            }
                        }
                    }
                }
            }
        }
        symbol?.let { a ->
            val f = feed.parts[selectedFile].patch
            val l = feed.parsed(selectedFile).lines[selected!!.first]
            val point = review.pointAt(entry.repo, a, selected!!.second.first)
            val sha = point.sha
            val current =
                if (index != null && sha == index.sha && a.path == index.path) index
                else activeIndex(sha, a.path)
            SymbolSheet(
                point,
                a,
                current,
                onDismiss = { symbol = null },
                onSide =
                    if (l.old != null && l.new != null) {
                        { left ->
                            symbol =
                                if (left) a.copy(left = true, path = f.old, number = l.old)
                                else a.copy(left = false, path = f.path, number = l.new)
                        }
                    } else null,
                onComment = {
                    symbol = null
                    edit(a)
                },
            )
        }
    }

    private fun Review.patchFor(sha: String, path: String) =
        files.firstOrNull { (if (sha == base) it.old else it.path) == path }

    private fun contents(
        patch: Patch?,
        left: Boolean,
        adapter: Source,
        e: Entry,
        prefix: String,
        sha: String,
        path: String,
    ): String {
        db.external.file(path)?.let {
            return it
        }
        val k = prefix + hash((if (adapter is Demo) "demo3" else "") + sha + path)
        fun valid(raw: String) =
            adapter !is Api || patch == null || patch.matchesRevision(raw.lines(), left)
        val cached = db.cache.load(k) as? String
        if (cached != null && valid(cached)) return cached
        val fresh = adapter.file(e, sha, path)
        check(valid(fresh)) { "Файл не совпадает с диффом. Обновите обзор." }
        db.cache.save(k, fresh)
        return fresh
    }

    var destinationColumn by mutableIntStateOf(-1)

    @Composable
    fun activeIndex(sha: String, path: String): FileIndex {
        val prefix = key
        val adapter = source
        val e = entry
        val local = if (screen == "Файл" && pos.sha == sha && pos.path == path) full else null
        val index =
            remember(prefix, sha, path) {
                indexes.obtain(prefix, sha, path) {
                    val patch = review.patchFor(sha, path)
                    val left = sha == review.base
                    val checker =
                        db.checker
                            .takeIf { it.canExecute() }
                            ?.let { file ->
                                { p: String, s: Map<String, String>, deps: Map<String, String> ->
                                    checkGo(file, p, s, deps)
                                }
                            }
                    FileIndex(
                        sha,
                        path,
                        db.indexes,
                        checker,
                        prefix,
                        adapter,
                        e,
                        db.external,
                        db.compiler,
                    ) {
                        if (it == path && local != null) local.joinToString("\n")
                        else
                            contents(
                                if (it == path) patch else null,
                                left,
                                adapter,
                                e,
                                prefix,
                                sha,
                                it,
                            )
                    }
                }
            }
        val scrolling = if (screen == "Дифф" && symbol == null) scroll else null
        LaunchedEffect(index, scrolling) {
            if (scrolling != null) {
                delay(180)
                snapshotFlow { scrolling.isScrollInProgress }.first { !it }
            }
            indexes.start(index)
        }
        return index
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun TagSheet(index: FileIndex) {
        val names = index.symbols?.names.orEmpty()
        CodeSheet(onDismiss = { showTags = false }) {
            BottomSheetDefaults.DragHandle(Modifier.align(Alignment.CenterHorizontally))
            var filter by remember { mutableStateOf("") }
            Text(
                if (index.path.startsWith("/@go/")) index.path.removePrefix("/@go/")
                else index.path + " · " + index.sha.take(10),
                Modifier.padding(12.dp),
            )
            if (index.restored) Text("Загружено из кэша", Modifier.padding(horizontal = 12.dp))
            if (index.failure.isNotEmpty()) Text(index.failure, Modifier.padding(12.dp))
            if (names.size > 8) Field(filter, "Поиск тега") { filter = it }
            if (names.isEmpty()) Text("Нет объявлений в файле", Modifier.padding(12.dp))
            if (!index.running) Btn("Обновить индекс") { indexes.start(index, force = true) }
            else IndexProgress(index)
            LazyColumn(Modifier.heightIn(max = 420.dp)) {
                items(names.filter { it.name.contains(filter, true) }) { tag ->
                    Cell(tag.name + "  ·  " + tag.line) {
                        showTags = false
                        if (screen == "Файл") {
                            fileQuery = null
                            fileWord = tag.name
                            target = tag.line - 1
                            destinationColumn = -1
                            revealFileTarget()
                        } else {
                            val e = entry
                            val adapter = source
                            val prefix = key
                            task({
                                contents(
                                        review.patchFor(index.sha, index.path),
                                        index.sha == review.base,
                                        adapter,
                                        e,
                                        prefix,
                                        index.sha,
                                        index.path,
                                    )
                                    .lines()
                            }) { lines ->
                                pos = Position(e.repo, index.sha, index.path, tag.line, 0)
                                fileWord = tag.name
                                fileQuery = null
                                full = lines
                                location = index.path + " · " + index.sha.take(10)
                                target = tag.line - 1
                                destinationColumn = -1
                                fileX = HorizontalPosition(reveal = true)
                                fileScroll = LazyListState(target)
                                go("Файл")
                            }
                        }
                    }
                }
            }
        }
    }

    @Composable
    fun IndexProgress(index: FileIndex) {
        var visible by remember(index) { mutableStateOf(false) }
        LaunchedEffect(index) {
            delay(180)
            visible = true
        }
        Row(
            Modifier.fillMaxWidth().heightIn(min = 36.dp).padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (visible) {
                Text(
                    index.stage,
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val progress = index.progress
                val bar = Modifier.width(80.dp).height(3.dp)
                val ink = LocalContentColor.current
                if (progress == null)
                    LinearProgressIndicator(bar, color = ink, trackColor = ink.copy(alpha = .15f))
                else
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = bar,
                        color = ink,
                        trackColor = ink.copy(alpha = .15f),
                    )
            }
        }
    }

    @Composable
    fun DefinitionPanel(
        point: Position,
        a: Anchor,
        index: FileIndex,
        fromDiff: Boolean,
        search: () -> Unit,
        dismiss: () -> Unit,
    ) {
        val adapter = source
        val request = entry
        val prefix = key
        val name = word
        val snapshot = review
        fun load(path: String) =
            contents(
                    snapshot.patchFor(point.sha, path),
                    point.sha == snapshot.base,
                    adapter,
                    request,
                    prefix,
                    point.sha,
                    path,
                )
                .lines()
        var chosen by remember(point) { mutableStateOf<GoImport?>(null) }
        LaunchedEffect(index, point, chosen) {
            indexes.start(index).join()
            if (adapter !is Demo) index.lookupLocal(point, a.quote, name)
            if (
                adapter !is Demo &&
                    point.path.endsWith(".go") &&
                    index.matches(point.line, a.quote) &&
                    index.resolve(point, a.quote, name).isEmpty() &&
                    index.symbols != null &&
                    db.checker.canExecute()
            ) {
                val dep = chosen ?: index.imported(point, a.quote, name)
                if (dep != null) index.lookup(scope, dep)
                else if (index.symbols?.expanded == false) indexes.start(index, packageFiles = true)
            }
        }
        val matches = index.matches(point.line, a.quote)
        val exact = index.resolve(point, a.quote, name)
        val dep = chosen ?: index.imported(point, a.quote, name)
        val targets =
            symbolTargets(
                exact,
                if (dep == null && matches) index.symbols?.names.orEmpty() else emptyList(),
                point.path,
                name,
            )
        val status =
            when {
                exact.isNotEmpty() -> ""
                index.offer?.first == dep && dep != null -> ""
                dep != null && index.importError.isNotEmpty() -> index.importError
                dep != null ->
                    "Определение в пакете " + dep.path.substringAfterLast('/') + " не найдено"
                index.failure.isNotEmpty() -> index.failure
                !matches -> "Исходная строка изменилась. Переход по позиции недоступен."
                targets.isEmpty() -> "Определение не найдено в доступных файлах."
                else -> ""
            }
        fun open(dst: Destination) {
            symbol = null
            fileSymbol = null
            task({ load(dst.path) }) { lines ->
                if (dst.line !in 1..lines.size) {
                    message = "Позиция вне файла"
                    return@task
                }
                if (screen == "Файл") {
                    visits.add(
                        FileVisit(
                            pos,
                            full,
                            destinationColumn,
                            target,
                            fileScroll,
                            fileX,
                            fileQuery,
                            fileWord,
                        )
                    )
                }
                fileWord = name
                fileQuery = null
                fileX = HorizontalPosition(reveal = true)
                fileScroll = LazyListState(dst.line - 1)
                pos = point.copy(path = dst.path, line = dst.line)
                full = lines
                location = dst.path + " · " + point.sha.take(10)
                target = dst.line - 1
                destinationColumn = dst.column
                if (screen != "Файл") go("Файл")
            }
        }
        SymbolChoices(
            point,
            index,
            status,
            targets,
            fromDiff,
            ::open,
            dep,
            if (matches && exact.isEmpty() && index.imported(point, a.quote, name) == null)
                index.unqualified(name)
            else emptyList(),
            { chosen = it },
        ) {
            if (fromDiff) search()
            else {
                dismiss()
                fileQuery = name
                fileWord = name
                target = point.line - 1
                revealFileTarget()
            }
        }
    }

    private fun revealFileTarget() {
        fileX = HorizontalPosition(reveal = true)
        fileScroll = LazyListState(target)
    }

    fun Anchor.label() =
        "$path · ${if(left)"base" else "head"} ${if(start>0) "$start–" else ""}$number"

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun Full(camera: CameraSpace?) {
        val index = activeIndex(pos.sha, pos.path)
        MinimalHeader(camera)
        ReadingIndex(index)
        fileSymbol?.let { p ->
            SymbolSheet(
                p,
                Anchor(p.path, p.line, p.sha == review.base, full[p.line - 1]),
                index,
                onDismiss = { fileSymbol = null },
            )
        }
        key(fileScroll) { FileContents() }
    }

    @Composable
    fun FileContents() {
        val colors = LocalCode.current
        val fileLines = full
        val tokens = syntaxRows(pos.path, fileLines)
        val horizontal = fileX
        val state = fileScroll
        val scale = LocalInterfaceScale.current
        val sp = font() / scale
        fileQuery?.let { query ->
            val hits by
                produceState(emptyList<Int>(), query, full) {
                    val lines = full
                    value =
                        withContext(Dispatchers.Default) {
                            if (query.isBlank()) emptyList()
                            else lines.indices.filter { lines[it].contains(query) }
                        }
                }
            Row(
                Modifier.fillMaxWidth().padding(start = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BasicTextField(
                    query,
                    { fileQuery = it },
                    Modifier.weight(1f).heightIn(min = 44.dp).semantics {
                        contentDescription = "Найти в файле"
                    },
                    singleLine = true,
                    textStyle =
                        MaterialTheme.typography.bodyMedium.copy(
                            color = LocalContentColor.current,
                            fontFamily = FontFamily.Monospace,
                        ),
                    cursorBrush = SolidColor(LocalContentColor.current),
                    decorationBox = { inner ->
                        Box(contentAlignment = Alignment.CenterStart) {
                            if (query.isEmpty()) Text("Найти…")
                            inner()
                        }
                    },
                )
                Text(
                    "${hits.indexOf(target)+1} / ${hits.size}",
                    style = MaterialTheme.typography.labelMedium,
                )
                for (dir in listOf(-1, 1)) IconButton(
                    enabled = hits.isNotEmpty(),
                    onClick = {
                        target =
                            if (dir > 0) hits.firstOrNull { it > target } ?: hits.first()
                            else hits.lastOrNull { it < target } ?: hits.last()
                        fileWord = query
                        destinationColumn = -1
                        revealFileTarget()
                    },
                    modifier =
                        Modifier.semantics {
                            contentDescription = if (dir > 0) "Следующее" else "Предыдущее"
                        },
                ) {
                    Text(if (dir > 0) "↓" else "↑", fontSize = 22.sp)
                }
                IconButton(
                    onClick = { fileQuery = null },
                    modifier = Modifier.semantics { contentDescription = "Закрыть поиск" },
                ) {
                    Text("×", fontSize = 24.sp)
                }
            }
        }
        HorizontalDivider()
        val preview = previewScroll(state, fileSymbol?.line?.minus(1))
        val widths = remember(preview, sp, wrap, tabWidth) { VisibleWidths(preview, horizontal) }
        val digits = fileLines.size.toString().length
        val rule = ruleColor()
        val space = with(LocalDensity.current) { sp.sp.toDp() * 0.61f }
        val numberStyle = codeTextStyle.copy(fontSize = sp.sp)
        val measurer = rememberTextMeasurer()
        val numberWidth =
            with(LocalDensity.current) {
                measurer.measure("0".repeat(digits), numberStyle).size.width.toDp()
            }
        val lineHeight = pageLineHeight()
        Column(Modifier.fillMaxSize()) {
            LazyColumn(
                Modifier.weight(1f)
                    .codePan(wrap, widths)
                    .pageSwipes(paged, preview, scope, lineHeight, overlap),
                userScrollEnabled = !paged,
                state = preview,
                contentPadding = previewSpace(preview, state),
            ) {
                itemsIndexed(fileLines) { i, s ->
                    val line = remember(s, tabWidth) { CodeLine(s, tabWidth) }
                    var marked: IntRange? = null
                    val text = buildAnnotatedString {
                        append(line.text)
                        paint(tokens[i], colors, line)
                        if (i == target) {
                            val col =
                                if (destinationColumn >= 0 && i == pos.line - 1)
                                    s.toByteArray()
                                        .take(destinationColumn)
                                        .toByteArray()
                                        .decodeToString()
                                        .length
                                else s.indexOf(fileWord)
                            if (col >= 0 && fileWord.isNotEmpty() && s.startsWith(fileWord, col)) {
                                marked = line.display(col) until line.display(col + fileWord.length)
                                addStyle(
                                    SpanStyle(
                                        fontWeight = FontWeight.Bold,
                                        color =
                                            if (mode == 2) MaterialTheme.colorScheme.surface
                                            else Color.Unspecified,
                                        background =
                                            if (mode == 2) MaterialTheme.colorScheme.onSurface
                                            else Color.Unspecified,
                                    ),
                                    line.display(col),
                                    line.display(col + fileWord.length),
                                )
                            }
                        }
                    }
                    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
                    if (i == target && horizontal.reveal)
                        RevealMatch(preview, i, horizontal, layout, marked, wrap)
                    Row(
                        Modifier.fillMaxWidth()
                            .clearAndSetSemantics { contentDescription = "${i+1} $s" }
                            .then(
                                if (i == target) Modifier.border(1.dp, LocalContentColor.current)
                                else Modifier
                            )
                            .padding(horizontal = 3.dp)
                            .gutterRule(numberWidth + space, rule)
                            .padding(vertical = 3.dp)
                    ) {
                        Text(
                            (i + 1).toString(),
                            Modifier.width(numberWidth + space * 2).padding(end = space * 2),
                            textAlign = TextAlign.End,
                            fontSize = sp.sp,
                            lineHeight = (sp * 1.43).sp,
                            style = codeTextStyle,
                            softWrap = false,
                        )
                        Text(
                            text,
                            Modifier.weight(1f).codeScroll(wrap, widths, i).pointerInput(
                                s,
                                tabWidth,
                                i,
                            ) {
                                detectCodeTap { tap ->
                                    val offset =
                                        line.original(
                                            layout?.getOffsetForPosition(tap)
                                                ?: return@detectCodeTap
                                        )
                                    val match =
                                        identifier.findAll(s).firstOrNull { offset in it.range }
                                            ?: return@detectCodeTap
                                    word = match.value
                                    fileSymbol = pos.copy(line = i + 1, offset = match.range.first)
                                }
                            },
                            softWrap = wrap,
                            onTextLayout = { layout = it },
                            fontSize = sp.sp,
                            lineHeight = (sp * 1.43).sp,
                            style = codeTextStyle,
                        )
                    }
                }
            }
        }
    }

    fun ordered() =
        review.threads.sortedWith(
            compareBy(
                { t ->
                    review.files
                        .indexOfFirst { it.path == t.anchor?.path || it.old == t.anchor?.path }
                        .let { if (it < 0) Int.MAX_VALUE else it }
                },
                { it.anchor?.number },
            )
        )

    private fun discussionFile(a: Anchor) =
        review.files.indexOfFirst { it.path == a.path || (a.left && it.old == a.path) }

    private fun jumpToDiscussion(t: Discussion) {
        val a = t.anchor ?: return
        val i = discussionFile(a)
        val n =
            if (i < 0) -1 else feed.parsed(i).lines.indexOfFirst { matches(review.files[i], it, a) }
        if (n < 0) {
            message = "Строка недоступна в текущем диффе"
            return
        }
        if (t.done) resolved = true
        if (screen == "Тред" && stack.lastOrNull() == "Дифф") back()
        jump(i, n)
        opened = t.id
    }

    @Composable
    private fun ThreadContext(t: Discussion) {
        val a = t.anchor ?: return
        val idx = remember(review.files, a) { discussionFile(a) }
        if (idx < 0) return
        var extra by remember(a) { mutableIntStateOf(0) }
        val lines = remember(feed, idx) { feed.parsed(idx).lines }
        val rows = remember(lines, a, extra) { lines.threadContext(a, extra) }
        if (rows.isEmpty()) return
        val style = LocalCode.current
        val colors = style.palette
        val tokens = syntaxRows(a.path, diff = rows)
        val shape = RoundedCornerShape(6.dp)
        val digits = rows.maxOf { maxOf(it.old ?: 0, it.new ?: 0) }.toString().length
        Column(
            Modifier.fillMaxWidth()
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
                .clickable { jumpToDiscussion(t) }
                .padding(4.dp)
                .horizontalScroll(rememberScrollState())
                .width(IntrinsicSize.Max)
        ) {
            for ((index, row) in rows.withIndex()) {
                val n = row.number(a.left)
                val target = n != null && n in (a.start.takeIf { it > 0 } ?: a.number)..a.number
                val bg =
                    when {
                        mode != 2 -> Color.Transparent
                        row.sign == '+' -> colors.add
                        row.sign == '-' -> colors.del
                        target -> colors.hunk
                        else -> Color.Transparent
                    }
                val old = row.old?.toString().orEmpty().padStart(digits)
                val new = row.new?.toString().orEmpty().padStart(digits)
                val marker = if (mode == 2) " " else row.sign.toString()
                val code = remember(row.text, tabWidth) { CodeLine(row.text, tabWidth) }
                val text = buildAnnotatedString {
                    append(if (target) "›" else " ")
                    append("$old $new $marker ")
                    val offset = length
                    append(code.text)
                    paint(tokens[index], style, code, offset)
                }
                Text(
                    text,
                    Modifier.fillMaxWidth().background(bg).padding(vertical = 2.dp),
                    fontFamily = FontFamily.Monospace,
                    fontWeight = if (target) FontWeight.Bold else FontWeight.Normal,
                    fontSize = (if (size > 0) size.coerceAtMost(14) else 13).sp,
                    softWrap = false,
                )
            }
        }
        Row {
            if (
                remember(rows, extra, lines) { lines.threadContext(a, extra + 10).size > rows.size }
            )
                Btn("Ещё строки") { extra += 10 }
            if (extra > 0) Btn("Свернуть код") { extra = 0 }
        }
    }

    @Composable
    private fun InlineReply(t: Discussion, close: () -> Unit) {
        val existing = drafts.firstOrNull { it.sha == review.head && it.reply == t.id }
        val d = existing ?: Draft(review.head, t.anchor, t.id)
        val focus = remember { FocusRequester() }
        OutlinedTextField(
            value = d.body,
            onValueChange = { body ->
                val rest = drafts.filterNot { it.sha == review.head && it.reply == t.id }
                drafts =
                    if (body.isEmpty()) rest else rest + d.copy(body = body, cursor = body.length)
                persistDrafts()
            },
            modifier = Modifier.fillMaxWidth().focusRequester(focus),
            placeholder = {
                Text(if ("Comment" in review.actions) "Ответить…" else "Локальный черновик")
            },
            minLines = 2,
            maxLines = 8,
        )
        LaunchedEffect(Unit) { focus.requestFocus() }
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (gitlabWriter() != null)
                TextButton(
                    enabled = d.body.isNotBlank(),
                    onClick = { confirm(d, "Add to review") },
                ) {
                    Text("В ревью")
                }
            if ("Comment" in review.actions)
                ActionButton("Отправить", primary = true, enabled = d.body.isNotBlank()) {
                    confirm(d, "Comment")
                }
            Btn("Свернуть", close)
        }
    }

    @OptIn(ExperimentalLayoutApi::class)
    @Composable
    fun Threads() {
        var selection by remember(key) { mutableStateOf("Все") }
        var events by remember(key) { mutableStateOf(true) }
        val rows =
            remember(review.threads, review.events, events, showAllThreads, selection) {
                (review.threads +
                        if (events && selection == "Все") review.events.orEmpty() else emptyList())
                    .filter {
                        it.matchesScope(selection, id.substringAfterLast(' '), showAllThreads)
                    }
                    .sortedBy { it.metadata?.firstOrNull()?.createdAt.orEmpty() }
            }
        Section("Обсуждения")
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            listOf("Все", "Мои", "Нерешённые", "Упоминания", "Боты").forEach { label ->
                Btn(if (label == selection) "✓ $label" else label) { selection = label }
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "Всего ${review.threads.size} · Нерешённых ${review.threads.count{it.unresolved}}",
                Modifier.weight(1f),
                style = MaterialTheme.typography.labelMedium,
            )
            Text("События", style = MaterialTheme.typography.labelMedium)
            Checkbox(events, { events = it }, enabled = selection == "Все")
            Text("Решённые", style = MaterialTheme.typography.labelMedium)
            Checkbox(showAllThreads, { showAllThreads = it }, enabled = selection == "Все")
        }
        if (rows.isEmpty()) Text("Здесь пока нет обсуждений", Modifier.padding(12.dp))
        for (t in rows.take(threadLimit)) {
            key(t.id) {
                HorizontalDivider()
                if (t.id.startsWith("event:")) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
                        Author(t.info(0))
                        Markdown(t.notes.first())
                    }
                } else
                    Column(
                        Modifier.fillMaxWidth()
                            .clickable {
                                thread = t
                                go("Тред")
                            }
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            (if (t.done) "✓ " else "○ ") +
                                (t.anchor?.label()
                                    ?: t.outdated?.let { it.label() + " · Устаревшая версия" }
                                    ?: "Общий комментарий"),
                            style = MaterialTheme.typography.labelMedium,
                        )
                        ThreadContext(t)
                        Author(t.info(0))
                        Reactions(t, 0)
                        Markdown(
                            t.notes.first().substringAfter(" · "),
                            context = suggestionContext(t.anchor, t.info(0)),
                        )
                        var expanded by remember { mutableStateOf(false) }
                        var replying by remember { mutableStateOf(false) }
                        if (expanded) for (i in 1 until t.notes.size) Note(t, i)
                        FlowRow(Modifier.fillMaxWidth()) {
                            if (t.notes.size > 1)
                                Btn(
                                    if (expanded) "Скрыть ответы" else "Ответы · ${t.notes.size-1}"
                                ) {
                                    expanded = !expanded
                                }
                            if (!replying)
                                Btn(
                                    if (
                                        drafts.any {
                                            it.sha == review.head &&
                                                it.reply == t.id &&
                                                it.body.isNotBlank()
                                        }
                                    )
                                        "Черновик ответа"
                                    else "Ответить"
                                ) {
                                    replying = true
                                }
                            if (t.anchor != null) Btn("К строке") { jumpToDiscussion(t) }
                            if (t.resolve)
                                Btn(if (t.done) "Переоткрыть" else "Решить") {
                                    confirm(
                                        Draft(review.head, reply = t.id),
                                        if (t.done) "Reopen" else "Resolve",
                                    )
                                }
                            Btn("Тред") {
                                thread = t
                                go("Тред")
                            }
                        }
                        if (replying) InlineReply(t) { replying = false }
                    }
            }
        }
        if (rows.size > threadLimit) Btn("Ещё обсуждения") { threadLimit += 10 }
        HorizontalDivider()
    }

    @Composable
    fun Conversation(t: Discussion) {
        if (screen == "Тред") ThreadContext(t)
        t.notes.indices.forEach { Note(t, it) }
        drafts
            .firstOrNull { it.reply == t.id && it.sha == review.head && it.body.isNotBlank() }
            ?.let {
                Section("Черновик ответа")
                Markdown(it.body, Modifier.padding(10.dp), suggestionContext(t.anchor))
            }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (screen != "Тред") {
                ActionButton("Ответить", Modifier.weight(1f)) { edit(t.anchor, t.id) }
                Btn("Открыть тред") {
                    thread = t
                    go("Тред")
                }
            } else {
                if (t.anchor != null)
                    ActionButton("К строке", Modifier.weight(1f)) { jumpToDiscussion(t) }
                if (t.resolve)
                    ActionButton(if (t.done) "Переоткрыть" else "Решить", Modifier.weight(1f)) {
                        confirm(
                            Draft(review.head, reply = t.id),
                            if (t.done) "Reopen" else "Resolve",
                        )
                    }
            }
        }
    }

    @Composable
    fun ThreadScreen(t: Discussion) {
        val active = ordered().filter { it.unresolved }
        val i = active.indexOf(t)
        Column(Modifier.fillMaxSize()) {
            key(t.id) {
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                    Conversation(t)
                }
            }
            HorizontalDivider(color = LocalContentColor.current)
            Row(
                Modifier.fillMaxWidth().padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (i > 0) Btn("‹ Пред.") { thread = active[i - 1] }
                ActionButton("Ответить", Modifier.weight(1f), primary = true) {
                    edit(t.anchor, t.id)
                }
                if (i >= 0 && i < active.lastIndex) Btn("След. ›") { thread = active[i + 1] }
            }
        }
    }

    @Composable
    fun Editor() {
        val d = draft ?: return
        val focus = remember { FocusRequester() }
        var preview by remember { mutableStateOf(false) }
        var remote by remember { mutableStateOf(false) }
        var quote by remember { mutableStateOf(false) }
        var discard by remember { mutableStateOf(false) }
        val history = remember { mutableListOf<TextFieldValue>() }
        fun change(value: TextFieldValue) {
            if (value.text != editing.text) {
                if (history.size >= 50) history.removeAt(0)
                history.add(editing)
            }
            editing = value
            save()
        }
        d.anchor?.let { a ->
            val discussion = review.threads.firstOrNull { it.id == d.reply }
            val parent = discussion?.notes?.lastOrNull()
            Cell(
                (if (quote) "▾ " else "▸ ") +
                    a.label() +
                    if (parent != null) " · " + discussion.info(discussion.notes.lastIndex).name
                    else ""
            ) {
                quote = !quote
            }
            if (quote)
                Column(
                    Modifier.heightIn(max = 140.dp)
                        .verticalScroll(rememberScrollState())
                        .padding(8.dp)
                ) {
                    if (parent != null)
                        Markdown(
                            parent.substringAfter(" · "),
                            context =
                                suggestionContext(a, discussion.info(discussion.notes.lastIndex)),
                        )
                    else
                        Text(
                            a.quote.lines().joinToString("\n") { CodeLine(it, tabWidth).text },
                            fontFamily = FontFamily.Monospace,
                        )
                }
        }
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Btn(if (preview) "Редактировать" else "Просмотр") {
                    preview = !preview
                    remote = false
                }
                if (preview && source is Api)
                    Btn(
                        if (remote) "Локально"
                        else if ((source as Api).gh) "На GitHub" else "На GitLab"
                    ) {
                        remote = !remote
                    }
                Spacer(Modifier.weight(1f))
                if (!preview && history.isNotEmpty())
                    Btn("Отменить ввод") {
                        history.removeLastOrNull()?.let {
                            editing = it
                            save()
                        }
                    }
                Options { item("Удалить черновик") { discard = true } }
            }
            HorizontalDivider()
            Box(Modifier.weight(1f).fillMaxWidth()) {
                if (preview && remote) RemoteMarkdown(editing.text, suggestionContext(d.anchor))
                else if (preview)
                    Markdown(
                        editing.text,
                        Modifier.verticalScroll(rememberScrollState()).padding(12.dp),
                        suggestionContext(d.anchor),
                    )
                else {
                    BasicTextField(
                        editing,
                        ::change,
                        Modifier.fillMaxSize().padding(12.dp).focusRequester(focus),
                        textStyle =
                            MaterialTheme.typography.bodyLarge.copy(
                                color = LocalContentColor.current
                            ),
                        cursorBrush = SolidColor(LocalContentColor.current),
                        decorationBox = { inner ->
                            if (editing.text.isEmpty())
                                Text(
                                    "Напишите комментарий…",
                                    color = LocalContentColor.current.copy(alpha = .65f),
                                )
                            inner()
                        },
                    )
                    LaunchedEffect(Unit) { focus.requestFocus() }
                }
            }
            HorizontalDivider()
            if (!preview && !shortWindow()) {
                Bar {
                    val tick = 96.toChar().toString()
                    val anchor = d.anchor
                    if (anchor != null && !anchor.left && d.reply.isEmpty())
                        Btn("Правка") {
                            val fence =
                                tick.repeat(
                                    maxOf(
                                        3,
                                        (Regex("`+").findAll(anchor.quote).maxOfOrNull {
                                            it.value.length
                                        } ?: 0) + 1,
                                    )
                                )
                            val range =
                                if (source is Api && !(source as Api).gh && anchor.start > 0)
                                    ":-${anchor.number - anchor.start}+0"
                                else ""
                            val prefix =
                                editing.text.trimEnd().let {
                                    if (it.isEmpty()) "" else it + "\n\n"
                                } + fence + "suggestion" + range + "\n"
                            change(
                                TextFieldValue(
                                    prefix + anchor.quote + "\n" + fence,
                                    TextRange(prefix.length, prefix.length + anchor.quote.length),
                                )
                            )
                        }
                    for ((name, pair) in
                        mapOf(
                            "Код" to (tick to tick),
                            "Блок" to ("$tick$tick$tick\n" to "\n$tick$tick$tick"),
                            "Цитата" to ("> " to ""),
                            "Список" to ("- " to ""),
                            "Ссылка" to ("[" to "](https://)"),
                        )) {
                        Btn(name) {
                            val a = editing.selection.min
                            val b = editing.selection.max
                            val s = editing.text
                            change(
                                TextFieldValue(
                                    s.replaceRange(
                                        a,
                                        b,
                                        pair.first + s.substring(a, b) + pair.second,
                                    ),
                                    TextRange(b + pair.first.length),
                                )
                            )
                        }
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val current = d.sha == review.head
                val allowed = reviewAction in review.actions
                Text(
                    when {
                        !current -> "Изменения обновились"
                        !allowed -> "Только локально"
                        editing.text.isBlank() -> "Markdown"
                        else -> "Черновик сохранён"
                    },
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.labelMedium,
                )
                if (
                    allowed &&
                        current &&
                        reviewAction == "Comment" &&
                        gitlabWriter() != null &&
                        editing.text.isNotBlank()
                )
                    Btn("В ревью") { confirm(d, "Add to review") }
                if (allowed && current)
                    ActionButton(
                        if (reviewAction == "Comment") "Отправить" else reviewAction,
                        primary = true,
                        enabled = editing.text.isNotBlank(),
                    ) {
                        confirm(d, reviewAction)
                    }
                else ActionButton("Готово") { back() }
            }
        }
        if (discard)
            AlertDialog(
                onDismissRequest = { discard = false },
                title = { Text("Удалить черновик?") },
                confirmButton = {
                    Btn("Удалить") {
                        dropDraft()
                        back()
                    }
                },
                dismissButton = { Btn("Отмена") { discard = false } },
            )
    }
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

private val LocalHiddenBars = compositionLocalOf { 0 }

@Composable
private fun ApplyBars(bars: WindowInsetsControllerCompat, hidden: Int) {
    val view = androidx.compose.ui.platform.LocalView.current
    val current by rememberUpdatedState(hidden)
    DisposableEffect(bars, view) {
        val previous = bars.systemBarsBehavior
        val listener =
            android.view.ViewTreeObserver.OnWindowFocusChangeListener { focused ->
                if (focused && current != 0) bars.hide(current)
            }
        view.viewTreeObserver.addOnWindowFocusChangeListener(listener)
        onDispose {
            if (view.viewTreeObserver.isAlive)
                view.viewTreeObserver.removeOnWindowFocusChangeListener(listener)
            bars.systemBarsBehavior = previous
        }
    }
    LaunchedEffect(bars, hidden) {
        val visible = WindowInsetsCompat.Type.systemBars() and hidden.inv()
        if (visible != 0) bars.show(visible)
        if (hidden != 0) {
            bars.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            bars.hide(hidden)
        }
    }
}

// Compose popups and modal sheets have their own window and system bar policy.
@Composable
internal fun OverlayBars() {
    val hidden = LocalHiddenBars.current
    if (hidden == 0 || android.os.Build.VERSION.SDK_INT < 30) return
    val view = androidx.compose.ui.platform.LocalView.current
    DisposableEffect(view, hidden) {
        fun apply() {
            view.windowInsetsController?.let { controller ->
                controller.systemBarsBehavior =
                    android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                controller.hide(hidden)
            }
        }
        val listener = android.view.ViewTreeObserver.OnWindowFocusChangeListener { if (it) apply() }
        view.viewTreeObserver.addOnWindowFocusChangeListener(listener)
        apply()
        onDispose {
            if (view.viewTreeObserver.isAlive)
                view.viewTreeObserver.removeOnWindowFocusChangeListener(listener)
        }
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

// Keep visible rows aligned. A long line outside the viewport must not enable scrolling.
private class VisibleWidths(list: LazyListState, val position: HorizontalPosition) {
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
private fun Modifier.codePan(wrap: Boolean, widths: VisibleWidths): Modifier {
    if (wrap) return this
    val pan = rememberScrollableState { delta ->
        val old = widths.offset
        val next = (old - delta).coerceIn(0f, widths.limit.toFloat())
        widths.position.requested = next
        old - next
    }
    return scrollable(pan, Orientation.Horizontal, enabled = widths.limit > 0)
}

private fun Modifier.codeScroll(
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
private suspend fun PointerInputScope.detectCodeTap(onTap: (Offset) -> Unit) {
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
