package app.zoes.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadingTest {
    private fun msg(text: String, at: Long = 0) = Message(text, at, text)
    private fun call(name: String, kind: ToolKind, status: CallStatus = CallStatus.Ok, at: Long = 0) = Call("t$at", name, kind, status, at = at)
    private fun shell(at: Long) = Block.Tool(call("Bash", ToolKind.Shell("ls"), at = at))
    private fun one(blocks: List<Block>, end: End? = null) = Transcript(listOf(Turn("a", msg("go", 1000), blocks, end)))
    private val sub = ToolKind.Agent(SubAgent(""))

    @Test
    fun `the live line says who works and for how long`() {
        fun label(model: String, live: Live) = liveLabel("Codex", model, live)
        assertEquals("Opus 5.5 working for 7s", label("Opus 5.5", Live.Working(7, 0)))
        assertEquals("Codex working for 1m 4s", label("", Live.Working(64, 0)))
        assertEquals("Opus 5.5 working for 3s · in the background", label("Opus 5.5", Live.Working(3, 1)))
        assertEquals("Opus 5.5 working for 3s · 2 in the background", label("Opus 5.5", Live.Working(3, 2)))
        assertEquals(listOf("Thinking…", "Stopping…"), listOf(Live.Thinking, Live.Stopping).map { label("", it) })
    }

    @Test
    fun `the agent thinks until it acts, and stops from the stop on`() {
        val thinking = one(listOf(Block.Thinking(msg("hm", 2000))))
        assertEquals(Live.Thinking, liveState(thinking, 0..0, stopping = false, now = 9000))
        assertEquals(Live.Stopping, liveState(thinking, 0..0, stopping = true, now = 9000))
        assertEquals(Live.Working(7, 0), liveState(one(listOf(Block.Thinking(msg("hm", 2000)), shell(3000))), 0..0, stopping = false, now = 8500))
        assertEquals(Live.Working(4, 1), liveState(one(listOf(Block.Tool(call("", sub, CallStatus.Running))), End.Done(1)), 0..0, stopping = false, now = 5000))
    }

    @Test
    fun `live thinking keeps its tail and settled thinking its head`() {
        val text = (1..30).joinToString("") { "step $it\n" }
        val live = thinkingLines(text, live = true)
        assertEquals(listOf("step 7", "step 30"), listOf(live.lines.first(), live.lines.last()))
        val settled = thinkingLines(text, live = false)
        assertEquals(listOf("step 1", "step 24"), listOf(settled.lines.first(), settled.lines.last()))
        assertEquals(listOf(6, 6), listOf(live.more, settled.more))
    }

    @Test
    fun `a long thought wraps between words at 96 columns`() {
        val l = thinkingLines("word ".repeat(40), live = false).lines
        assertTrue(l.size == 3 && l.all { it.length <= 96 && !it.startsWith(" ") })
    }

    @Test
    fun `output over 24 lines keeps the head and counts the rest`() {
        val out = DetailLines.output((1..30).joinToString("") { "line $it\n" } + "\n\n")
        assertEquals(listOf("line 1", "line 24"), listOf(out.lines.first(), out.lines.last()))
        assertEquals("… 6 more lines", out.moreLabel)
        assertNull(DetailLines.output("ok\n").moreLabel)
    }

    @Test
    fun `the tasks card reads done of total until complete`() {
        fun todos(vararg s: Todo.Status) = s.map { Todo("x", it) }
        assertEquals("1 of 3", todoProgress(todos(Todo.Status.Done, Todo.Status.Active, Todo.Status.Pending)))
        assertEquals("Complete", todoProgress(todos(Todo.Status.Done, Todo.Status.Done)))
    }

    @Test
    fun `a turn the user stopped reads as interrupted, not failed`() {
        assertTrue(interrupted("[Request interrupted by user]"))
        assertFalse(interrupted("API Error: 529 overloaded"))
    }

    @Test
    fun `each tool reads as a verb and what it acted on`() {
        fun other(d: String = "", input: String = "{}") = ToolKind.Other(input, d)
        val cases = listOf(
            call("Read", ToolKind.Read("src/a.rs")) to "Read src/a.rs",
            call("Write", ToolKind.Write("c.md")) to "Create c.md",
            call("Grep", ToolKind.Search("fn  group\n")) to "Find fn group",
            call("Bash", ToolKind.Shell("\ncargo test\nmore")) to "cargo test",
            call("Bash", ToolKind.Shell("")) to "Shell",
            call("mcp__linear__list", other()) to "linear · list",
            call("Skill", other(input = """{"skill": "apple-design"}""")) to "Skill /apple-design",
            call("NotebookEdit", other()) to "NotebookEdit",
            call("Monitor", ToolKind.Shell("tail -f build.log")) to "Watch tail -f build.log",
            call("TaskStop", other("Standards review\nof quit diff")) to "Stop Standards review of quit diff",
            call("TaskOutput", ToolKind.Shell("bun run dev")) to "Read output of bun run dev",
        )
        for ((c, line) in cases) assertEquals(c.name, line, toolLine(c).toString())
    }

    @Test
    fun `a thought lasts until the agent's next move`() {
        assertEquals(listOf("Thought for 3s", null, null), listOf(4500L, null, 1999L).map { Phase.thoughtFor(1000, it) })
    }

    @Test
    fun `a notice names the command that finished in the background and how`() {
        val cmd = ToolKind.Shell("cargo test\n--workspace")
        assertEquals("Background command `cargo test` failed", noticeLabel(listOf(call("Bash", cmd, CallStatus.Failed))))
        assertEquals("Background command `cargo test` is done", noticeLabel(listOf(call("Bash", cmd))))
        assertEquals("Monitor `cargo test` ended", noticeLabel(listOf(call("Monitor", cmd))))
        assertEquals("2 subagents are done", noticeLabel(listOf(call("Agent", sub), call("Agent", sub))))
        assertEquals("2 background tasks are done", noticeLabel(listOf(call("Agent", sub), call("Bash", cmd))))
    }

    @Test
    fun `a notice keeps a command with backticks in one code span`() {
        assertEquals(Triple("Background command ", "echo `date`", " failed"), codeSpan("Background command `echo `date`` failed"))
        assertEquals(Triple("2 subagents are done", null, ""), codeSpan("2 subagents are done"))
    }

    @Test
    fun `a settled reply took its turns' time, else its first to last move`() {
        assertEquals(64_000L, took(one(listOf(shell(3000)), End.Done(64_000)), 0..0))
        assertEquals(8_000L, took(one(listOf(shell(3000), shell(9000)), End.Failed("interrupted", 0)), 0..0))
    }

    @Test
    fun `a reply's answer leaves out the text between its work`() {
        assertEquals("All good.", answer(one(listOf(Block.Text(msg("Let me look.")), shell(2), Block.Text(msg("All good."))), End.Done(1)), 0..0))
    }
}
