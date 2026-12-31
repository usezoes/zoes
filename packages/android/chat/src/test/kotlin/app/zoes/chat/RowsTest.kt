package app.zoes.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private fun msg(text: String) = Message("m", 0, text)
private fun call(kind: ToolKind, status: CallStatus) = Block.Tool(Call("t", "", kind, status))
private fun shell() = call(ToolKind.Shell("ls"), CallStatus.Ok)
private fun agent() = call(ToolKind.Agent(SubAgent("")), CallStatus.Running)
private fun think() = Block.Thinking(msg("hmm"))
private fun text(t: String) = Block.Text(msg(t))
private val done: End = End.Done(1)
private fun turn(id: String, blocks: List<Block>, end: End?) = Turn(id, msg("go"), blocks, end)
private fun own(id: String, blocks: List<Block>, end: End?) = Turn(id, null, blocks, end)
private fun one(vararg blocks: Block) = Transcript(listOf(turn("u1", blocks.toList(), done)))
private fun of(vararg turns: Turn) = Transcript(turns.toList())
private fun ids(t: Transcript, pending: Int = 0) = rows(t, pending, pending > 0).map { it.id(t) }
private fun laid(t: Transcript) = rows(t, 0, false)
private fun todos(text: String) = Block.Todos(text, listOf(Todo(text, Todo.Status.Pending)))
private fun compacted() = Block.Compacted("c", true)

class RowsTest {
    @Test
    fun `a reply lays out as fold, phases, then its answer`() {
        val t = one(think(), shell(), shell(), text("Done."))
        assertEquals(listOf(Row.Prompt(0), Row.Fold(0), Row.Phase(0, 0..2), Row.Text(0, 3, 0..4), Row.End(0)), laid(t))
    }

    @Test
    fun `text between steps stands between their phases, a row per markdown block`() {
        val t = one(shell(), text("Now the tests.\n\nThey cover both paths."), think(), shell(), text("All green."))
        assertEquals(listOf("u1", "u1#fold", "u1#p0", "u1#1.0", "u1#1.16", "u1#p2", "u1#4.0", "u1#end"), ids(t))
        assertEquals(Row.Phase(0, 2..3), laid(t)[5])
    }

    @Test
    fun `sub-agents are steps of the phase they run in, and the latest todos follow the work`() {
        val t = one(todos("a"), shell(), agent(), shell(), agent(), todos("b"), text("Both reported."))
        assertEquals("the running sub-agents keep the reply at work", listOf("u1", "u1#fold", "u1#p1", "u1#5", "u1#6.0", "u1#end", "u1#live"), ids(t))
        assertEquals(Row.Phase(0, 1..4), laid(t)[2])
        assertEquals(Row.Tasks(0, 5), laid(t)[3])
    }

    @Test
    fun `narration before a sub-agent stands above its phase`() {
        val t = one(text("I'll hand the audit to a subagent."), agent(), text("It's on it."))
        assertEquals(listOf(Row.Text(0, 0, 0..33), Row.Phase(0, 1..1), Row.Text(0, 2, 0..10)), laid(t).subList(2, 5))
    }

    @Test
    fun `a reply stopped before anything came has no fold`() {
        assertEquals(listOf("u1", "u1#end"), ids(of(turn("u1", emptyList(), End.Failed("interrupted", 0)))))
        assertEquals("an open one keeps it for its live line", listOf("u1", "u1#fold", "u1#live"), ids(of(turn("u1", emptyList(), null))))
    }

    @Test
    fun `a question ends the phase and stands alone`() {
        val t = one(shell(), call(ToolKind.Questions(emptyList()), CallStatus.Ok), shell())
        assertEquals(listOf(Row.Phase(0, 0..0), Row.Question(0, 1), Row.Phase(0, 2..2)), laid(t).subList(2, 5))
    }

    @Test
    fun `a page shown stands apart from the work while one rendering or failed stays a step`() {
        fun page(status: CallStatus) = call(ToolKind.Page("Q3", "", "/r/q3.html"), status)
        val t = one(shell(), page(CallStatus.Ok), shell())
        assertEquals(listOf(Row.Phase(0, 0..0), Row.Page(0, 1), Row.Phase(0, 2..2)), laid(t).subList(2, 5))
        assertEquals(Row.Phase(0, 0..1), laid(one(shell(), page(CallStatus.Running)))[2])
        assertEquals(Row.Phase(0, 0..1), laid(one(shell(), page(CallStatus.Failed)))[2])
        assertEquals("nothing to show", Row.Phase(0, 0..0), laid(one(call(ToolKind.Page("Q3", "", ""), CallStatus.Ok)))[2])
    }

