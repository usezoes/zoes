package app.zoes.stores

import app.zoes.domain.AgentName
import app.zoes.domain.SessionModel
import app.zoes.domain.Sidebar
import app.zoes.domain.Status
import app.zoes.wire.AgentSummary

/** A session the Files, diff and PR screens can hand a file, lines or a PR's problems to. */
data class ChatSession(
    val id: String,
    val title: String,
    /** The agent's name: "Claude", "Codex". */
    val agent: String,
    /** It can take a prompt: it isn't waiting on a permission or a question. */
    val ready: Boolean = true,
) {
    companion object {
        /**
         * The sessions on `tree`, most recent first: those whose folder it holds more closely than any of `trees`, the
         * machine's worktrees, so a worktree inside the main tree keeps its own.
         */
        fun on(tree: String, trees: List<String>, agents: List<AgentSummary>): List<ChatSession> =
            agents.filter { Sidebar.worktreeOf(it.cwd, trees + tree) == tree }
                .sortedByDescending { it.updatedAt }
                .map { ChatSession(it.id, it.title, AgentName.label(it.provider), SessionModel.status(it) != Status.NEEDS_YOU) }
    }
}

/**
 * Which session takes a mention or a quote: the chat that opened the screen, else the tree's only session, else
 * the reader's pick of them, most recent first, counting only those that can take a prompt. None on a tree without one.
 */
sealed interface ChatTarget {
    data class One(val session: ChatSession) : ChatTarget

    data class Choose(val sessions: List<ChatSession>) : ChatTarget

    data object None : ChatTarget

    /** Who the PR screens' buttons name: the session's agent, the one all the choices share, or "agent"; null when none. */
    val agent: String?
        get() = when (this) {
            is One -> session.agent
            is Choose -> sessions.map { it.agent }.distinct().singleOrNull() ?: "agent"
            None -> null
        }

    /** The provider id of `agent`, when one agent is named and this build knows it. */
    val provider: String?
        get() = AgentName.entries.map { it.name.lowercase() }.firstOrNull { AgentName.short(it) == agent }

    /** "Send to Claude" for `verb` "Send to"; with no session, starting one. */
    fun title(verb: String) = agent?.let { "$verb $it" } ?: "Start a session with this"

    companion object {
        /** `opener` is the agent whose chat opened the screen, null when something else did. */
        fun of(sessions: List<ChatSession>, opener: String?): ChatTarget {
            // With none ready, a waiting one still takes it and says why, rather than a second session starting.
            val ready = sessions.filter { it.ready }.ifEmpty { sessions }
            val opened = ready.firstOrNull { it.id == opener }
            return when {
                opened != null -> One(opened)
                ready.size == 1 -> One(ready[0])
                ready.isEmpty() -> None
                else -> Choose(ready)
            }
        }
    }
}

/** Who takes a mention, a quote or a PR's problems from `tree`, opened from `opener`'s chat. */
fun HostState.chatTarget(tree: String, opener: String?): ChatTarget =
    ChatTarget.of(ChatSession.on(tree, projects.flatMap { p -> p.worktrees.map { it.path } }, agents), opener)

/** The project whose checkout or worktree holds `cwd` most closely. */
fun HostState.projectOf(cwd: String): String? =
    projects.map { p -> p.path to Sidebar.worktreeOf(cwd, p.worktrees.map { it.path } + p.path) }.filter { it.second != null }.maxByOrNull { it.second!!.length }?.first

/** The worktree holding `cwd`, else its project's checkout. */
fun HostState.treeOf(cwd: String): String? = Sidebar.worktreeOf(cwd, projects.flatMap { p -> p.worktrees.map { it.path } }) ?: projectOf(cwd)
