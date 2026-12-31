package app.zoes.stores

import app.zoes.wire.TimelineBody
import app.zoes.wire.TimelineItem
import org.junit.Assert.assertEquals
import org.junit.Test

class OutgoingTest {
    private fun user(seq: Int, text: String, origin: String? = null) = TimelineItem("u$seq", seq, 0, TimelineBody.User(text), origin = origin)

    private val sent = Outgoing(key = 0, text = "run the tests", sentAt = 60_000, afterSeq = 4)

    @Test
    fun `the prompt's own item, come after it was sent, settles it`() {
        assertEquals(emptyList<Outgoing>(), settle(listOf(sent), user(5, "run the tests\n")))
    }

    @Test
    fun `an older item with the same text is not its echo`() {
        assertEquals(listOf(sent), settle(listOf(sent), user(4, "run the tests")))
    }

    @Test
    fun `an item pocketd wrote itself, another text, or a reply settles nothing`() {
        assertEquals(listOf(sent), settle(listOf(sent), user(5, "run the tests", origin = "wake")))
        assertEquals(listOf(sent), settle(listOf(sent), user(5, "run the test")))
        assertEquals(listOf(sent), settle(listOf(sent), TimelineItem("a5", 5, 0, TimelineBody.Assistant("run the tests"))))
    }

    @Test
    fun `the same text sent twice settles one send per echo, oldest first`() {
        val again = sent.copy(key = 1)
        assertEquals(listOf(again), settle(listOf(sent, again), user(5, "run the tests")))
    }

    @Test
    fun `a send that failed for a lost reply was still delivered if its echo comes`() {
        val failed = sent.copy(failure = "Not connected")
        assertEquals(emptyList<Outgoing>(), settle(listOf(failed), user(5, "run the tests")))
    }

    @Test
    fun `an echo with its spaces tidied settles the send`() {
        val spaced = sent.copy(text = "fix  the\n\ntests")
        assertEquals(emptyList<Outgoing>(), settle(listOf(spaced), user(5, "fix the tests")))
    }

    @Test
    fun `prompts the agent took as one, joined by newlines, settle together`() {
        val one = sent.copy(key = 1, text = "one")
        val two = sent.copy(key = 2, text = "two")
        val three = sent.copy(key = 3, text = "three")
        assertEquals(listOf(three), settle(listOf(one, two, three), user(5, "one\ntwo")))
    }

    @Test
    fun `text left in the agent's input runs on into the prompt it echoes, which still settles the send`() {
        val one = sent.copy(key = 1, text = "one")
        val two = sent.copy(key = 2, text = "two")
        assertEquals(emptyList<Outgoing>(), settle(listOf(one, two), user(5, "zero\none\ntwo")))
        assertEquals(emptyList<Outgoing>(), settle(listOf(two), user(5, "zerotwo")))
        assertEquals(listOf(two), settle(listOf(two), user(5, "two zero")))
    }

    @Test
    fun `an echo that is one send whole settles it, not a shorter one it ends with`() {
        val short = sent.copy(key = 1, text = "tests")
        assertEquals(listOf(short), settle(listOf(short, sent), user(5, "run the tests")))
    }

    @Test
    fun `a prompt sent before the chat caught up is told from an older one by its time`() {
        val early = sent.copy(afterSeq = null)
        fun echo(ts: Long) = TimelineItem("u5", 5, ts, TimelineBody.User("run the tests"))
        assertEquals(listOf(early), settle(listOf(early), echo(49_999)))
        assertEquals(emptyList<Outgoing>(), settle(listOf(early), echo(50_000)))
    }

    @Test
    fun `a prompt reads as not delivered two minutes after it was sent, or after the turn it waited out ended`() {
        assertEquals(1L, graceLeft(sent, idleSince = 0, onTurn = false, now = 179_999))
        assertEquals(0L, graceLeft(sent, idleSince = 0, onTurn = false, now = 180_000))
        assertEquals(1L, graceLeft(sent, idleSince = 500_000, onTurn = false, now = 619_999))
        assertEquals(120_000L, graceLeft(sent, idleSince = 0, onTurn = true, now = 900_000))
    }

    @Test
    fun `a shell command the agent echoes with a space after its mark settles the send`() {
        assertEquals(emptyList<Outgoing>(), settle(listOf(sent.copy(text = "!ls")), user(5, "! ls")))
    }

    @Test
    fun `a send that failed between two the agent joined doesn't hold them back`() {
        val one = sent.copy(key = 1, text = "one")
        val refused = sent.copy(key = 2, text = "x", failure = "refused")
        val two = sent.copy(key = 3, text = "two")
        assertEquals(listOf(refused), settle(listOf(one, refused, two), user(5, "one\ntwo")))
    }

    @Test
    fun `a slash command with a name is a command, a path is a prompt`() {
        assertEquals(listOf(true, true, false, false, false), listOf("/clear", "/model opus", "/tmp/x.log is big", "/", "fix /clear").map(::isCommand))
    }
}
