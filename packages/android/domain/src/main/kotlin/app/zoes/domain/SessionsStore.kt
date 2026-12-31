package app.zoes.domain

import app.zoes.wire.AgentStatus
import app.zoes.wire.AgentSummary

class SessionsStore(agents: List<AgentSummary>) {
    val sessions: Map<String, AgentSummary> = agents.filter { it.status != AgentStatus.CLOSED }.associateBy { it.id }

    private val listed = sessions.values.filterNot(::inListedChat)

    val upNext: List<String> = Order.upNext((listed + sessions.values.filter(::askingFromChat)).map(SessionModel::ranked))

    /** Every session, newest first, except those delegated to by a listed chat (`status::listed`). */
    val recent: List<String> = Order.recent(listed.map(SessionModel::ranked))

    /** The listed chat a delegated session shows under, itself when no chat lists it. */
    fun listedUnder(s: AgentSummary): AgentSummary {
        var at = s
        val seen = mutableSetOf(s.id)
        while (inListedChat(at)) {
            val parent = sessions.getValue(SessionModel.parent(at)!!)
            if (!seen.add(parent.id)) break
            at = parent
        }
        return at
    }

    private fun inListedChat(s: AgentSummary): Boolean = SessionModel.parent(s)?.let { it in sessions } ?: false

    /** Only a question or a failure brings a delegated session to Up next; its Done shows in its chat (`status::alert_status`). */
    private fun askingFromChat(s: AgentSummary): Boolean = inListedChat(s) && SessionModel.status(s) < Status.DONE
}