    @Test
    fun `an HTML file written stands apart like a page, but an edit to one stays a step`() {
        val t = one(shell(), call(ToolKind.Write("/r/site.html"), CallStatus.Ok), shell())
        assertEquals(listOf(Row.Phase(0, 0..0), Row.Page(0, 1), Row.Phase(0, 2..2)), laid(t).subList(2, 5))
        val steps = listOf(
            call(ToolKind.Write("/r/site.css"), CallStatus.Ok),
            call(ToolKind.Edit("/r/site.html"), CallStatus.Ok),
            call(ToolKind.Write("/r/site.html"), CallStatus.Running),
        )
        for (step in steps) assertEquals(Row.Phase(0, 0..2), laid(one(shell(), step, shell()))[2])
    }

    @Test
    fun `HTML is told by its extension in any case`() {
        assertTrue(isHtml("/r/site/index.html") && isHtml("page.HTM") && isHtml("C:\\out\\Report.Html"))
        assertFalse(isHtml("/r/notes.md") || isHtml("/r/html") || isHtml("/r/.html") || isHtml("/r/page.html.bak"))
    }

    @Test
    fun `a turn the agent begins itself heads its own reply`() {
        val t = of(
            turn("u1", listOf(agent()), done), own("n1", listOf(shell(), text("reported")), done), own("c", listOf(compacted()), done),
            own("n2", listOf(text("resumed")), null),
        )
        assertEquals("a compaction gets none", listOf(0, 1, 3), laid(t).filterIsInstance<Row.Fold>().map { it.turn })
        assertEquals(1, foldOf(t, 1))
        assertEquals(3, foldOf(t, 3))
        assertEquals(listOf(0..0, 3..3), listOf(folded(t, 0), folded(t, 3)))
    }

    @Test
    fun `a reply is at work while its turn is open or a sub-agent it started runs`() {
        val t = of(turn("u1", listOf(agent(), agent()), done), turn("u2", listOf(shell()), null))
        assertTrue(atWorkOn(t, 0..0) && atWorkOn(t, 1..1))
        assertEquals("an open turn's agents aren't in the background yet", 2, inBackground(t.copy(turns = t.turns + turn("u3", listOf(agent()), null))).size)
        assertFalse(atWorkOn(one(shell()), 0..0))
    }

    @Test
    fun `row ids stay the same when a tool finishes`() {
        val running = of(turn("u1", listOf(call(ToolKind.Shell("ls"), CallStatus.Running)), null))
        val finished = of(turn("u1", listOf(shell(), text("done")), null))
        assertEquals(listOf("u1", "u1#fold", "u1#p0", "u1#live"), ids(running))
        assertEquals(listOf("u1", "u1#fold", "u1#p0", "u1#1.0", "u1#live"), ids(finished))
    }

    @Test
    fun `exchanges get fourteen and their parts six`() {
        val t = of(turn("u1", listOf(shell(), text("a\n\nb"), compacted()), done), turn("u2", emptyList(), null))
        val r = rows(t, 1, true)
        // prompt, fold, phase, a, b, compacted, end, prompt, fold, pending, sending, live
        assertEquals(listOf(16, 6, 0, 6, 10, 8, 6, 14, 6, 14, 0, 6), r.indices.map { topGap(r.getOrNull(it - 1), r[it]) })
    }

    @Test
    fun `splice replaces only rows after the shared prefix`() {
        assertEquals(Splice(Span(2, 3), 2), splice(listOf("a", "b", "working"), listOf("a", "b", "c", "working")))
        assertEquals(Splice(Span(2, 2), 0), splice(listOf("a", "b"), listOf("a", "b")))
        assertEquals(Splice(Span(1, 2), 0), splice(listOf("a", "b"), listOf("a")))
    }

    @Test
    fun `sending shows only while a send is on its way`() {
        val open = of(turn("u1", emptyList(), done), turn("u2", listOf(shell()), null))
        assertEquals("the live line says the agent works", Row.Live(1), laid(open).last())
        val ended = one(shell())
        assertEquals(Row.End(0), laid(ended).last())
        assertEquals(listOf(Row.Pending(0), Row.Working), rows(ended, 1, true).drop(4))
        assertEquals("a send not delivered waits on no one", listOf(Row.Pending(0)), rows(ended, 1, false).drop(4))
        assertEquals(listOf(Row.Compacted(0, 0)), laid(of(own("c", listOf(compacted()), null))))
    }

    @Test
    fun `the live line trails only the last reply while the agent works on it`() {
        val t = of(turn("u1", listOf(agent()), done), turn("u2", listOf(shell()), done), own("n1", listOf(shell()), null))
        assertEquals("the turn the agent began itself heads its own reply", 2, liveTail(t))
        assertEquals("a send waits above the live line", listOf(Row.Phase(2, 0..0), Row.Pending(0), Row.Working, Row.Live(2)), rows(t, 1, true).takeLast(4))
        assertNull(liveTail(one(shell())))
        assertNull(liveTail(Transcript()))
    }

    @Test
    fun `a command left in the background leaves the agent idle`() {
        val t = of(turn("u1", listOf(call(ToolKind.Shell("bun run dev"), CallStatus.Running), shell()), done))
        assertFalse(atWorkOn(t, 0..0))
    }

