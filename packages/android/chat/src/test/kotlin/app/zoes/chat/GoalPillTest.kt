package app.zoes.chat

import app.zoes.wire.Goal
import org.junit.Assert.assertEquals
import org.junit.Test

class GoalPillTest {
    private fun goal(used: Int? = null, budget: Int? = null, status: String = "active") = Goal("tests pass", status, used, budget)

    @Test
    fun `a goal over or stuck has no pill`() {
        assertEquals(listOf("Goal active", "Goal paused", null, null), listOf("active", "paused", "complete", "blocked").map { GoalPill.label(goal(status = it)) })
    }

    @Test
    fun `a goal's tokens read against its budget, and none spent says nothing`() {
        assertEquals("16,510 / 50,000 tokens", GoalPill.spent(goal(16510, 50000)))
        assertEquals("16,510 tokens", GoalPill.spent(goal(16510, 0)))
        assertEquals(null, GoalPill.spent(goal(0, 0)))
    }
}
