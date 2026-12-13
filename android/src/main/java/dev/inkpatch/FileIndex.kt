package dev.inkpatch

import androidx.compose.runtime.*
import java.io.Serializable
import kotlinx.coroutines.*

// Bound simultaneous source loads and native Go processes on memory-constrained readers.
@OptIn(ExperimentalCoroutinesApi::class)
private val indexWorker = Dispatchers.IO.limitedParallelism(1)

data class Symbols(val refs: List<Usage>, val names: List<Tag>, val expanded: Boolean) :
    Serializable

private data class CachedSymbols(val symbols: Symbols, val warning: String) : Serializable

// Reader-owned jobs survive navigation between the diff, symbol sheet and source.
class IndexPool(private val scope: CoroutineScope, private val disk: Disk) {
    private val entries = LinkedHashMap<String, FileIndex>(16, 0.75f, true)

    fun obtain(prefix: String, sha: String, path: String, create: () -> FileIndex): FileIndex {
        val key = indexPrefix(prefix, sha, path)
        entries[key]?.let {
            return it
        }
        val index = create()
        entries[key] = index
        while (entries.size > 4) {
            val oldest = entries.entries.firstOrNull { !it.value.running } ?: break
            entries.remove(oldest.key)
        }
        return index
    }

    fun clear(prefix: String = "", persistent: Boolean = true) {
        val iterator = entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (entry.key.startsWith(prefix)) {
                entry.value.cancel()
                iterator.remove()
            }
        }
        if (persistent) disk.clear(prefix)
    }

    fun start(index: FileIndex, packageFiles: Boolean = false, force: Boolean = false) =
        index.start(scope, packageFiles, force)
}

