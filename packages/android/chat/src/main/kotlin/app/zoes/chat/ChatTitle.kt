package app.zoes.chat

import app.zoes.domain.Status
import app.zoes.wire.AgentSummary

object ChatTitle {
    /**
     * "Needs you" or "Failed" while the agent wants a look, "Working" while it works or the chat is `busy` sending, else the
     * machine it runs on.
     */
    fun subtitle(agent: AgentSummary?, busy: Boolean, machine: String): String {
        if (agent == null) return machine
        if (agent.waking == true) return "Starting…"
        return when (Status(agent.status, agent.failed ?: false, agent.attached)) {
            Status.NEEDS_YOU -> "Needs you"
            Status.FAILED -> "Failed"
            Status.WORKING -> "Working"
            else -> if (busy) "Working" else machine
        }
    }

    fun branch(branch: String?, detached: Boolean): String = if (detached) "Detached HEAD" else branch ?: "No branch"

    /** "+12 −3", or "2 files" for changes git counts no lines of, such as new files; null on a clean tree. */
    fun change(files: Int, added: Int, removed: Int): String? = when {
        files <= 0 -> null
        added + removed > 0 -> "+$added −$removed"
        files == 1 -> "1 file"
        else -> "$files files"
    }
}
