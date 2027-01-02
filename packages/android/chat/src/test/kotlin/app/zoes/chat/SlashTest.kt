package app.zoes.chat

import app.zoes.domain.AgentName
import app.zoes.wire.ChatCaps
import app.zoes.wire.Command
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SlashTest {
    private val claude = Adapter("claude")
    private val codex = Adapter("codex")
    private val model = CommandKind.Local(LocalCommand.MODEL)
    private val effort = CommandKind.Local(LocalCommand.EFFORT)
    private val compact = CommandKind.Local(LocalCommand.COMPACT)

    private fun caps(compact: Boolean) = ChatCaps(interrupt = true, compact = compact, sendWhileWorking = true, subAgents = true)
    private fun names(adapter: Adapter, query: String, vararg listed: String) = menu(adapter, listed.map { Command(it) }, query).map { it.name }

    @Test
    fun `a slash command is its name and argument`() {
        assertEquals("model" to "haiku", slash("  /model haiku \n"))
        assertEquals("compact" to "", slash("/compact"))
        assertEquals("goal" to "tests pass\nand lint", slash("/goal tests pass\nand lint"))
    }

    @Test
    fun `a prompt that starts with a path is no command`() {
        assertEquals(listOf(null, null, null, null), listOf("/usage/report.md is empty", "/etc.conf", "/", "why /model?").map(::slash))
    }

    @Test
    fun `only clearing the goal skips the queue`() {
        assertTrue(skipsQueue("  /goal  clear "))
        assertFalse(skipsQueue("/goal clear the tests"))
        assertFalse(skipsQueue("goal clear"))
    }

    @Test
    fun `claude runs pickers and compact itself and leaves panels out`() {
        assertEquals(model, claude.command("model", "haiku"))
        assertEquals(compact, claude.command("compact", ""))
        assertEquals("an instruction only Claude can take", CommandKind.Send, claude.command("compact", "keep the plan"))
        assertEquals(CommandKind.Unsupported, claude.command("clear", ""))
        assertEquals(CommandKind.Unsupported, claude.command("cost", ""))
        assertEquals(CommandKind.Unsupported, claude.command("add-dir", ""))
        assertEquals(CommandKind.Send, claude.command("add-dir", "../other"))
        assertEquals(CommandKind.Send, claude.command("goal", "tests pass"))
    }

    @Test
    fun `every agent this build knows starts a new session from its chat, claude without listing it`() {
        AgentName.entries.forEach { assertEquals(it.name, CommandKind.Local(LocalCommand.NEW), Adapter(it.name.lowercase()).command("new", "fix it")) }
        assertEquals(listOf("new"), names(codex, "new"))
        assertEquals(emptyList<String>(), names(claude, "new"))
    }

    @Test
    fun `codex sends goal and skills and leaves its TUI commands out`() {
        assertEquals(CommandKind.Send, codex.command("goal", "pause"))
        assertEquals(CommandKind.Send, codex.command("my-skill", ""))
        assertEquals(effort, codex.command("effort", "high"))
        assertEquals(CommandKind.Unsupported, codex.command("review", ""))
    }

    @Test
    fun `a skill named as a terminal command is sent`() {
        val skill = Command("review", scope = "machine")
        assertEquals(listOf("review"), menu(codex, listOf(skill), "rev").map { it.name })
        assertEquals(CommandKind.Send, commandKind(codex, listOf(skill), "review", "42"))
        assertEquals(CommandKind.Unsupported, commandKind(codex, listOf(Command("review")), "review", ""))
    }

    @Test
    fun `deepseek harness stays an acp chat so model and effort are local`() {
        val dsh = Adapter("dsh")
        assertEquals(model, dsh.command("model", ""))
        assertEquals(effort, dsh.command("effort", "high"))
        assertEquals(CommandKind.Local(LocalCommand.NEW), dsh.command("new", ""))
    }

    @Test
    fun `pi sets its thinking and compacts itself, and leaves its TUI's commands out`() {
        assertEquals(effort, Adapter("pi").command("thinking", "high"))
        assertEquals(compact, Adapter("pi").command("compact", "keep the plan"))
        assertEquals(CommandKind.Unsupported, Adapter("pi").command("settings", ""))
        assertEquals("omp lists what its RPC runs", CommandKind.Send, Adapter("omp").command("settings", ""))
        assertEquals("Pi's name for it", CommandKind.Send, Adapter("grok").command("thinking", "high"))
    }

    @Test
    fun `an ACP agent compacts in the chat when pocketd says it can, and else sends it or leaves its TUI's out`() {
        assertEquals(compact, Adapter("grok", caps(compact = true)).command("compact", ""))
        assertEquals(CommandKind.Send, Adapter("grok", caps(compact = false)).command("compact", ""))
        assertEquals(CommandKind.Unsupported, Adapter("opencode").command("compact", ""))
        assertEquals(listOf("context", "model", "compact", "new"), names(Adapter("grok", caps(compact = true)), "", "compact", "context"))
        assertEquals(listOf("model", "new"), names(Adapter("grok", caps(compact = false)), ""))
    }

    @Test
    fun `every agent this build knows sets its model from the phone, and an unknown one is sent every command`() {
        AgentName.entries.forEach { assertEquals(it.name, model, Adapter(it.name.lowercase()).command("model", "")) }
        assertEquals(CommandKind.Send, Adapter("gemini").command("cost", ""))
        assertEquals(emptyList<Slash>(), Adapter("gemini").builtins)
    }

    @Test
    fun `the menu puts the agent's listed skills first, then its own commands, without panels or twins`() {
        val rows = menu(claude, listOf("goal", "cost", "clear", "review").map { Command(it) }, "")
        assertEquals(listOf("review", "model", "effort", "compact", "goal"), rows.map { it.name })
        assertEquals(listOf(true, false, false, false, false), rows.map { it.skill })
        assertEquals(model, rows[1].kind)
    }

    @Test
    fun `the menu keeps names that hold the query, those it starts first within each group`() {
        assertEquals(listOf("release-notes", "Rebase"), names(codex, "re", "release-notes", "Rebase"))
        assertEquals(listOf("email", "excel", "write-note", "effort", "model", "new"), names(codex, "e", "write-note", "email", "excel"))
    }

    @Test
    fun `the menu bolds the first place a name holds the query, whatever the case`() {
        assertEquals(0..1, matched("Rebase", "re"))
        assertEquals(7..8, matched("write-note", "ot"))
        assertTrue(matched("model", "").isEmpty())
        assertTrue(matched("model", "x").isEmpty())
    }

    @Test
    fun `pocketd's chat caps win over the adapter's, and block only what the agent can't do`() {
        val none = Adapter("claude", ChatCaps(interrupt = false, compact = false, sendWhileWorking = false, subAgents = false))
        assertEquals(listOf(true, false, false, false), listOf(Action.SEND, Action.STEER, Action.QUEUE, Action.STOP).map(none::allows))
        assertTrue(listOf(Action.SEND, Action.STEER, Action.QUEUE, Action.STOP).all(codex::allows))
        assertFalse("a stop under way has nothing to press", codex.allows(Action.STOPPING))
    }
}
