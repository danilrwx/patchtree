package dev.inkpatch

import java.io.File
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import org.json.JSONArray
import org.json.JSONObject

internal data class ModuleRequest(val module: String, val version: String, val pkg: String) {
    val root
        get() = "$module@$version"

    val standard
        get() = module == "go" && version.startsWith("go")

    val dir
        get() = "/@go/" + root + if (standard) "/$pkg" else pkg.removePrefix(module)
}

private fun escapeModule(value: String) =
    value.replace(Regex("[A-Z]")) { "!" + it.value.lowercase() }

internal fun indexPrefix(prefix: String, sha: String, path: String) =
    if (path.startsWith("/@go/")) "public-" + hash(path) else prefix + hash("$sha:$path")

private val excluded =
    Regex(
        """_(?:windows|plan9|js|wasip1|aix|darwin|dragonfly|freebsd|netbsd|openbsd|solaris|android|ios|386|arm|arm64|loong64|mips\w*|ppc\w*|riscv64|s390x|wasm)(?:_|\.)"""
    )

private fun includeFile(name: String) =
    name.endsWith(".go") && !name.endsWith("_test.go") && !excluded.containsMatchIn(name)

internal class ExternalPackages(
    private val cache: Disk,
    private val binary: File,
    private val fetch: (String, Int) -> ByteArray = ::publicGet,
) {
    fun resolve(text: String, pkg: String): ModuleRequest? {
        val raw = runGo(binary, text.toByteArray(), "module", pkg)
        if (raw == "null") return null
        val data = JSONObject(raw)
        return ModuleRequest(data.getString("module"), data.getString("version"), pkg)
    }

    private fun key(dir: String) = "public-" + hash(dir)

    fun cached(req: ModuleRequest) = File(cache.dir, key(req.dir)).exists()

    fun file(path: String): String? {
        if (!path.startsWith("/@go/")) return null
        val k = key(path)
        (cache.load(k) as? String)?.let {
            return it
        }
        val dir = path.substringBeforeLast('/')
        if (!path.startsWith("/@go/go@go")) {
            return (cache.load(key(dir)) as? Map<*, *>)?.get(path) as? String
                ?: error("Загрузите пакет заново")
        }
        val tag = path.substringAfter("/@go/go@").substringBefore('/')
        val rel = path.substringAfter("/@go/go@$tag/")
        require(
            tag.matches(Regex("""go1\.\d+(?:\.\d+)?""")) &&
                rel.matches(Regex("""[\w/.-]+""")) &&
                ".." !in rel
        )
        val code =
            fetch("https://raw.githubusercontent.com/golang/go/$tag/src/$rel", 4000000)
                .decodeToString()
        cache.save(k, code)
        return code
    }

    fun paths(dir: String): List<String>? {
        if (!dir.startsWith("/@go/")) return null
        return when (val data = cache.load(key(dir))) {
            is Map<*, *> -> data.keys.filterIsInstance<String>()
            is List<*> -> data.filterIsInstance<String>()
            else -> emptyList()
        }
    }

    fun download(req: ModuleRequest) {
        if (cached(req)) return
        if (req.standard) {
            val raw =
                fetch(
                    "https://api.github.com/repos/golang/go/contents/src/${req.pkg}?ref=${req.version}",
                    2000000,
                )
            val paths =
                JSONArray(raw.decodeToString())
                    .objects()
                    .map { it.getString("name") }
                    .filter { includeFile(it) }
                    .map { req.dir + "/" + it }
            check(paths.isNotEmpty()) { "В пакете нет файлов Go" }
            cache.save(key(req.dir), ArrayList(paths))
            return
        }
        val archiveKey = "archive-" + hash(req.root)
        val bytes =
            cache.load(archiveKey) as? ByteArray
                ?: fetch(
                        "https://proxy.golang.org/" +
                            escapeModule(req.module) +
                            "/@v/" +
                            escapeModule(req.version) +
                            ".zip",
                        32000000,
                    )
                    .also { cache.save(archiveKey, it) }
        val files = JSONObject(runGo(binary, bytes, "package", req.dir.removePrefix("/@go/")))
        check(!files.has("error")) { "Не удалось прочитать пакет Go" }
        val sources = hashMapOf<String, String>()
        for (name in files.keys()) sources[req.dir + "/" + name] = files.getString(name)
        cache.save(key(req.dir), sources)
    }
}

private fun publicGet(address: String, limit: Int): ByteArray {
    var url = URL(address)
    repeat(3) {
        val c = url.openConnection() as HttpsURLConnection
        try {
            c.instanceFollowRedirects = false
            c.connectTimeout = 10000
            c.readTimeout = 25000
            if (c.responseCode in 300..399 && url.host == "proxy.golang.org") {
                val next = URL(c.getHeaderField("Location"))
                require(next.protocol == "https" && next.host == "storage.googleapis.com")
                url = next
                return@repeat
            }
            check(c.responseCode == 200) { "Не удалось получить пакет · HTTP ${c.responseCode}" }
            val out = java.io.ByteArrayOutputStream()
            c.inputStream.use { input ->
                val buf = ByteArray(32768)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    check(out.size() + n <= limit) { "Превышен размер пакета" }
                    out.write(buf, 0, n)
                }
            }
            return out.toByteArray()
        } finally {
            c.disconnect()
        }
    }
    error("Слишком много перенаправлений")
}
