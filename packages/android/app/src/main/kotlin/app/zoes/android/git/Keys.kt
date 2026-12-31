package app.zoes.android.git

/** A lazy list crashes on a key twice, and pages read by offset can repeat a row when the tree moves between them. */
fun <T> uniqueKeys(rows: List<T>, key: (T) -> String): List<String> {
    val seen = HashSet<String>()
    return rows.mapIndexed { i, row -> key(row).let { if (seen.add(it)) it else "$it#$i" } }
}
