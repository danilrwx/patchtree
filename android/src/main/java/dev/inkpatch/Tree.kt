package dev.inkpatch

internal data class TreeRow(val path: String, val depth: Int, val file: Int? = null)

internal fun Review.fileTree(
    query: String,
    closed: Set<String>,
    include: (Int) -> Boolean = { true },
): List<TreeRow> = buildList {
    val folders = mutableSetOf<String>()
    for (i in files.indices.sortedBy { files[it].path }) {
        if (!include(i)) continue
        val patch = files[i]
        if (
            query.isNotBlank() &&
                !patch.path.contains(query, true) &&
                !patch.old.contains(query, true) &&
                !patch.diff.contains(query, true)
        )
            continue
        val path = patch.path
        var depth = 0
        var hidden = false
        for (slash in path.indices) if (path[slash] == '/') {
            val dir = path.substring(0, slash)
            if (folders.add(dir)) add(TreeRow(dir, depth))
            if (query.isBlank() && dir in closed) {
                hidden = true
                break
            }
            depth++
        }
        if (!hidden) add(TreeRow(path, depth, i))
    }
}

internal val Patch.extension
    get() =
        path.substringAfterLast('/').substringAfterLast('.', "").lowercase().let {
            if (it.isBlank()) "Без расширения" else ".$it"
        }

internal data class TreeFilter(
    val hidden: Set<String> = emptySet(),
    val changed: Boolean = false,
    val viewed: Boolean = true,
    val deleted: Boolean = true,
) {
    fun matches(part: DiffPart, seen: Set<String>) =
        part.patch.extension !in hidden &&
            (viewed || part.fingerprint !in seen) &&
            (deleted ||
                !(part.patch.deleted || part.patch.diff.substringBefore('\n').contains(" +0,0 @@")))
}
