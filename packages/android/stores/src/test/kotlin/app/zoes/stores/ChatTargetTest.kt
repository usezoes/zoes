package app.zoes.stores

import app.zoes.wire.AgentStatus
import app.zoes.wire.AgentSummary
import app.zoes.wire.Project
import app.zoes.wire.Worktree
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

private fun agent(id: String, cwd: String = "/w", status: String = AgentStatus.IDLE, updatedAt: Long) = AgentSummary(
    id = id, terminalId = "t-$id", title = "Session $id", cwd = cwd, provider = "claude", status = status, attached = true,
    epoch = 1, maxSeq = 0, createdAt = 0, updatedAt = updatedAt,
)

private val claude = ChatSession("a1", "Fix the build", "Claude")
private val codex = ChatSession("a2", "Docs", "Codex")

class ChatTargetTest {
    @Test
    fun `a tree's sessions are those in it, most recent first`() {
        val agents = listOf(agent("a1", updatedAt = 1), agent("a2", cwd = "/w/src", updatedAt = 3), agent("a3", cwd = "/other", updatedAt = 9))
        val found = ChatSession.on("/w", listOf("/w"), agents)
        assertEquals(listOf("a2", "a1"), found.map { it.id })
        assertEquals("Claude", found.first().agent)
    }

    @Test
    fun `a worktree inside the main tree keeps its sessions, and the main tree doesn't take them`() {
        val trees = listOf("/repo", "/repo/.claude/worktrees/x", "/repo-two")
        val agents = listOf(
            agent("main", cwd = "/repo/src", updatedAt = 1), agent("nested", cwd = "/repo/.claude/worktrees/x/src", updatedAt = 2),
            agent("sibling", cwd = "/repo-two", updatedAt = 3),
        )
        assertEquals(listOf("main"), ChatSession.on("/repo", trees, agents).map { it.id })
        assertEquals(listOf("nested"), ChatSession.on("/repo/.claude/worktrees/x", trees, agents).map { it.id })
    }

    @Test
    fun `a tree the machine hasn't listed yet still has the sessions in it`() {
        val agents = listOf(agent("a1", cwd = "/w/src", updatedAt = 1), agent("a2", cwd = "/w-two", updatedAt = 2))
        assertEquals(listOf("a1"), ChatSession.on("/w", emptyList(), agents).map { it.id })
    }

    @Test
    fun `the chat that opened the screen takes it, else the only session, else the reader picks, and none without one`() {
        assertEquals(ChatTarget.One(codex), ChatTarget.of(listOf(claude, codex), "a2"))
        assertEquals(ChatTarget.One(claude), ChatTarget.of(listOf(claude), null))
        assertEquals(ChatTarget.Choose(listOf(claude, codex)), ChatTarget.of(listOf(claude, codex), null))
        assertEquals(ChatTarget.Choose(listOf(claude, codex)), ChatTarget.of(listOf(claude, codex), "elsewhere"))
        assertEquals(ChatTarget.None, ChatTarget.of(emptyList(), "a1"))
    }

    @Test
    fun `a session waiting on a permission or question is passed over for one that can take a prompt`() {
        val agents = listOf(agent("a1", status = AgentStatus.NEEDS_YOU, updatedAt = 2), agent("a2", status = AgentStatus.WORKING, updatedAt = 1))
        val waiting = ChatSession.on("/w", emptyList(), agents)
        assertEquals(listOf(false, true), waiting.map { it.ready })
        assertEquals(ChatTarget.One(waiting[1]), ChatTarget.of(waiting, "a1"))
        assertEquals(ChatTarget.Choose(listOf(waiting[1], codex)), ChatTarget.of(waiting + codex, null))
    }

    @Test
    fun `with none that can take a prompt, the waiting ones are still the target`() {
        val waiting = claude.copy(ready = false)
        assertEquals(ChatTarget.One(waiting), ChatTarget.of(listOf(waiting), null))
    }

    @Test
    fun `the buttons name the session's agent, the agent all the choices share, else agent`() {
        assertEquals("Send to Claude", ChatTarget.One(claude).title("Send to"))
        assertEquals("Start a session with this", ChatTarget.None.title("Send to"))
        assertEquals("Send all to agent", ChatTarget.Choose(listOf(codex, claude)).title("Send all to"))
        assertEquals("Claude", ChatTarget.Choose(listOf(claude, claude.copy(id = "c"))).agent)
        assertNull(ChatTarget.None.agent)
    }

    @Test
    fun `the tile is the agent's own when one agent is named and this build knows it`() {
        assertEquals("claude", ChatTarget.One(claude).provider)
        assertNull(ChatTarget.Choose(listOf(claude, codex)).provider)
        assertNull(ChatTarget.One(claude.copy(agent = "Mystery")).provider)
        assertNull(ChatTarget.None.provider)
    }

    @Test
    fun `a folder's project and tree are those holding it most closely`() {
        fun project(path: String, vararg trees: String) = Project(path, path.substringAfterLast('/'), trees.map { Worktree("b", it, "b", isMain = it == path) })
        val state = HostState(projects = listOf(project("/repo", "/repo", "/trees/otter"), project("/repo/inner", "/repo/inner")))
        fun at(cwd: String) = state.projectOf(cwd) to state.treeOf(cwd)
        assertEquals("/repo" to "/repo", at("/repo/packages/app"))
        assertEquals("/repo" to "/trees/otter", at("/trees/otter/src"))
        assertEquals("/repo/inner" to "/repo/inner", at("/repo/inner/src"))
        assertEquals(null to null, at("/repository"))
    }
}
