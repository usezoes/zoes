package app.zoes.stores

import app.zoes.client.CloseOutcome
import app.zoes.client.ConnectionEvent
import app.zoes.wire.AgentList
import app.zoes.wire.AgentStatus
import app.zoes.wire.AgentSummary
import app.zoes.wire.AgentUpdate
import app.zoes.wire.Caps
import app.zoes.wire.HelloOk
import app.zoes.wire.HostChanged
import app.zoes.wire.Local
import app.zoes.wire.LocalList
import app.zoes.wire.PermissionAsk
import app.zoes.wire.PermissionRequest
import app.zoes.wire.PermissionResolved
import app.zoes.wire.Project
import app.zoes.wire.ProjectList
import app.zoes.wire.Scope

/** How the link to a machine stands. */
sealed interface Link {
    /** The first dial since the app opened the machine. */
    data object Connecting : Link
    data object Online : Link

    /** It dropped, or a dial failed; the connection is dialing again. */
    data object Offline : Link

    /** The machine refused this phone for good: pair again, or update a side. */
    data class Ended(val outcome: CloseOutcome) : Link
}

/** Everything the phone holds of one machine, apart from its open chats. */
data class HostState(
    val link: Link = Link.Connecting,
    val hello: HelloOk? = null,
    /** Every agent that isn't closed, as pocketd lists them. */
    val agents: List<AgentSummary> = emptyList(),
    /** The asks agents wait on, oldest first. */
    val requests: List<PermissionRequest> = emptyList(),
    val projects: List<Project> = emptyList(),
    val locals: List<Local> = emptyList(),
    /** An agent list has come since the app opened the machine, so an empty one means no sessions. */
    val loaded: Boolean = false,
    /** When the machine went, in ms; null while it is there. */
    val offlineSince: Long? = null,
    /** The user asked for a dial, and it is under way. */
    val retrying: Boolean = false,
) {
    val online get() = link is Link.Online

    fun may(scope: String) = hello?.may(scope) ?: false

    /** The machine lets this phone make worktrees and Locals. */
    val canManage get() = hello?.has(Caps.WORKSPACE) == true && may(Scope.SPAWN)

    fun agent(id: String) = agents.firstOrNull { it.id == id }

    fun reachability(now: Long) = Reachability.of(link, offlineSince?.let { now - it } ?: 0)

    /** When what is on screen last came from the machine, once that is stale: it answered before, and has been gone longer than a blip. */
    fun staleAsOf(now: Long): Long? = offlineSince?.takeIf { hello != null && !online && now - it >= Reachability.RECONNECTING_AFTER_MS }

    fun on(event: ConnectionEvent, now: Long = System.currentTimeMillis()): HostState = when (event) {
        // pocketd re-sends every open ask after hello, so held ones may have been answered meanwhile.
        is ConnectionEvent.Connected -> copy(link = Link.Online, hello = event.hello, requests = emptyList(), offlineSince = null, retrying = false)
        is ConnectionEvent.Closed -> when (val outcome = event.outcome) {
            is CloseOutcome.Retrying -> copy(link = Link.Offline, offlineSince = offlineSince ?: now)
            CloseOutcome.Stopped -> this
            else -> copy(link = Link.Ended(outcome), offlineSince = offlineSince ?: now, retrying = false)
        }
        is ConnectionEvent.Message -> when (val message = event.message) {
            is AgentList -> withAgents(message.agents.filter { it.status != AgentStatus.CLOSED }).copy(loaded = true)
            is AgentUpdate -> withAgents(upsert(message.agent))
            is PermissionAsk -> copy(requests = requests.filter { it.requestId != message.request.requestId } + message.request)
            is PermissionResolved -> copy(requests = requests.filter { it.requestId != message.requestId })
            is ProjectList -> copy(projects = message.projects)
            is LocalList -> copy(locals = message.locals)
            is HostChanged -> copy(hello = hello?.copy(host = message.host))
            else -> this
        }
    }

    private fun upsert(agent: AgentSummary): List<AgentSummary> = when {
        agent.status == AgentStatus.CLOSED -> agents.filter { it.id != agent.id }
        agents.any { it.id == agent.id } -> agents.map { if (it.id == agent.id) agent else it }
        else -> agents + agent
    }

    /** An ask whose agent is gone can never be answered. */
    private fun withAgents(next: List<AgentSummary>): HostState {
        val ids = next.mapTo(HashSet()) { it.id }
        return copy(agents = next, requests = requests.filter { it.agentId in ids })
    }
}
