package app.zoes.chat

import app.zoes.wire.AgentTimeline
import app.zoes.wire.TaskItem
import app.zoes.wire.TimelineBody
import app.zoes.wire.TimelineItem
import app.zoes.wire.ToolCall
import app.zoes.wire.ToolDetail
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

private val go = user("go")
private val ok = result()

private fun change(remeasure: IntRange, replace: IntRange, count: Int) =
    Change(Span(remeasure.first, remeasure.last + 1), Span(replace.first, replace.last + 1), count)

private fun bash(seq: Int, status: String) =
    item(seq, tool("t1", "Bash", ToolDetail.Shell("make"), status, "x\n".repeat(40)))

private fun page(items: List<TimelineItem>, hasOlder: Boolean) = AgentTimeline("a", 1, items, hasOlder, items.lastOrNull()?.seq ?: 0)

private fun seqs(held: Held) = held.items.map { it.seq }

private fun fullSplice(old: Transcript, new: Transcript): Change? {
    val oldRows = rows(old, 0, false)
    val newRows = rows(new, 0, false)
    val (range, count) = splice(oldRows.map { it.id(old) }, newRows.map { it.id(new) })
    val first = (0 until range.start).firstOrNull { oldRows[it] != newRows[it] || !sameContent(old.turns, 0, new, newRows[it]) }
        ?: range.start
    return if (first < range.end || count > 0) Change(Span(first, range.start), range, count) else null
}

private fun replay(updates: List<TimelineItem>) {
    val s = Session()
    var held = Held()
    var shown = Transcript()
    updates.forEachIndexed { n, v ->
        held = held.stream(v)
        val change = s.update(held.items)
        val full = fold(held.items)
        val r = rows(full, 0, false)
        assertEquals("update $n", full, s.transcript)
        assertEquals("update $n", r, s.rows)
        assertEquals("update $n", r.map { it.id(full) }, s.ids)
        assertEquals("update $n", fullSplice(shown, full), change)
        shown = full
    }
}

private fun generated(count: Int): List<TimelineItem> {
    var rng = 0x2545_f491_4f6c_dd1duL
    fun roll(n: Int): Int {
        rng = rng xor (rng shl 13)
        rng = rng xor (rng shr 7)
        rng = rng xor (rng shl 17)
        return (rng % n.toULong()).toInt()
    }
    val out = ArrayList<TimelineItem>()
    val running = ArrayList<TimelineItem>()
    val agents = ArrayList<String>()
    fun callOf(v: TimelineItem) = (v.body as TimelineBody.Tool).call
    for (n in 0 until count) {
        var seq = 10 * n + 10
        var parent: String? = null
        val r = roll(100)
        val body: TimelineBody = when {
            r < 8 -> TimelineBody.User("prompt $n")
            r < 10 -> TimelineBody.Result(roll(4) > 0, 0, "interrupted")
            r < 30 -> TimelineBody.Assistant("reply $n\n\n- one\n- two\n\nthe end of $n")
            r < 35 -> TimelineBody.Thinking("thought $n")
            r < 55 -> {
                val (name, detail) = listOf(
                    "Bash" to ToolDetail.Shell("make"), "Read" to ToolDetail.Read("a.rs"), "Task" to ToolDetail.Task("audit"),
                )[roll(3)]
                if (name == "Task") agents.add("tu$n")
                TimelineBody.Tool(ToolCall("tu$n", name, detail, ToolCall.RUNNING))
            }
            r in 55 until 70 && running.isNotEmpty() -> {
                val ix = if (roll(5) == 0) roll(running.size) else running.size - 1
                val c = running.removeAt(ix)
                agents.removeAll { it == callOf(c).toolUseId }
                val call = callOf(c).copy(status = listOf(ToolCall.OK, ToolCall.ERROR)[roll(2)], output = "out $n")
                if (roll(2) == 0) {
                    out.add(c.copy(body = TimelineBody.Tool(call)))
                    continue
                }
                TimelineBody.Tool(call)
            }
            r in 70 until 82 && agents.isNotEmpty() -> {
                parent = agents[if (roll(5) == 0) roll(agents.size) else agents.size - 1]
                if (roll(5) == 0) {
                    agents.add("tu$n")
                    TimelineBody.Tool(ToolCall("tu$n", "Task", ToolDetail.Task("deeper"), ToolCall.RUNNING))
                } else {
                    TimelineBody.Assistant("sub $n")
                }
            }
            r in 82 until 84 -> TimelineBody.Tasks(listOf(TaskItem("todo $n", "in_progress")))
            r in 84 until 85 -> TimelineBody.Compact("auto")
            r in 85 until 87 -> TimelineBody.Assistant("  ")
            r in 87 until 89 -> {
                parent = "gone"
                TimelineBody.Assistant("orphan $n")
            }
            r in 89 until 91 -> {
                seq = 10 * roll(n + 1) + 5
                TimelineBody.Assistant("late $n")
            }
            else -> TimelineBody.Assistant("short $n")
        }
        val v = TimelineItem("g$n", seq, 10L * n + 10, body, parent)
        if (body is TimelineBody.Tool && body.call.status == ToolCall.RUNNING) running.add(v)
        if (body is TimelineBody.Assistant && parent == null) {
            val text = body.text
            for (cut in text.indices.filter { text[it] == '\n' }) out.add(v.copy(body = TimelineBody.Assistant(text.substring(0, cut))))
        }
        out.add(v)
    }
    return out
}

