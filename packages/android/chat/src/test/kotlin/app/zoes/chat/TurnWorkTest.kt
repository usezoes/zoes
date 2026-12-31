package app.zoes.chat

import app.zoes.wire.FileDiff
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TurnWorkTest {
    private fun call(id: String, kind: ToolKind, status: CallStatus = CallStatus.Ok) = Block.Tool(Call(id, "", kind, status))
    private fun edit(id: String, path: String = "a.ts") = call(id, ToolKind.Edit(path))
    private fun turn(id: String, vararg blocks: Block, ended: Boolean = true, prompt: Boolean = true) =
        Turn(id, if (prompt) Message(id, 0, id) else null, blocks.toList(), if (ended) End.Done(1000) else null)
    private fun of(vararg turns: Turn) = Transcript(turns.toList())
    private fun calls(t: Transcript, ref: TurnRef?) = ref?.let { TurnWork.of(t, it) }?.steps?.map { it.block.call?.id }

    @Test
    fun `a turn's details stay on that turn as later ones come`() {
        val first = turn("i1", edit("c1"))
        val ref = TurnRef.of(of(first), 0)
        assertEquals(listOf("c1"), calls(of(first, turn("i5", edit("c2"), edit("c3"))), ref))
    }

    @Test
    fun `a turn whose start comes in with an older page is still the one open`() {
        val ref = TurnRef.of(of(turn("i7", edit("c2"), prompt = false), turn("i9", edit("c3"))), 0)
        val whole = of(turn("i1", edit("c0")), turn("i5", edit("c1"), edit("c2")), turn("i9", edit("c3")))
        assertEquals(listOf("c1", "c2"), calls(whole, ref))
        assertNull("a rewind took it", calls(of(turn("i1", edit("c0"))), ref))
    }

    @Test
    fun `a steer's work belongs to the turn it was sent into`() {
        val t = of(turn("i1", edit("c1"), ended = false), turn("i3", call("c2", ToolKind.Shell("ls"))))
        val ref = TurnRef.of(t, 1)
        assertEquals("i1", ref?.turn)
        assertEquals(listOf("c1", "c2"), calls(t, ref))
    }

    @Test
    fun `files read or edited in a row are one stop, each file once with what its edits came to`() {
        fun diff(added: Int) = FileDiff(additions = added, deletions = 1, lines = emptyList())
        val t = of(
            turn(
                "i1", call("r", ToolKind.Read("a.ts")), call("e1", ToolKind.Edit("a.ts", diff(2))), call("e2", ToolKind.Write("b.ts", diff(5))),
                call("e3", ToolKind.Edit("a.ts", diff(3))), call("e4", ToolKind.Edit("a.ts"), CallStatus.Failed),
            ),
        )
        val items = ActivityItem.items(TurnWork.of(t, TurnRef.of(t, 0)!!)!!)
        assertEquals(listOf(1, 3), items.filterIsInstance<ActivityItem.Files>().map { it.calls.size })
        assertEquals(listOf(ActivityItem.Change("a.ts", 5, 2), ActivityItem.Change("b.ts", 5, 1)), (items[1] as ActivityItem.Files).changes)
        assertTrue("a failure stands apart, to say why", items[2] is ActivityItem.One)
    }

    @Test
    fun `a call shown from elsewhere opens its own fold, and a failure is open already`() {
        val files = ActivityItem.Files("s", true, listOf(edit("e").call))
        assertEquals(files.fold("a.ts"), files.foldOf("e"))
        fun ran(status: CallStatus) = ActivityItem.One("s", Call("ls", "Bash", ToolKind.Shell("ls"), status)).foldOf("ls")
        assertEquals(listOf("ls", null), listOf(CallStatus.Ok, CallStatus.Failed).map(::ran))
    }

    @Test
    fun `only the newest thought of a live reply is still going on`() {
        fun think(at: Long) = Block.Thinking(Message("h$at", at, "hm"))
        fun labels(vararg blocks: Block) = of(turn("i1", *blocks, ended = false)).let { t ->
            ActivityItem.items(TurnWork.of(t, TurnRef.of(t, 0)!!)!!).map { (it as ActivityItem.Thought).label }
        }
        assertEquals(listOf("Thought for 4s", "Thinking"), labels(think(1000), think(5000)))
    }

    @Test
    fun `a read counts its lines, a search its results, and an edit its diff`() {
        fun of(kind: ToolKind, output: String?) = ToolSummary.of(Call("t", "", kind, CallStatus.Ok, output)).outcome
        assertEquals(ToolSummary.Outcome.Count("2 lines"), of(ToolKind.Read("a"), "one\ntwo\n\n"))
        assertEquals(ToolSummary.Outcome.Count("1 result"), of(ToolKind.Search("a"), "one\n"))
        assertEquals(ToolSummary.Outcome.Count("No results"), of(ToolKind.Search("a"), null))
        assertEquals(ToolSummary.Outcome.Diff(2, 1), of(ToolKind.Edit("a", FileDiff(additions = 2, deletions = 1, lines = emptyList())), null))
    }
}
