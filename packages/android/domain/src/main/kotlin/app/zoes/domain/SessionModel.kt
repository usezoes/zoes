package app.zoes.domain

import app.zoes.wire.AgentSummary

object SessionModel {
    fun status(s: AgentSummary): Status = Status(s.status, failed = s.failed ?: false, attached = s.attached)

    fun card(s: AgentSummary) =
        Sidebar.Card(s.id, s.title, status(s), createdAt = s.createdAt, updatedAt = s.updatedAt, pinned = s.pinned ?: false)

    fun ranked(s: AgentSummary) = Ranked(s.id, status(s), updatedAt = s.updatedAt, createdAt = s.createdAt)

    /** The chat that delegated to it; a fork has a parent too, and is listed on its own. */
    fun parent(s: AgentSummary): String? = s.parent?.takeIf { it.isNotEmpty() && s.relationship == "subagent" }
}
