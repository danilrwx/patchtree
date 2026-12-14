package dev.inkpatch

internal data class GoImport(val path: String, val symbol: String)

internal fun goImport(lines: List<String>, line: String, offset: Int, name: String): GoImport? {
    val alias =
        Regex("""([\w]+)\s*\.\s*$""").find(line.take(offset))?.groupValues?.get(1) ?: return null
    val spec = Regex("""(?:import\s+)?(?:(\w+)\s+)?["`]([\w./~-]+)["`]""")
    for (raw in lines) {
        val m = spec.matchEntire(raw.substringBefore("//").trim()) ?: continue
        val path = m.groupValues[2]
        if (path.split('/').any { it.isEmpty() || it == "." || it == ".." }) continue
        val declared = m.groupValues[1]
        val tail = path.substringAfterLast('/')
        val inferred =
            if (tail.matches(Regex("""v\d+""")))
                path.substringBeforeLast('/').substringAfterLast('/')
            else tail.substringBefore(".v")
        if (declared.ifEmpty { tail } == alias || declared.isEmpty() && inferred == alias)
            return GoImport(path, name)
    }
    return null
}

internal fun moduleDirectory(file: String, dep: String, load: (String) -> String): String? {
    fun module(dir: String): String? {
        val text =
            try {
                load(dir + "go.mod")
            } catch (e: java.io.IOException) {
                return null
            } catch (e: IllegalStateException) {
                return null
            }
        return Regex("""(?m)^module\s+"?([^"\s]+)""").find(text)?.groupValues?.get(1)
    }
    var dir = file.substringBeforeLast('/', "")
    while (true) {
        val prefix = if (dir.isEmpty()) "" else "$dir/"
        val mod = module(prefix)
        if (mod != null) {
            if (dep == mod) return dir
            if (dep.startsWith("$mod/")) return prefix + dep.removePrefix("$mod/")
            if (dir.isNotEmpty() && mod.endsWith("/$dir")) {
                val root = mod.removeSuffix("/$dir")
                if (dep.startsWith("$root/")) {
                    val relative = dep.removePrefix("$root/")
                    val sibling = relative.substringBefore('/')
                    if (module("$sibling/") == "$root/$sibling") return relative
                }
            }
            return null
        }
        if (dir.isEmpty()) return null
        dir = dir.substringBeforeLast('/', "")
    }
}

internal fun workspaceDirectory(dep: String, load: (String) -> String): String? {
    val work =
        try {
            load("go.work")
        } catch (e: IllegalStateException) {
            return null
        }
    val paths =
        Regex("""(?m)^[ \t]*(?:use[ \t]+)?\./([\w./-]+)[ \t]*$""").findAll(work).map {
            it.groupValues[1]
        }
    for (dir in paths.take(32)) {
        if (dir.split('/').any { it.isBlank() || it == "." || it == ".." }) continue
        val mod =
            try {
                load("$dir/go.mod")
            } catch (e: IllegalStateException) {
                continue
            }
        val name = Regex("""(?m)^module\s+"?([^"\s]+)""").find(mod)?.groupValues?.get(1) ?: continue
        if (dep == name || dep.startsWith("$name/")) return dir + dep.removePrefix(name)
    }
    return null
}

private val builtinNames =
    ("bool byte complex64 complex128 error float32 float64 int int8 int16 int32 int64 rune string uint uint8 uint16 uint32 uint64 uintptr any comparable append cap clear close complex copy delete imag len make max min new panic print println real recover true false iota nil")
        .split(' ')
        .toSet()

internal fun builtinImport(name: String) =
    if (name in builtinNames) GoImport("builtin", name) else null

internal fun dotImports(lines: List<String>, name: String): List<GoImport> {
    val spec = Regex("""(?:import\s+)?\.\s+["`]([\w./~-]+)["`]""")
    return lines.mapNotNull { line ->
        val path =
            spec.matchEntire(line.substringBefore("//").trim())?.groupValues?.get(1)
                ?: return@mapNotNull null
        if (path.split('/').any { it.isBlank() || it == "." || it == ".." }) null
        else GoImport(path, name)
    }
}
