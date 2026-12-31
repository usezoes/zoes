package app.zoes.stores

import app.zoes.wire.FsEntry

/** What the tree leaves out, as the desktop's Files settings `hide_ignored` and `hide_dotfiles` (defaults on, off). */
data class FileFilter(val hideIgnored: Boolean = true, val hideDotfiles: Boolean = false) {
    fun shows(entry: FsEntry) = !(hideIgnored && entry.ignored == true) && !(hideDotfiles && entry.name.startsWith("."))
}

/**
 * A line of the tree: a file, or a folder and whether it is open. `path` is relative to the tree and is the row's key.
 * `loading` is an open folder whose listing hasn't come yet; `failure` why one with nothing to show couldn't be listed.
 */
data class FileRow(
    val path: String,
    val entry: FsEntry,
    val depth: Int,
    val open: Boolean = false,
    val loading: Boolean = false,
    val failure: String? = null,
)

/**
 * One tree's folders as listed, and which are open. Folders keep their listing when folded, so reopening one shows
 * it at once while a fresh one loads; folding keeps the open folders inside, as the desktop's Explorer does.
 */
data class FileTree(
    val listings: Map<String, List<FsEntry>> = emptyMap(),
    val open: Set<String> = emptySet(),
    /** Why folders couldn't be listed, until they are. */
    val failures: Map<String, String> = emptyMap(),
) {
    fun listed(dir: String, entries: List<FsEntry>): FileTree =
        if (listings[dir] == entries && dir !in failures) this else copy(listings = listings + (dir to entries), failures = failures - dir)

    fun failed(dir: String, why: String): FileTree = copy(failures = failures + (dir to why))

    /** Forgets why a folder failed, as it is asked for again. */
    fun retrying(dir: String): FileTree = if (dir in failures) copy(failures = failures - dir) else this

    /** Forgets a folder that is gone, and everything listed inside it. */
    fun gone(dir: String): FileTree {
        fun kept(key: String) = key != dir && !key.startsWith("$dir/")
        return FileTree(listings.filterKeys(::kept), open.filterTo(mutableSetOf(), ::kept), failures.filterKeys(::kept))
    }

    fun toggle(dir: String): FileTree = copy(open = if (dir in open) open - dir else open + dir)

    /** Opens `dir` and every folder holding it. */
    fun reveal(dir: String): FileTree = if (dir.isEmpty()) this else copy(open = open + dir + ancestors(dir))

    /** The root and every open folder whose parents are open: what a refresh lists again. */
    val shown: List<String>
        get() = listOf("") + open.filter { dir -> ancestors(dir).all { it in open } }.sorted()

    /** The tree top to bottom, descending into open folders only, without what `filter` hides. */
    fun rows(filter: FileFilter): List<FileRow> = buildList {
        fun push(dir: String, depth: Int) {
            for (entry in listings[dir].orEmpty()) {
                if (!filter.shows(entry)) continue
                val path = if (dir.isEmpty()) entry.name else "$dir/${entry.name}"
                val isOpen = entry.dir && path in open
                val unlisted = isOpen && path !in listings
                val failure = if (unlisted) failures[path] else null
                add(FileRow(path, entry, depth, isOpen, loading = unlisted && failure == null, failure = failure))
                if (isOpen) push(path, depth + 1)
            }
        }
        push("", 0)
    }

    private fun ancestors(dir: String): List<String> = generateSequence(dir) { it.substringBeforeLast('/', "").ifEmpty { null } }.drop(1).toList()
}

/** One tree as the Files screen shows it: its rows, and what is loading or failed. */
data class TreeFiles(
    val files: FileTree = FileTree(),
    val filter: FileFilter = FileFilter(),
    /** Why the root couldn't be listed. */
    val failure: String? = null,
    /** Folders asked for and not answered. */
    val waiting: Set<String> = emptySet(),
) {
    val rows: List<FileRow> by lazy(LazyThreadSafetyMode.PUBLICATION) { files.rows(filter) }

    /** The root has been listed once. */
    val loaded get() = "" in files.listings

    /** The root or a folder couldn't be listed, so a reconnect lists them again. */
    val hasFailures get() = failure != null || files.failures.isNotEmpty()

    fun asked(dir: String) = copy(waiting = waiting + dir, files = files.retrying(dir))

    fun listed(dir: String, entries: List<FsEntry>) =
        copy(waiting = waiting - dir, failure = if (dir.isEmpty()) null else failure, files = files.listed(dir, entries))

    /**
     * The root says why it couldn't be listed. A folder the machine refused (gone, or outside the tree) folds and forgets
     * what it held; one that failed for the connection keeps it and says why.
     */
    fun failed(dir: String, why: String, refused: Boolean): TreeFiles {
        val answered = copy(waiting = waiting - dir)
        return when {
            dir.isEmpty() -> answered.copy(failure = why)
            refused -> answered.copy(files = files.gone(dir))
            else -> answered.copy(files = files.failed(dir, why))
        }
    }
}
