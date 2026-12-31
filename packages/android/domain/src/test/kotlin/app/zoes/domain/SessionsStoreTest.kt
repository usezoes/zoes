package app.zoes.domain

import app.zoes.wire.AgentStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

private fun agent(id: String, status: String, updated: Long, created: Long = 0, failed: Boolean? = null, parent: String? = null) =
    Sample.agent(id, id, status, failed = failed).copy(updatedAt = updated, createdAt = created, parent = parent, relationship = parent?.let { "subagent" })

class SessionsStoreTest {
    @Test
    fun `an agent list fills the sessions, Up next and the newest-first list`() {
        val s = SessionsStore(Sample.agents)
        assertEquals(Sample.agents.size, s.sessions.size)
        assertEquals(listOf("a-needs-old", "a-needs", "a-failed", "a-done"), s.upNext)
        assertEquals("a-working", s.recent.first())
        assertEquals(Sample.agents.map { it.id }.toSet(), s.recent.toSet())
        assertEquals(Status.IDLE, SessionModel.status(s.sessions.getValue("a-detached")))
    }

    @Test
    fun `a session delegated to by a listed chat stays out of the lists, and comes to Up next only to ask or fail`() {
        val s = SessionsStore(
            listOf(
                agent("chat", AgentStatus.WORKING, 0, created = 1),
                agent("done", AgentStatus.DONE, 1, parent = "chat"),
                agent("asking", AgentStatus.NEEDS_YOU, 2, parent = "chat"),
                agent("orphan", AgentStatus.DONE, 3, parent = "gone"),
            ),
        )
        assertEquals(listOf("asking", "orphan"), s.upNext)
        assertEquals(listOf("chat", "orphan"), s.recent)
    }

    @Test
    fun `a fork of a listed chat is listed on its own`() {
        val fork = agent("fork", AgentStatus.DONE, 2).copy(parent = "chat", relationship = "fork")
        val s = SessionsStore(listOf(agent("chat", AgentStatus.WORKING, 0, created = 1), fork))
        assertEquals(listOf("fork"), s.upNext)
        assertEquals(setOf("chat", "fork"), s.recent.toSet())
    }

    @Test
    fun `an empty parent delegates nothing`() {
        assertNull(SessionModel.parent(agent("a", AgentStatus.IDLE, 0, parent = "")))
    }

    @Test
    fun `a closed agent is in no list, and frees the sessions it delegated`() {
        val s = SessionsStore(listOf(agent("chat", AgentStatus.CLOSED, 4), agent("child", AgentStatus.DONE, 2, parent = "chat")))
        assertEquals(listOf("child"), s.sessions.keys.toList())
        assertEquals(listOf("child"), s.upNext)
        assertEquals(listOf("child"), s.recent)
    }

    @Test
    fun `delegation that goes round in a circle still ends`() {
        val a = agent("a", AgentStatus.NEEDS_YOU, 1, parent = "b")
        val s = SessionsStore(listOf(a, agent("b", AgentStatus.IDLE, 1, parent = "a")))
        assertEquals("b", s.listedUnder(a).id)
    }

    @Test
    fun `a session that learns it was delegated leaves the lists`() {
        val chat = agent("chat", AgentStatus.WORKING, 0, created = 1)
        assertEquals(listOf("child"), SessionsStore(listOf(chat, agent("child", AgentStatus.DONE, 2))).upNext)
        val after = SessionsStore(listOf(chat, agent("child", AgentStatus.DONE, 2, parent = "chat")))
        assertEquals(emptyList<String>(), after.upNext)
        assertEquals(listOf("chat"), after.recent)
    }

    @Test
    fun `a failed session is Failed and waits in Up next`() {
        val s = SessionsStore(listOf(agent("n", AgentStatus.DONE, 5, failed = true)))
        assertEquals(Status.FAILED, SessionModel.status(s.sessions.getValue("n")))
        assertEquals(listOf("n"), s.upNext)
    }

    @Test
    fun `a closed agent leaves the lists, and so do agents a new list doesn't have`() {
        val c = agent("c", AgentStatus.IDLE, 3)
        val closed = SessionsStore(listOf(agent("a", AgentStatus.CLOSED, 4), agent("b", AgentStatus.DONE, 2), c))
        assertNull(closed.sessions["a"])
        assertEquals(listOf("b"), closed.upNext)
        val next = SessionsStore(listOf(c))
        assertEquals(listOf("c"), next.sessions.keys.toList())
        assertEquals(emptyList<String>(), next.upNext)
        assertEquals(listOf("c"), next.recent)
    }
}