    @Test
    fun `a background sub-agent keeps the agent at work after its turn ends`() {
        fun sub(status: CallStatus) = call(ToolKind.Agent(SubAgent("")), status)
        val running = of(turn("u1", listOf(sub(CallStatus.Running)), done), turn("u2", listOf(shell()), done))
        assertTrue("its turn ended, but its sub-agent runs on", atWorkOn(running, 0..0))
        assertFalse(atWorkOn(of(turn("u1", listOf(sub(CallStatus.Ok)), done)), 0..0))
    }

    @Test
    fun `the live line follows the newest exchange while a sub-agent runs in the background`() {
        val t = of(turn("u1", listOf(agent()), done), turn("u2", listOf(shell()), done))
        assertEquals(1, liveTail(t))
        assertEquals(Row.Live(1), laid(t).last())
    }

    @Test
    fun `a turn the agent begins after a background sub-agent finished reports it`() {
        fun sub(at: Long, ms: Long) = Block.Tool(Call("a", "", ToolKind.Agent(SubAgent("")), CallStatus.Ok, durationMs = ms, at = at))
        val reporting = own("n1", listOf(Block.Text(Message("r", 10_500, "It found two."))), done)
        fun ended(block: Block) = turn("u1", listOf(block), End.Done(1_000))
        val t = of(ended(sub(100, 10_000)), reporting)
        assertEquals(1, reported(t, 1).size)
        assertEquals(listOf("u1", "u1#fold"), ids(t).take(2))
        assertTrue("n1#notice" in ids(t))
        assertTrue("the turn waited for it, so it reported in that turn", reported(of(ended(sub(100, 500)), reporting), 1).isEmpty())
    }

    @Test
    fun `each turn the agent begins itself is a reply timed on its own`() {
        fun reporting(id: String, ms: Long) = own(id, listOf(text("a sub-agent reported")), End.Done(ms))
        val t = of(
            turn("u1", listOf(agent()), done), reporting("n1", 5_000), reporting("n2", 7_000), own("c", listOf(compacted()), done),
            turn("u2", listOf(shell()), null),
        )
        assertEquals("a footer under each", listOf(0..0, 1..1, 2..2, 3..3), (0..3).map { reply(t, it) })
        assertEquals(7_000L, worked(t, 2..2))
        assertNull("an open turn hasn't worked yet", worked(t, 4..4))
    }

    @Test
    fun `what set the agent going heads its turn, and an error it went on after stands in place`() {
        fun notice(text: String, error: Boolean) = Block.Notice(msg(text), error)
        val t = of(
            turn("u1", listOf(text("Hi.")), done),
            own("n1", listOf(notice("Stop hook: run the tests", false), shell(), notice("API Error", true), shell(), text("Done.")), done),
        )
        assertEquals(listOf("n1#0", "n1#fold", "n1#p1", "n1#2", "n1#p3", "n1#4.0", "n1#end"), ids(t).drop(4))
        assertEquals(Row.Note(1, 0), laid(t)[4])
    }

    @Test
    fun `a command that finished in the background is reported like a sub-agent`() {
        val cmd = Block.Tool(Call("b", "", ToolKind.Shell("cargo test"), CallStatus.Failed, durationMs = 10_000, at = 100))
        val t = of(turn("u1", listOf(cmd), End.Done(1_000)), own("n1", listOf(Block.Text(Message("r", 10_500, "It failed."))), done))
        assertEquals(1, reported(t, 1).size)
    }

    @Test
    fun `a call that finished after its turn failed is reported by the turn it set going`() {
        fun cmd(ms: Long) = Block.Tool(Call("b", "", ToolKind.Shell("cargo test"), CallStatus.Ok, durationMs = ms, at = 100))
        fun failed(block: Block) = turn("u1", listOf(block), End.Failed("API Error: Connection lost", 1_000))
        val reporting = own("n1", listOf(Block.Text(Message("r", 10_500, "Tests pass."))), done)
        assertEquals(1, reported(of(failed(cmd(10_000)), reporting), 1).size)
        assertTrue("it ended before the error did", reported(of(failed(cmd(500)), reporting), 1).isEmpty())
    }

    @Test
    fun `a prompt sent mid-turn carries on the reply it came into`() {
        val t = of(turn("u1", listOf(think(), shell()), null), turn("u2", listOf(shell(), text("Done.")), done))
        assertEquals("the steer stands between the work it divides", listOf("u1", "u1#fold", "u1#p0", "u2", "u2#p0", "u2#1.0", "u2#end"), ids(t))
        assertEquals(0, foldOf(t, 1))
        assertNull(reply(t, 0))
        assertEquals("one footer for the whole reply", 0..1, reply(t, 1))
        assertEquals("the agent times the turn once", 1L, worked(t, 0..1))
    }

    @Test
    fun `a reply stays at work while the agent works past a steer`() {
        val t = of(turn("u1", listOf(think(), shell()), null), turn("u2", listOf(shell()), null))
        assertTrue("the work before the steer stays open", atWorkOn(t, 0..1))
        assertEquals(0, liveTail(t))
        assertTrue(atWork(t))
    }
}
