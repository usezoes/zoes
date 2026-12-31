package app.zoes.chat

import app.zoes.wire.Command

/** The `/` or `@` list for a draft. `at` is where that sign stands. */
sealed interface Suggestions {
    val at: Int
    val query: String
    val count: Int

    data class Commands(override val at: Int, override val query: String, val rows: List<Slash>) : Suggestions {
        override val count get() = rows.size
    }

    data class Files(override val at: Int, override val query: String, val paths: List<String>) : Suggestions {
        override val count get() = paths.size
    }

    /** The row selected as the list opens: a command whose name is the whole query, else the first. */
    val lead: Int get() = (this as? Commands)?.rows?.indexOfFirst { it.name.equals(query, ignoreCase = true) }?.coerceAtLeast(0) ?: 0
}

/** What a pick does to the draft, or runs. */
sealed interface Pick {
    data class Draft(val text: String, val cursor: Int) : Pick
    data class Run(val local: LocalCommand, val arg: String) : Pick
}

/**
 * The list for `text` with the cursor at `cursor`, null when no word there asks for one or nothing matches it. A session
 * `launching` lists only the commands sent as prompts, as nothing runs yet.
 */
fun suggestions(
    text: String, cursor: Int, adapter: Adapter, listed: List<Command>, files: List<String>, touched: List<String>, launching: Boolean = false,
): Suggestions? {
    val commands = word(text, cursor, '/')
    if (commands != null) {
        val (at, query) = commands
        val rows = menu(adapter, listed, query).filter { it.kind == CommandKind.Send || !launching && startsDraft(text, at) }
        return Suggestions.Commands(at, query, rows).takeIf { rows.isNotEmpty() }
    }
    val (at, query) = word(text, cursor, '@') ?: return null
    return Suggestions.Files(at, query, rank(query, touched, files)).takeIf { it.count > 0 }
}

fun pick(list: Suggestions, row: Int, text: String, cursor: Int, adapter: Adapter): Pick {
    if (list is Suggestions.Files) return replaced(text, list.at, cursor, "@" + list.paths[row])
    val name = (list as Suggestions.Commands).rows[row].name
    if (!startsDraft(text, list.at)) return replaced(text, list.at, cursor, "/$name")
    val arg = slash(text)?.second.orEmpty()
    val kind = adapter.command(name, arg)
    return if (kind is CommandKind.Local) Pick.Run(kind.local, arg) else Pick.Draft("/$name $arg", name.length + 2)
}

/** Whether the `/` at `at` starts the draft, after whitespace at most. */
internal fun startsDraft(text: String, at: Int): Boolean = text.take(at).isBlank()

/** Where the `sigil` word the cursor ends starts, and what follows the `sigil`; it starts the draft or follows whitespace. */
fun word(text: String, cursor: Int, sigil: Char): Pair<Int, String>? {
    val word = text.take(cursor).takeLastWhile { !it.isWhitespace() }
    return if (word.startsWith(sigil)) cursor - word.length to word.drop(1) else null
}

/** The `files` that hold the query, those the agent touched first, latest first. */
internal fun rank(query: String, touched: List<String>, files: List<String>): List<String> {
    val latest = HashMap<String, Int>()
    touched.forEachIndexed { i, path -> latest.putIfAbsent(path, i) }
    return files.filter { it.contains(query, ignoreCase = true) }.sortedBy { latest[it] ?: Int.MAX_VALUE }
}

/** The draft with `put` in place of the word from `at` to `cursor`, and the cursor after it. */
internal fun replaced(text: String, at: Int, cursor: Int, put: String): Pick.Draft {
    val head = text.take(at) + put
    val rest = text.drop(cursor)
    val gap = if (rest.firstOrNull()?.isWhitespace() == true) "" else " "
    return Pick.Draft(head + gap + rest, head.length + 1)
}

/** Files under `root` the agent read, edited or wrote, its sub-agents' too, latest first. */
fun touched(t: Transcript, root: String): List<String> {
    val paths = ArrayList<String>()
    fun collect(t: Transcript) {
        for (call in t.turns.flatMap { it.blocks }.mapNotNull { it.call }) when (val kind = call.kind) {
            is ToolKind.Read -> paths += kind.path
            is ToolKind.Edit -> paths += kind.path
            is ToolKind.Write -> paths += kind.path
            is ToolKind.Agent -> collect(kind.sub.transcript)
            else -> Unit
        }
    }
    collect(t)
    val folder = root.trimEnd('/') + "/"
    return paths.asReversed().distinct().filter { it.startsWith(folder) }.map { it.removePrefix(folder) }
}