class FileIndex
internal constructor(
    val sha: String,
    val path: String,
    private val disk: Disk,
    private val checker: ((String, Map<String, String>, Map<String, String>) -> List<Usage>)?,
    private val prefix: String,
    private val adapter: Source,
    private val entry: Entry,
    private val external: ExternalPackages? = null,
    private val compiler: Compiler? = null,
    private val load: (String) -> String,
) {
    var stage by mutableStateOf("Открываю $path")
    var progress by mutableStateOf<Float?>(null)
    var symbols by mutableStateOf<Symbols?>(null)
    var failure by mutableStateOf("")
    var running by mutableStateOf(true)
    private var lines by mutableStateOf(emptyList<String>(), referentialEqualityPolicy())
    private val indexKey = indexPrefix(prefix, "focused-v4:$sha", path)

    private var pending: Job? = null
    private var pendingPackage = false
    var restored by mutableStateOf(false)
        private set

    private var previous: Job? = null

    fun cancel() {
        previous?.cancel()
        pending?.cancel()
    }

    fun start(scope: CoroutineScope, packageFiles: Boolean = false, force: Boolean = false): Job {
        val expand = packageFiles || (force && symbols?.expanded == true)
        val current = pending
        if (
            current != null &&
                !force &&
                (current.isActive || symbols != null) &&
                (!expand || pendingPackage || symbols?.expanded == true)
        )
            return current
        if (current?.isActive == true && force) return current
        previous = current
        pendingPackage = expand
        val job =
            scope.launch {
                current?.join()
                previous = null
                build(expand, force)
            }
        pending = job
        return job
    }

    private suspend fun build(packageFiles: Boolean, force: Boolean) {
        if (!force && symbols != null && (!packageFiles || symbols!!.expanded)) return
        if (force) {
            resolvedImports.clear()
            lookedUp.clear()
        }
        restored = false
        running = true
        progress = null
        failure = ""
        try {
            symbols =
                withContext(indexWorker) {
                    stage = "Чтение кэша"
                    val cached =
                        if (force || symbols != null) null
                        else
                            when (val value = disk.load(indexKey)) {
                                is CachedSymbols -> value
                                is Symbols -> CachedSymbols(value, "")
                                else -> null
                            }
                    if (lines.isEmpty()) {
                        if (cached == null) stage = "Чтение файла · " + path.substringAfterLast('/')
                        lines = load(path).lines()
                    }
                    ensureActive()
                    if (cached != null && (!packageFiles || cached.symbols.expanded)) {
                        failure = cached.warning
                        restored = true
                        return@withContext cached.symbols
                    }
                    val code = lines.joinToString("\n")
                    stage = "Разбор · " + path.substringAfterLast('/')
                    val names = tags(path, lines)
                    val sources = linkedMapOf(path to code)
                    if (packageFiles) {
                        stage = "Список файлов пакета"
                        val paths =
                            external?.paths(path.substringBeforeLast('/', ""))?.filter {
                                it != path
                            } ?: adapter.siblings(entry, sha, path)
                        val selected = paths.take(32)
                        if (paths.size > selected.size)
                            failure = "Пакет прочитан частично · 32 из ${paths.size}"
                        var size = code.length
                        for ((i, other) in selected.withIndex()) {
                            ensureActive()
                            progress = i.toFloat() / selected.size
                            stage = "${i+1} из ${selected.size} · " + other.substringAfterLast('/')
                            val text =
                                try {
                                    load(other)
                                } catch (e: Exception) {
                                    if (e is CancellationException) throw e
                                    failure = "Часть файлов недоступна"
                                    continue
                                }
                            size += text.length
                            if (size > 4000000) {
                                failure = "Крупный пакет прочитан частично"
                                break
                            }
                            sources[other] = text
                        }
                    }
                    ensureActive()
                    progress = null
                    stage = "Проверка типов · файлов: ${sources.size}"
                    val refs =
                        if (path.endsWith(".go")) {
                            if (checker != null) checker.invoke(path, sources, emptyMap())
                            else {
                                failure = "Модуль Go недоступен"
                                emptyList()
                            }
                        } else if (compiler?.supports(path) == true) {
                            compiler.index(path, code, null, load)
                        } else emptyList()
                    ensureActive()
                    for (ref in refs) {
                        if (
                            ref.target.path != path ||
                                ref.target.line != ref.row ||
                                ref.target.column != ref.start
                        )
                            continue
                        val line = lines.getOrNull(ref.row - 1) ?: continue
                        val bytes = line.toByteArray()
                        if (ref.end > bytes.size) continue
                        val name = bytes.decodeToString(ref.start, ref.end)
                        if (name != "_") names.add(Tag(name, ref.row))
                    }
                    val imported =
                        if (force) emptyList()
                        else
                            symbols?.refs.orEmpty().filter {
                                it.target.path.substringBeforeLast('/', "") !=
                                    path.substringBeforeLast('/', "")
                            }
                    val result =
                        Symbols(
                            imported + refs,
                            names.distinct().sortedBy { it.line },
                            packageFiles,
                        )
                    if (!path.endsWith(".go") || checker != null) {
                        synchronized(disk) {
                            ensureActive()
                            disk.save(indexKey, CachedSymbols(result, failure))
                        }
                    }
                    result
                }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failure =
                when (e) {
                    is java.io.IOException -> "Нет доступа к файлу или модулю Go"
                    is IllegalStateException -> e.message ?: "Ошибка индексации"
                    else -> "Не удалось построить индекс"
                }
            if (symbols == null && lines.isNotEmpty())
                symbols =
                    withContext(Dispatchers.Default) {
                        Symbols(emptyList(), tags(path, lines), false)
                    }
        } finally {
            running = false
            progress = null
        }
    }

    private val lookedUp = mutableSetOf<Pair<Int, Int>>()

    internal suspend fun lookupLocal(point: Position, text: String, name: String) {
        val engine = compiler ?: return
        val request = point.line to point.offset
        if (
            !engine.supports(path) ||
                !matches(point.line, text) ||
                resolve(point, text, name).isNotEmpty() ||
                request in lookedUp ||
                symbols == null
        )
            return
        running = true
        stage = "Поиск в зависимостях"
        try {
            val usages =
                withContext(indexWorker) {
                    engine.index(path, lines.joinToString("\n"), point, load)
                }
            val base = symbols ?: return
            val updated = base.copy(refs = (base.refs + usages).distinct())
            symbols = updated
            lookedUp.add(request)
            if (updated != base)
                withContext(indexWorker) {
                    synchronized(disk) { disk.save(indexKey, CachedSymbols(updated, failure)) }
                }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failure = e.message ?: "Не удалось открыть зависимости"
        } finally {
            running = false
        }
    }

    internal fun unqualified(name: String) =
        if (path.endsWith(".go") && name.firstOrNull()?.isUpperCase() == true)
            dotImports(lines, name)
        else emptyList()

    internal fun imported(p: Position, text: String, name: String) =
        if (path.endsWith(".go") && matches(p.line, text))
            goImport(lines, text, p.offset, name) ?: builtinImport(name)
        else null

    private val resolvedImports = mutableSetOf<GoImport>()

    internal var offer by mutableStateOf<Pair<GoImport, ModuleRequest>?>(null)
    var importError by mutableStateOf("")

    private fun directory(dep: GoImport, approved: ModuleRequest?): String? {
        val provider = external ?: return moduleDirectory(path, dep.path, load)
        var request: ModuleRequest? = null
        if (path.startsWith("/@go/go@go")) {
            val version = path.substringAfter("/@go/go@go").substringBefore('/')
            request = provider.resolve("go $version\n", dep.path)?.takeIf { it.standard }
        } else if (path.startsWith("/@go/")) {
            val module = path.substringAfter("/@go/").substringBefore('@')
            if (dep.path == module || dep.path.startsWith("$module/"))
                request =
                    ModuleRequest(
                        module,
                        path.substringAfter("/@go/").substringAfter('@').substringBefore('/'),
                        dep.path,
                    )
        } else {
            var mod: String? = null
            val local =
                moduleDirectory(path, dep.path) { file ->
                    load(file).also { if (mod == null) mod = it }
                }
            if (local != null) return local
            request = mod?.let { provider.resolve(it, dep.path) }
        }
        val req = request ?: return null
        if (req.version.endsWith("-000000000000")) return workspaceDirectory(dep.path, load)
        if (!provider.cached(req)) {
            if (!req.standard) {
                offer = dep to req
                if (req != approved) return null
            }
            stage = "Загрузка · " + req.root
            provider.download(req)
        }
        offer = null
        return req.dir
    }

    internal fun lookup(scope: CoroutineScope, dep: GoImport, approved: ModuleRequest? = null) {
        if (checker == null || dep in resolvedImports) return
        val current = pending
        pending =
            scope.launch {
                current?.join()
                val base = symbols ?: return@launch
                if (dep in resolvedImports) return@launch
                running = true
                offer = null
                importError = ""
                stage = "Поиск модуля · " + dep.path.substringAfterLast('/')
                try {
                    val next =
                        withContext(indexWorker) {
                            val dir = directory(dep, approved) ?: return@withContext null
                            val prefix = if (dir.isEmpty()) "" else "$dir/"
                            val key = dep.symbol.lowercase()
                            val hintKey = "public-declarations-" + hash(dir)
                            val shared = dir.startsWith("/@go/")
                            val hints = hashMapOf<String, String>()
                            if (shared)
                                (disk.load(hintKey) as? Map<*, *>)?.forEach { (n, f) ->
                                    if (n is String && f is String) hints[n] = f
                                }
                            val preferred = hints[dep.symbol]
                            val paths =
                                (external?.paths(dir)
                                        ?: adapter.siblings(entry, sha, prefix + ".go"))
                                    .sortedBy {
                                        val stem =
                                            it.substringAfterLast('/')
                                                .removeSuffix(".go")
                                                .replace("_", "")
                                                .lowercase()
                                        when {
                                            it == preferred -> -2
                                            stem == "types" && key == "file" -> -1
                                            stem == key -> 0
                                            stem == "types" -> 1
                                            stem == "path" && dep.path == "path/filepath" -> 0
                                            stem == "file" && dep.path == "os" -> 0
                                            stem == "builtin" -> 0
                                            stem.startsWith(key) || key.startsWith(stem) -> 1
                                            stem == dir.substringAfterLast('/') -> 2
                                            else -> 3
                                        }
                                    }
                                    .take(if (dir.startsWith("/@go/")) 256 else 32)
                            val sources = linkedMapOf(path to lines.joinToString("\n"))
                            var size = 0
                            val decl =
                                Regex(
                                    """(?m)^(?:type|func|var|const)\s+${Regex.escape(dep.symbol)}\b"""
                                )
                            for ((i, file) in paths.withIndex()) {
                                ensureActive()
                                stage = "${i+1} из ${paths.size} · " + file.substringAfterLast('/')
                                progress = i.toFloat() / paths.size
                                val code = load(file)
                                size += code.length
                                if (size > 4000000) break
                                sources[file] = code
                                if (shared)
                                    for (tag in tags(file, code.lines())) hints[tag.name] = file
                                if (decl.containsMatchIn(code)) break
                            }
                            ensureActive()
                            stage = "Проверка типов · " + dep.symbol
                            progress = null
                            val refs =
                                checker
                                    .invoke(path, sources, mapOf(dep.path to dir.ifEmpty { "." }))
                                    .filter { it.target.path.substringBeforeLast('/', "") == dir }
                            val result = base.copy(refs = (base.refs + refs).distinct())
                            synchronized(disk) {
                                ensureActive()
                                if (shared) disk.save(hintKey, hints)
                                disk.save(indexKey, CachedSymbols(result, failure))
                            }
                            result
                        }
                    if (next != null) symbols = next
                    if (next != null) resolvedImports.add(dep)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    importError =
                        (e as? IllegalStateException)?.message
                            ?: ("Не удалось загрузить пакет " + dep.path.substringAfterLast('/'))
                } finally {
                    running = false
                    progress = null
                }
            }
    }

    fun sourceLine(number: Int) = lines.getOrNull(number - 1).orEmpty()

    fun matches(row: Int, text: String) = lines.getOrNull(row - 1) == text

    fun resolve(p: Position, text: String, name: String): List<Destination> {
        if (!matches(p.line, text)) return emptyList()
        return resolvePoint(p, text, name, symbols?.refs.orEmpty())
    }
}
