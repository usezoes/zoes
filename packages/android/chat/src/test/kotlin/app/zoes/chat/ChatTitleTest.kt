package app.zoes.chat

import app.zoes.wire.AgentSummary
import org.junit.Assert.assertEquals
import org.junit.Test

class ChatTitleTest {
    private fun agent(status: String, failed: Boolean = false) = AgentSummary(
        id = "a1", terminalId = "t1", title = "", cwd = "/", provider = "claude", status = status, failed = failed,
        attached = true, epoch = 1, maxSeq = 0, createdAt = 0, updatedAt = 0,
    )

    @Test
    fun `the chat's bar says the agent needs you or failed, else working, else names the machine`() {
        fun says(agent: AgentSummary?, busy: Boolean = false) = ChatTitle.subtitle(agent, busy, "Studio")
        assertEquals("Needs you", says(agent("needsYou"), busy = true))
        assertEquals("Starting…", says(agent("idle").copy(waking = true), busy = true))
        assertEquals("Failed", says(agent("done", failed = true)))
        assertEquals(listOf("Working", "Working"), listOf(says(agent("working")), says(agent("idle"), busy = true)))
        assertEquals(listOf("Studio", "Studio"), listOf(says(agent("idle")), says(null)))
    }

    @Test
    fun `the chat's bar counts a tree's changed lines, else its files, and says nothing of a clean tree`() {
        assertEquals("+12 −3", ChatTitle.change(files = 3, added = 12, removed = 3))
        assertEquals("2 files", ChatTitle.change(files = 2, added = 0, removed = 0))
        assertEquals("1 file", ChatTitle.change(files = 1, added = 0, removed = 0))
        assertEquals(null, ChatTitle.change(files = 0, added = 0, removed = 0))
    }

    @Test
    fun `the chat's bar names the branch, or says HEAD is detached`() {
        assertEquals(listOf("fix", "Detached HEAD", "No branch"), listOf(ChatTitle.branch("fix", false), ChatTitle.branch("fix", true), ChatTitle.branch(null, false)))
    }
}
