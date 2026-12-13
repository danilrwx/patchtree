package dev.inkpatch

private val generatedPath =
    Regex(
        """(^|/)(go\.sum|package-lock\.json|yarn\.lock|pnpm-lock\.yaml|Cargo\.lock|vendor/)|\.pb\.go$|(^|/)zz_generated|\.generated\.|\.min\.(js|css)$|\.map$"""
    )

internal class DiffPart(val patch: Patch, val expanded: Expanded? = null) {
    val generated =
        patch.generated ||
            generatedPath.containsMatchIn(patch.path) ||
            patch.diff.take(2048).contains("DO NOT EDIT")
    val image =
        patch.incomplete &&
            patch.extension in setOf(".png", ".jpg", ".jpeg", ".webp", ".gif", ".bmp", ".avif")
    val count =
        if (image) 1
        else
            expanded?.rows?.lines?.size
                ?: if (patch.diff.isEmpty()) 0 else patch.diff.count { it == '\n' } + 1
    val fullWidth =
        patch.oneSided ||
            patch.diff.startsWith("@@ -0,0 +1") ||
            patch.diff.startsWith("@@ -1,") &&
                patch.diff.substringBefore('\n').contains(" +0,0 @@") ||
            patch.diff.startsWith("@@ -1 +0,0 @@")
    val pairs = SplitRows(patch.diff, count, expanded?.rows?.lines)
    val fingerprint = patch.fingerprint
    val stats = patch.lineStats()
}

// Build only integer offsets while loading the MR, without parsing or keeping source text.
internal class SplitRows(diff: String, count: Int, lines: List<Line>? = null) {
    private val source = IntArray(count)
    private val right = IntArray(count)
    private val visual = IntArray(count)
    var size = 0
        private set

    init {
        var offset = 0
        var oldCount = 0
        var newCount = 0
        fun flush() {
            for (k in 0 until maxOf(oldCount, newCount)) {
                val row = size + k
                if (k >= oldCount) source[row] = right[row]
                if (k >= newCount) right[row] = source[row]
            }
            size += maxOf(oldCount, newCount)
            oldCount = 0
            newCount = 0
        }
        // Like alignHunk in src/diff.ts, collect each contiguous change block.
        // A missing-final-newline marker must not break a replacement in two.
        for (i in 0 until count) {
            val sign = lines?.get(i)?.sign ?: diff.getOrNull(offset)
            if (lines == null) offset = diff.indexOf('\n', offset) + 1
            when (sign) {
                '-' -> {
                    visual[i] = size + oldCount
                    source[size + oldCount++] = i
                }
                '+' -> {
                    visual[i] = size + newCount
                    right[size + newCount++] = i
                }
                '\\' -> visual[i] = if (i > 0) visual[i - 1] else 0
                else -> {
                    flush()
                    source[size] = i
                    right[size] = i
                    visual[i] = size++
                }
            }
        }
        flush()
    }

    fun sourceAt(row: Int, newSide: Boolean = false) = if (newSide) right[row] else source[row]

    fun rowOf(line: Int) = visual[line]
}

internal class ParsedPatch(val lines: List<Line>) {
    val spacing by lazy { spacingChanges() }
    val sections by lazy { lines.indices.filter { lines[it].sign == '@' } }
    val digits by lazy {
        maxOf(3, (lines.maxOfOrNull { maxOf(it.old ?: 0, it.new ?: 0) } ?: 0).toString().length)
    }
}

// Only expanded code is cached. Keep at least the current file, even for one oversized patch.
internal class ParsedPatches {
    private val cache = LinkedHashMap<Int, ParsedPatch>(8, 0.75f, true)
    private var rows = 0

    fun get(index: Int, part: DiffPart): ParsedPatch {
        cache[index]?.let {
            return it
        }
        val value = ParsedPatch(part.patch.lines())
        rows += value.lines.size
        cache[index] = value
        while (cache.size > 1 && (cache.size > 6 || rows > 3000)) {
            val first = cache.entries.first()
            rows -= first.value.lines.size
            cache.remove(first.key)
        }
        return value
    }
}

