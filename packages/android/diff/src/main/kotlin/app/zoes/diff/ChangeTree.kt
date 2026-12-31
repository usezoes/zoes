package app.zoes.diff

import app.zoes.wire.GitFile

/** The two lists of the Changes screen. */
enum class ChangeSection(val title: String) {
    STAGED("Staged"),
    CHANGES("Not staged");

    fun holds(file: GitFile): Boolean = if (this == STAGED) file.staged else file.unstaged
}

/** One row of the Changes list; `key` holds across refreshes. */
sealed interface ChangeRow {
    val key: String
    val section: ChangeSection

    data class Header(override val section: ChangeSection, val folded: Boolean) : ChangeRow {
        override val key get() = section.name
    }

    /** A folder of the tree view; `label` may span a chain of single-folder folders. */
    data class Folder(override val section: ChangeSection, val path: String, val label: String, val depth: Int, val open: Boolean) : ChangeRow {
        override val key get() = "${section.name}:$path"
    }

    data class File(override val section: ChangeSection, val file: GitFile, val depth: Int) : ChangeRow {
        override val key get() = "${section.name}:${file.path}"
    }
}

/** A header per section that holds files, then those flat or as a tree. `folded` holds the keys of the headers and folders shut. */
fun changeRows(files: List<GitFile>, tree: Boolean, folded: Set<String>): List<ChangeRow> = buildList {
    for (section in ChangeSection.entries) {
        val held = files.filter(section::holds)
        if (held.isEmpty()) continue
        val header = ChangeRow.Header(section, section.name in folded)
        add(header)
        when {
            header.folded -> Unit
            tree -> addTree(held, base = "", depth = 0, section, folded)
            else -> held.mapTo(this) { ChangeRow.File(section, it, 0) }
        }
    }
}

/** Folders first, each chain of single-folder folders merged into one row, then the files directly under `base`. */
private fun MutableList<ChangeRow>.addTree(files: List<GitFile>, base: String, depth: Int, section: ChangeSection, folded: Set<String>) {
    val (nested, leaves) = files.partition { it.path.indexOf('/', base.length) >= 0 }
    for ((dir, held) in nested.groupBy { it.path.substring(base.length, it.path.indexOf('/', base.length)) }.toSortedMap()) {
        var path = "$base$dir/"
        while (true) path += (sharedDir(held, path) ?: break) + "/"
        val row = ChangeRow.Folder(section, path, path.substring(base.length, path.length - 1), depth, open = "${section.name}:$path" !in folded)
        add(row)
        if (row.open) addTree(held, path, depth + 1, section, folded)
    }
    leaves.mapTo(this) { ChangeRow.File(section, it, depth) }
}

/** The folder every file continues into below `base`, if they share one. */
private fun sharedDir(files: List<GitFile>, base: String): String? =
    files.map { it.path.substring(base.length).substringBefore('/', missingDelimiterValue = "") }.distinct().singleOrNull()?.ifEmpty { null }

/** Staging leaves each picked path wholly staged or wholly unstaged, so the rows flip at once. */
fun flipStaged(files: List<GitFile>, paths: Collection<String>, staged: Boolean): List<GitFile> {
    val picked = paths.toSet()
    return files.map { if (it.path in picked) it.copy(staged = staged, unstaged = !staged) else it }
}
