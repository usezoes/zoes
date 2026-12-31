package app.zoes.chat

import app.zoes.wire.ToolDetail
import app.zoes.wire.TimelineItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

class RowItemTest {
    private fun rows(items: List<TimelineItem>, asking: Boolean = false, stopping: Boolean = false, pending: List<PendingSend> = emptyList()): List<RowItem> {
        val session = Session().apply { update(items, pending.size) }
        return RowBuilder(session.transcript, session.rows, session.ids, pending, "claude", "claude-opus-5-5", asking, stopping, now = 9_000, zone = TimeZone.getTimeZone("GMT")).items()
    }

    private fun content(items: List<TimelineItem>, asking: Boolean = false) = rows(items, asking).map { it.content }
    private val ls = tool("t", "Bash", ToolDetail.Shell("ls"), "ok")

    @Test
    fun `the chat keeps the answer and leaves the work to the details`() {
        val shown = content(items(user("go"), assistant("Let me look."), ls, assistant("## Done\n\nAll good."), result(durationMs = 64_000)))
        assertEquals(
            listOf(
                RowContent.Prompt("go", emptyList(), 1000), RowContent.Speaker("Claude"), RowContent.Text("i2", "Let me look.", 0, false),
                RowContent.Text("i4", "## Done", 0, false), RowContent.Text("i4", "All good.", 9, false),
                RowContent.Footer("## Done\n\nAll good.", retry = "go", details = TurnRef("i1", "i2"), stats = "1m 4s · 0:01"),
            ),
            shown,
        )
    }

    @Test
    fun `text on either side of work left out reads as paragraphs of one message`() {
        assertEquals(listOf(16, 18, 6, 10, 6), rows(items(user("go"), assistant("a"), ls, assistant("b"), result())).map { it.gap })
    }

    @Test
    fun `a reply that only talked offers no details`() {
        assertEquals(null, (content(items(user("go"), assistant("Hi."), result())).last() as RowContent.Footer).details)
    }

    @Test
    fun `a sub-agent that failed shows, as the reply may not mention it`() {
        val failed = content(items(user("go"), task("a", "Audit", "ok"), task("b", "Lint", "error"), result())).filterIsInstance<RowContent.Failed>()
        assertEquals(listOf("b"), failed.single().calls.map { it.id })
    }

    @Test
    fun `the live line counts from the reply's start, and gives way to an ask`() {
        val live = content(items(user("go"), ls)).last() as RowContent.Working
        assertEquals("Opus 5.5 working for 7s", live.label(8_000))
        assertEquals("i1", live.details?.turn)
        assertTrue(content(items(user("go"), ls), asking = true).none { it is RowContent.Working })
    }

    @Test
    fun `a failed turn shows its error and a stopped one asks what to do instead`() {
        fun end(error: String) = content(items(user("go"), result(ok = false, error = error))).last()
        assertEquals(RowContent.Error("API Error: 529", null), end("API Error: 529"))
        assertEquals(RowContent.Interrupted("Interrupted · What should Claude do instead?", null), end("Interrupted by user"))
    }

    @Test
    fun `a send not in the transcript yet comes after it`() {
        val sent = PendingSend(3, "also the tests", failed = false)
        assertEquals(RowContent.Pending(sent), rows(items(user("go"), result()), pending = listOf(sent)).last().content)
    }
}
