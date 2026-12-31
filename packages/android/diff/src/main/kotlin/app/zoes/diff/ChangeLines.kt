package app.zoes.diff

import app.zoes.wire.GitFile

/** A row of the Changes list and where it sits in its section: `first` is right under the header, with no separator above. */
data class ChangeLine(val row: ChangeRow, val first: Boolean) {
    /**
     * The row's identity on screen: a file's own, whichever section it is in, so staging it slides its row across. One in
     * both sections has two rows, each with its section's.
     */
    val slot: String get() = if (row is ChangeRow.File && row.file.staged != row.file.unstaged) "file:${row.file.path}" else row.key
}

fun changeLines(rows: List<ChangeRow>): List<ChangeLine> = rows.mapIndexed { i, row -> ChangeLine(row, first = i == 0 || rows[i - 1] is ChangeRow.Header) }

/** The files whose path holds `filter`, in any case. */
fun filterFiles(files: List<GitFile>, filter: String): List<GitFile> {
    val query = filter.trim()
    return if (query.isEmpty()) files else files.filter { it.path.contains(query, ignoreCase = true) }
}

/** The paths a selection of row keys picks in one section. */
fun selectedPaths(selection: Collection<String>, section: ChangeSection): List<String> {
    val prefix = "${section.name}:"
    return selection.filter { it.startsWith(prefix) && !it.endsWith("/") }.map { it.removePrefix(prefix) }.sorted()
}
