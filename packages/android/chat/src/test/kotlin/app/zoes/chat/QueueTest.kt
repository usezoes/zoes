package app.zoes.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QueueTest {
    private fun turn(id: String, end: End?) = Transcript(listOf(Turn(id, Message(id, 0, "job"), end = end)))
    private val done = turn("u1", End.Done(5))
    private val failed = turn("u1", End.Failed("Interrupted", 5))
    private fun queue(vararg texts: String) = Queue(texts.mapIndexed { i, text -> Queued(i, text) })

    @Test
    fun `queued sends go one at a time in the order queued`() {
        val queue = queue("one", "two")
        assertEquals("one", queue.next(done)?.text)
        assertEquals("two", queue.without(0).next(done)?.text)
        assertEquals(null, queue.without(0).without(1).next(done))
    }

    @Test
    fun `a stopped or failed turn holds the queue until resumed`() {
        assertTrue(queue("next").paused(failed))
        assertEquals(null, queue("next").next(failed))
        assertEquals("next", queue("next").resume(failed).next(failed)?.text)
        assertFalse(Queue().paused(failed))
    }

    @Test
    fun `a new failure after resuming pauses again`() {
        assertTrue(queue("next").resume(failed).paused(turn("u2", End.Failed("boom", 1))))
    }

    @Test
    fun `a stop pauses the queue before the turn shows it ended`() {
        assertTrue(queue("next").copy(stopping = true).paused(turn("u1", null)))
    }

    @Test
    fun `a send queued while stopping goes once the stop lands`() {
        val queue = Queue(stopping = true).add(Queued(1, "after")).stopped(failed)
        assertFalse(queue.stopping)
        assertEquals("after", queue.next(failed)?.text)
    }

    @Test
    fun `a steer the stop beat goes back to the front of the queue and waits for the user`() {
        val queue = queue("later").copy(stopping = true).add(Queued(9, "last")).stopped(done, listOf(Queued(8, "steered")))
        assertEquals(listOf("steered", "later", "last"), queue.waiting.map { it.text })
        assertEquals(null, queue.next(done))
        assertEquals("steered", queue.resume(done).next(done)?.text)
    }

    @Test
    fun `a refusal holds the queue until resumed`() {
        val refused = queue("next").copy(refused = true)
        assertTrue(refused.paused(done))
        assertFalse(refused.resume(done).paused(done))
    }

    @Test
    fun `editing a held send keeps what was typed`() {
        assertEquals("held", Queue.editing("  ", "held"))
        assertEquals("typed\n\nheld", Queue.editing("typed", "held"))
    }

    @Test
    fun `status says whether the agent works only until the transcript has a turn`() {
        assertTrue(onTurn(Transcript(), working = true))
        assertFalse(onTurn(failed, working = true))
        assertTrue(onTurn(turn("u1", null), working = false))
    }
}
