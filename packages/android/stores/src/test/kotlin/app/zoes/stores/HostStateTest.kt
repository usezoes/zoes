package app.zoes.stores

import app.zoes.client.CloseOutcome
import app.zoes.client.ConnectionEvent
import app.zoes.wire.AgentList
import app.zoes.wire.AgentStatus
import app.zoes.wire.AgentSummary
import app.zoes.wire.AgentUpdate
import app.zoes.wire.HelloOk
import app.zoes.wire.PermissionAsk
import app.zoes.wire.PermissionRequest
import app.zoes.wire.PermissionResolved
import app.zoes.wire.Scope
import app.zoes.wire.ServerMessage
import app.zoes.wire.ToolDetail
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HostStateTest {
    private fun agent(id: String, status: String = AgentStatus.IDLE) =
        AgentSummary(id = id, terminalId = "t-$id", title = id, cwd = "/w", provider = "claude", status = status, attached = true, epoch = 1, maxSeq = 0, createdAt = 1, updatedAt = 2)

    private fun ask(requestId: String, agentId: String) = PermissionRequest(requestId, agentId, "Bash", ToolDetail.Shell("ls"))

    private fun HostState.got(vararg messages: ServerMessage) = messages.fold(this) { s, m -> s.on(ConnectionEvent.Message(m)) }

    private val hello = HelloOk("s1", "studio", 3, scopes = listOf(Scope.OBSERVE, Scope.DRIVE))

    @Test
    fun `an agent list replaces the sessions and leaves closed ones out`() {
        val state = HostState().got(AgentList(listOf(agent("a"), agent("b"))), AgentList(listOf(agent("b"), agent("c", AgentStatus.CLOSED))))
        assertEquals(listOf("b"), state.agents.map { it.id })
        assertTrue(state.loaded)
    }

    @Test
    fun `an update changes its session in place, adds a new one, and removes one that closed`() {
        val state = HostState().got(AgentList(listOf(agent("a"), agent("b"))))
        assertEquals(listOf(AgentStatus.WORKING, AgentStatus.IDLE), state.got(AgentUpdate(agent("a", AgentStatus.WORKING))).agents.map { it.status })
        assertEquals(listOf("a", "b", "c"), state.got(AgentUpdate(agent("c"))).agents.map { it.id })
        assertEquals(listOf("b"), state.got(AgentUpdate(agent("a", AgentStatus.CLOSED))).agents.map { it.id })
    }

    @Test
    fun `an ask is held until it is resolved, once however often it is sent`() {
        val state = HostState().got(AgentList(listOf(agent("a"))), PermissionAsk(ask("r1", "a")), PermissionAsk(ask("r1", "a")), PermissionAsk(ask("r2", "a")))
        assertEquals(listOf("r1", "r2"), state.requests.map { it.requestId })
        assertEquals(listOf("r2"), state.got(PermissionResolved("r1", "allow")).requests.map { it.requestId })
    }

    @Test
    fun `an ask goes with its session`() {
        val state = HostState().got(AgentList(listOf(agent("a"), agent("b"))), PermissionAsk(ask("r1", "a")), PermissionAsk(ask("r2", "b")))
        assertEquals(listOf("r2"), state.got(AgentUpdate(agent("a", AgentStatus.CLOSED))).requests.map { it.requestId })
        assertEquals(listOf("r1"), state.got(AgentList(listOf(agent("a")))).requests.map { it.requestId })
    }

    @Test
    fun `a new hello drops held asks, which the machine sends again if they are still open`() {
        val state = HostState().got(AgentList(listOf(agent("a"))), PermissionAsk(ask("r1", "a")))
        val again = state.on(ConnectionEvent.Closed(CloseOutcome.Retrying(1.0))).on(ConnectionEvent.Connected(hello))
        assertEquals(Link.Online, again.link)
        assertTrue(again.requests.isEmpty())
        assertEquals(listOf("a"), again.agents.map { it.id })
    }

    @Test
    fun `a drop keeps what was loaded, and a refusal ends the link`() {
        val state = HostState().on(ConnectionEvent.Connected(hello)).got(AgentList(listOf(agent("a"))))
        val dropped = state.on(ConnectionEvent.Closed(CloseOutcome.Retrying(0.5)))
        assertEquals(Link.Offline, dropped.link)
        assertEquals(listOf("a"), dropped.agents.map { it.id })
        assertEquals(Link.Ended(CloseOutcome.Revoked), dropped.on(ConnectionEvent.Closed(CloseOutcome.Revoked)).link)
    }

    @Test
    fun `scopes say what this phone may do, and nothing before the first hello`() {
        assertFalse(HostState().may(Scope.DRIVE))
        val state = HostState().on(ConnectionEvent.Connected(hello))
        assertTrue(state.may(Scope.DRIVE))
        assertFalse(state.may(Scope.APPROVE))
        assertTrue(HostState().on(ConnectionEvent.Connected(hello.copy(scopes = listOf(Scope.OWNER)))).may(Scope.APPROVE))
    }
}
