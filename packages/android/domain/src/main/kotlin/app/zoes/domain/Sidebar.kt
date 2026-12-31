package app.zoes.domain

/** The desktop sidebar's naming rules (`pocket/src/sidebar*.rs`), as the phone's home list uses them. */
object Sidebar {
    data class Card(
        val id: String,
        val title: String,
        val status: Status,
        /** Unix milliseconds. */
        val createdAt: Long,
        /** Unix milliseconds of its last status step. */
        val updatedAt: Long,
        val pinned: Boolean = false,
    )

    /** A folder is under a root when it is the root or inside it. */
    fun under(cwd: String, root: String): Boolean = cwd == root || (cwd.startsWith(root) && cwd.getOrNull(root.length) == '/')

    /** The worktree holding `cwd` most closely. */
    fun worktreeOf(cwd: String, trees: List<String>): String? = trees.filter { under(cwd, it) }.maxByOrNull { it.length }

    /** A worktree's place: its branch, or its folder when detached. */
    fun treePlace(path: String, branch: String): String =
        if (branch.isEmpty() || branch == "detached") basename(path) else branch

    /** The project's own Local: the name it was given, else "Local". */
    fun ownLocalName(given: String?): String = given?.takeIf { it.isNotEmpty() } ?: "Local"

    private fun basename(path: String) = path.split('/').lastOrNull { it.isNotEmpty() } ?: path
}
