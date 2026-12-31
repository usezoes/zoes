package app.zoes.domain

import org.junit.Assert.assertEquals
import org.junit.Test

private fun r(id: String, status: Status, updated: Long, created: Long = 0) = Ranked(id, status, updated, created)

class StatusTest {
    @Test
    fun `a session's status comes from its agent, and an agent that isn't attached is idle`() {
        assertEquals(Status.NEEDS_YOU, Status("needsYou", failed = false, attached = true))
        assertEquals(Status.FAILED, Status("done", failed = true, attached = true))
        assertEquals(Status.DONE, Status("done", failed = false, attached = true))
        assertEquals(Status.WORKING, Status("working", failed = false, attached = true))
        assertEquals(Status.IDLE, Status("idle", failed = false, attached = true))
        assertEquals(Status.IDLE, Status("closed", failed = false, attached = true))
        assertEquals(Status.IDLE, Status("needsYou", failed = false, attached = false))
    }

    @Test
    fun `statuses rank Needs you, Failed, Done, Working, Idle`() {
        assertEquals(listOf(Status.NEEDS_YOU, Status.FAILED, Status.DONE, Status.WORKING, Status.IDLE), Status.entries.sorted())
        assertEquals(listOf(Status.NEEDS_YOU, Status.FAILED, Status.DONE), Status.entries.filter { it.wantsLook })
    }

    @Test
    fun `Up next is Needs you, then Failed, then Done, each oldest status change first`() {
        val sessions = listOf(
            r("working", Status.WORKING, 1), r("done-new", Status.DONE, 50), r("needs-new", Status.NEEDS_YOU, 40),
            r("failed", Status.FAILED, 60), r("done-old", Status.DONE, 10), r("needs-old", Status.NEEDS_YOU, 30),
            r("idle", Status.IDLE, 0),
        )
        assertEquals(listOf("needs-old", "needs-new", "failed", "done-old", "done-new"), Order.upNext(sessions))
    }

    @Test
    fun `ties in Up next fall back to the id, so the order never flickers`() {
        assertEquals(listOf("a", "b"), Order.upNext(listOf(r("b", Status.DONE, 5), r("a", Status.DONE, 5))))
    }

    @Test
    fun `every session lists newest first`() {
        val sessions = listOf(r("a", Status.IDLE, 0, 1), r("b", Status.IDLE, 0, 3), r("c", Status.IDLE, 0, 2))
        assertEquals(listOf("b", "c", "a"), Order.recent(sessions))
    }
}