class SessionTest {
    @Test
    fun `a session moves only the rows that changed`() {
        val s = Session()
        val items = mutableListOf(item(1, go))
        assertEquals(change(0 until 0, 0 until 0, 3), s.update(items))
        assertEquals(listOf("i1", "i1#fold", "i1#live"), s.ids)
        assertNull("nothing moved", s.update(items))
        items.add(item(2, assistant("on it")))
        assertEquals("the prompt and fold rows stay", change(2 until 2, 2 until 3, 2), s.update(items))
        assertEquals(listOf("i1", "i1#fold", "i1#0.0", "i1#live"), s.ids)
    }

    @Test
    fun `a tool finishing replaces its turn's rows though their ids hold`() {
        val s = Session()
        s.update(listOf(item(1, go), bash(2, ToolCall.RUNNING)))
        val items = listOf(item(1, go), bash(2, ToolCall.OK))
        assertEquals("the phase and the live line under it are measured afresh", change(2 until 4, 4 until 4, 0), s.update(items))
        assertNull("a refold that changes nothing splices nothing", s.update(items.toList()))
    }

    @Test
    fun `an agent with no items shows no rows and no working row`() {
        val s = Session()
        assertNull(s.update(emptyList()))
        assertTrue(s.rows.isEmpty() && s.ids.isEmpty())
    }

    @Test
    fun `a streamed reply grows in one row until its end follows it`() {
        val s = Session()
        var items = listOf(item(1, go))
        s.update(items)
        assertEquals(listOf("i1", "i1#fold", "i1#live"), s.ids)
        listOf("The", "The transcript", "The transcript jumped.").forEachIndexed { n, text ->
            items = listOf(items[0], item(2, assistant(text)))
            val change = s.update(items)
            assertEquals("chunk $n", listOf("i1", "i1#fold", "i1#0.0", "i1#live"), s.ids)
            assertEquals(text, text(s.transcript.turns[0], 0))
            if (n > 0) assertEquals("only the growing reply and the live line are re-measured", change(2 until 4, 4 until 4, 0), change)
        }
        items = items + item(3, result(durationMs = 1200))
        assertEquals("the end takes the live line's place", change(3 until 3, 3 until 4, 1), s.update(items))
        assertEquals(listOf("i1", "i1#fold", "i1#0.0", "i1#end"), s.ids)
    }

    @Test
    fun `a pending send adds its row and drops the sending trailer once not delivered`() {
        val s = Session()
        val items = listOf(item(1, go), item(2, ok))
        s.update(items)
        assertEquals(change(3 until 3, 3 until 3, 2), s.update(items, pending = 1, sending = true))
        assertEquals(listOf("pending-0", "working"), s.ids.drop(3))
        assertEquals(change(4 until 4, 4 until 5, 0), s.update(items, pending = 1))
        assertEquals(listOf("pending-0"), s.ids.drop(3))
    }

    @Test
    fun `a refold keeps the turns before the change`() {
        val s = Session()
        val items = listOf(item(1, go), item(2, ok), item(3, user("next")))
        s.update(items)
        val first = s.transcript.turns[0]
        s.update(items + item(4, assistant("on it")))
        assertSame(first, s.transcript.turns[0])
    }

    @Test
    fun `items no longer held take their rows with them`() {
        val s = Session()
        s.update(listOf(item(1, go)))
        s.update(emptyList())
        assertTrue(s.transcript.turns.isEmpty() && s.ids.isEmpty())
        s.update(listOf(item(5, user("next"))))
        assertEquals(listOf("i5", "i5#fold", "i5#live"), s.ids)
    }

    @Test
    fun `a streamed item replaces its own id or takes its place by seq`() {
        val held = Held().stream(item(1, go)).stream(item(3, assistant("c"))).stream(item(2, assistant("b")))
        assertEquals(listOf(1, 2, 3), seqs(held))
        val grown = held.stream(item(3, assistant("cc")))
        assertEquals(TimelineBody.Assistant("cc"), grown.items[2].body)
        assertEquals(listOf(1, 2, 3), seqs(grown))
        assertSame("nothing new", grown, grown.stream(item(3, assistant("cc"))))
    }

    @Test
    fun `an older page goes in front and says whether there is more`() {
        val latest = Held().page(page(listOf(item(3, go), item(4, ok)), hasOlder = true), older = false)
        assertTrue(latest.loaded && latest.hasOlder)
        val whole = latest.page(page(listOf(item(1, go), item(2, ok)), hasOlder = false), older = true)
        assertEquals(listOf(1, 2, 3, 4), seqs(whole))
        assertTrue(!whole.hasOlder)
        assertTrue("a later latest page says nothing about older ones", !whole.page(page(listOf(item(4, ok)), hasOlder = true), older = false, after = 4).hasOlder)
    }

    @Test
    fun `a latest page past a gap drops what was held before it`() {
        val held = Held().page(page(listOf(item(1, go), item(2, ok)), hasOlder = false), older = false)
        val after = held.stream(item(9, assistant("streamed")))
        val next = after.page(page(listOf(item(8, go), item(9, assistant("streamed"))), hasOlder = true), older = false, after = 2)
        assertEquals(listOf(8, 9), seqs(next))
        assertTrue(next.hasOlder)
    }

    @Test
    fun `refolding a thousand item stream item by item matches folding it whole`() {
        val updates = generated(1000)
        assertTrue(updates.size > 1000)
        replay(updates)
    }
}
