package app.zoes.chat

import app.zoes.wire.Command

/** What the chat does with a slash command. */
sealed interface CommandKind {
    /** Sent to the agent as a prompt. */
    data object Send : CommandKind

    /** Run by the phone itself. */
    data class Local(val local: LocalCommand) : CommandKind

    /** Needs the agent's terminal, or a screen this app doesn't have. */
    data object Unsupported : CommandKind
}

enum class LocalCommand { MODEL, EFFORT, COMPACT, NEW }

/** A row of the `/` menu. `skill` is one the agent's CLI listed, as against one of the adapter's own; `scope` is where it comes from. */
data class Slash(val name: String, val description: String, val kind: CommandKind, val skill: Boolean = false, val scope: String? = null) {
    val scopeLabel: String?
        get() = when (scope) {
            "project" -> "Project"
            "machine" -> "Machine"
            "plugin" -> "Plugin"
            else -> null
        }
}

/** The command `text` runs and its argument; null when it is a prompt, as one that starts with a path. */
fun slash(text: String): Pair<String, String>? {
    val trimmed = text.trim()
    if (!trimmed.startsWith('/')) return null
    val name = trimmed.drop(1).takeWhile { !it.isWhitespace() }
    if (name.isEmpty() || '/' in name || '.' in name) return null
    return name to trimmed.drop(1 + name.length).trim()
}

/** Whether `text` goes at once rather than into the queue: a goal can keep the turn it would wait out going for long. */
fun skipsQueue(text: String): Boolean = slash(text) == "goal" to "clear"

/**
 * What the chat does with `/name arg`: a skill `listed` from a file goes to the agent, though its own terminal has a command
 * of that name.
 */
fun commandKind(adapter: Adapter, listed: List<Command>, name: String, arg: String): CommandKind {
    val kind = adapter.command(name, arg)
    return if (kind == CommandKind.Unsupported && listed.any { it.name == name && it.scope != null }) CommandKind.Send else kind
}

/**
 * The commands whose name holds `query`, without what the chat can't run: the skills the agent's CLI `listed` first, then
 * the adapter's own, those each starts with first. One name appears once, as the adapter's own.
 */
fun menu(adapter: Adapter, listed: List<Command>, query: String): List<Slash> {
    val own = adapter.builtins.map { it.copy(kind = adapter.command(it.name, "")) }
    val theirs = listed.map { Slash(it.name, it.description.orEmpty(), commandKind(adapter, listed, it.name, ""), skill = true, scope = it.scope) }
    return (own + theirs).distinctBy { it.name }
        .filter { it.name.contains(query, ignoreCase = true) && it.kind != CommandKind.Unsupported }
        .sortedWith(compareBy({ !it.skill }, { !it.name.startsWith(query, ignoreCase = true) }))
}

/** Where `name` first holds `query`, whatever the case: what the menu bolds. */
fun matched(name: String, query: String): IntRange {
    val at = if (query.isEmpty()) -1 else name.indexOf(query, ignoreCase = true)
    return if (at < 0) IntRange.EMPTY else at until at + query.length
}