// Every file contributes a header. Closed files contribute no code rows.
internal class DiffLayout(
    val parts: List<DiffPart>,
    val closed: Set<Int>,
    private val cache: ParsedPatches = ParsedPatches(),
    val onlyFile: Int? = null,
    val split: Boolean = false,
) {
    fun replaced(file: Int, part: DiffPart) =
        DiffLayout(parts.toMutableList().apply { set(file, part) }, closed, cache, onlyFile, split)

    fun parsed(file: Int) = parts[file].expanded?.rows ?: cache.get(file, parts[file])

    val visibleFiles = onlyFile?.let { it..it } ?: parts.indices
    val starts = IntArray(parts.size)

    init {
        var row = 0
        for (i in visibleFiles) {
            starts[i] = row++
            if (i !in closed) row += count(i)
        }
    }

    fun fileAt(row: Int): Int {
        onlyFile?.let {
            return it
        }
        val i = starts.binarySearch(row)
        return if (i >= 0) i else (-i - 2).coerceAtLeast(0)
    }

    fun count(file: Int) = if (split) parts[file].pairs.size else parts[file].count

    fun sourceAt(file: Int, local: Int, newSide: Boolean = false) =
        if (split && local >= 0) parts[file].pairs.sourceAt(local, newSide) else local

    fun row(file: Int, line: Int) =
        starts[file] + 1 + if (split) parts[file].pairs.rowOf(line) else line

    fun foldGroup(group: Set<Int>, close: Boolean) =
        DiffLayout(parts, if (close) closed + group else closed - group, cache, onlyFile, split)

    fun allClosed(close: Boolean) =
        DiffLayout(parts, if (close) parts.indices.toSet() else emptySet(), cache, onlyFile, split)

    fun columns(enabled: Boolean) = DiffLayout(parts, closed, cache, onlyFile, enabled)

    fun withViewed(seen: Set<String>, foldViewed: Boolean = true) =
        DiffLayout(
            parts,
            parts.indices
                .filter { parts[it].generated || (foldViewed && parts[it].fingerprint in seen) }
                .toSet(),
            cache,
            onlyFile,
            split,
        )

    fun showing(file: Int?): DiffLayout {
        require(file == null || file in parts.indices)
        return if (file == onlyFile) this else DiffLayout(parts, closed, cache, file, split)
    }

    fun setClosed(file: Int, close: Boolean) = if ((file in closed) == close) this else toggle(file)

    fun remap(first: Int, next: DiffLayout): Int {
        val file = fileAt(first)
        val local = if (file in next.closed) 0 else first - starts[file]
        if (local == 0 || split == next.split) return next.starts[file] + local
        return next.row(file, sourceAt(file, local - 1))
    }

    fun toggle(file: Int) =
        DiffLayout(
            parts,
            if (file in closed) closed - file else closed + file,
            cache,
            onlyFile,
            split,
        )
}

// Compare only lines with explicit coordinates on the requested side.
internal fun Patch.matchesRevision(lines: List<String>, left: Boolean): Boolean {
    val sign = if (left) '-' else '+'
    return lines().all { row ->
        val number = row.number(left)
        row.sign != sign ||
            number == null ||
            lines.getOrNull(number - 1) == row.text.removeSuffix("\r")
    }
}

internal fun Review.pointAt(repo: String, anchor: Anchor, offset: Int) =
    Position(repo, if (anchor.left) base else head, anchor.path, anchor.number, offset)

internal fun ParsedPatch.firstMatch(query: String): Pair<Int, IntRange>? {
    if (query.isBlank()) return null
    lines.forEachIndexed { index, line ->
        if (line.old != null || line.new != null) {
            val at = line.text.indexOf(query, ignoreCase = true)
            if (at >= 0) return index to (at until at + query.length)
        }
    }
    return null
}

internal fun readingAnchor(height: Int, header: Int) =
    header + (height - header).coerceAtLeast(0) / 4

internal fun revealX(left: Float, right: Float, width: Int): Float {
    if (width <= 0 || right <= width) return 0f
    return (left - ((width - (right - left)) / 2).coerceAtLeast(0f)).coerceAtLeast(0f)
}
