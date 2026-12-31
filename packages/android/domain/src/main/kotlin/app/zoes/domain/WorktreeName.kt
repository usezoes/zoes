package app.zoes.domain

/** What a new worktree and its branch may be called, as the desktop's new session page rules it. */
object WorktreeName {
    const val TAKEN = "A worktree or branch with this name already exists"
    const val INVALID = "Use letters, digits, - _ or ."

    internal val adjectives = listOf(
        "calm", "brave", "bright", "quick", "quiet", "eager", "gentle", "happy", "kind", "lively", "merry", "proud", "witty", "bold",
        "keen", "swift", "sunny", "clever", "fancy", "jolly", "lucky", "noble", "polite", "silly", "tidy", "vivid", "warm", "wise",
    )
    internal val nouns = listOf(
        "otter", "lynx", "fox", "owl", "heron", "badger", "panda", "koala", "falcon", "beaver", "bison", "crane", "dolphin", "eagle",
        "ferret", "gecko", "hare", "ibis", "jaguar", "lemur", "marten", "newt", "orca", "puffin", "quail", "raven", "seal", "tapir",
    )
    private val allowed = Regex("[A-Za-z0-9_.-]+")

    /** Case-insensitive because APFS is; a branch `a/b` owns the name `a`. */
    fun isTaken(name: String, taken: Set<String>): Boolean = taken.any { it.substringBefore('/').equals(name, ignoreCase = true) }

    /** Why `name` can't name a new worktree and its branch, if it can't. */
    fun problem(name: String, taken: Set<String>): String? {
        val valid = allowed.matches(name) && name.first() !in "-." && !name.endsWith(".") && !name.endsWith(".lock") && ".." !in name && name != "HEAD"
        return if (isTaken(name, taken)) TAKEN else INVALID.takeIf { !valid }
    }

    /** Branches count, and every remote's too, without the remote's name: closing a worktree deletes its folder and local branch, but its pushed branch lives on. */
    fun taken(local: List<String>, remote: List<String>, folders: List<String> = emptyList()): Set<String> =
        (local + remote.map { it.substringAfter('/') } + folders).toSet()

    /** The remote branches a worktree can open: pocketd fetches from origin only. */
    fun openable(remote: List<String>): List<String> = remote.filter { it.startsWith("origin/") }

    /** "origin/fix/login" opens as "fix/login". */
    fun withoutRemote(branch: String): String = branch.removePrefix("origin/")

    /** The first adjective-noun name from `seed` that nothing takes; "worktree", "worktree-2"… past them all. */
    fun freeName(seed: Int, taken: Set<String>): String {
        val count = adjectives.size * nouns.size
        return (0 until count).asSequence().map { (seed + it) % count }.map { "${adjectives[it / nouns.size]}-${nouns[it % nouns.size]}" }.firstOrNull { !isTaken(it, taken) }
            ?: unique("worktree", taken)
    }

    /** `base`, or `base-2`, `base-3`… when taken. */
    fun unique(base: String, taken: Set<String>): String =
        if (!isTaken(base, taken)) base else generateSequence(2) { it + 1 }.map { "$base-$it" }.first { !isTaken(it, taken) }

    /** The number in "123", "#123" or a pull request URL. */
    fun parsePR(text: String): Int? {
        val typed = text.trim()
        val scheme = listOf("https://", "http://").firstOrNull(typed::startsWith)
        val number = if (scheme == null) {
            typed.removePrefix("#")
        } else {
            val parts = typed.removePrefix(scheme).split('/')
            if (parts.size < 5 || parts[3] != "pull") return null
            parts[4].substringBefore('?').substringBefore('#')
        }
        return number.takeIf { it.isNotEmpty() && it.all { c -> c in '0'..'9' } }?.toIntOrNull()?.takeIf { it > 0 }
    }

    data class Listed(val name: String, val local: Boolean)

    /** The branch list's rows: the 20 newest local branches, or the first 50 local then remote ones holding `search`. */
    fun listed(local: List<String>, remote: List<String>, search: String): List<Listed> {
        val query = search.trim()
        if (query.isEmpty()) return local.take(20).map { Listed(it, true) }
        return (local.map { Listed(it, true) } + remote.map { Listed(it, false) }).filter { it.name.contains(query, ignoreCase = true) }.take(50)
    }

    /** The base a new worktree starts from: main, master, the current branch, else the newest. */
    fun defaultBase(branches: List<String>, current: String = ""): String? =
        listOf("main", "master", current).firstOrNull { it.isNotEmpty() && it in branches } ?: branches.firstOrNull()
}
