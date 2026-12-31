package app.zoes.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ComposerTest {
    @Test
    fun `working offers a stop with nothing typed and a steer with a draft`() {
        assertEquals(Action.STOP, action(working = true, stopping = false, empty = true))
        assertEquals(Action.STEER, action(working = true, stopping = false, empty = false))
        assertEquals(Action.SEND, action(working = false, stopping = false, empty = true))
        assertEquals(Action.SEND, action(working = false, stopping = true, empty = false))
    }

    @Test
    fun `a turn being stopped offers no second stop but still queues`() {
        assertEquals(Action.STOPPING, action(working = true, stopping = true, empty = true))
        assertEquals(Action.QUEUE, action(working = true, stopping = true, empty = false))
        assertEquals("Queue a follow-up…", Composer.placeholder(working = true, stopping = true))
        assertEquals(Composer.PLACEHOLDER, Composer.placeholder(working = true, stopping = false))
    }

    @Test
    fun `an ask takes the box's place even on a phone that may only watch, and a closed session has neither`() {
        assertEquals(ComposerMode.PROMPT, Composer.mode(mayPrompt = true, asks = false, closed = false))
        assertEquals(ComposerMode.WATCH_ONLY, Composer.mode(mayPrompt = false, asks = false, closed = false))
        assertEquals(ComposerMode.ASK, Composer.mode(mayPrompt = false, asks = true, closed = false))
        assertEquals(ComposerMode.CLOSED, Composer.mode(mayPrompt = true, asks = true, closed = true))
    }

    @Test
    fun `the input keeps to three rows on a short screen and five at most`() {
        assertEquals(3, Composer.rows(100f))
        assertEquals(4, Composer.rows(330f))
        assertEquals(5, Composer.rows(2000f))
    }

    @Test
    fun `Stop pressed within a second of a send is ignored`() {
        assertTrue(Composer.guardsStop(sentAt = 10_000, now = 10_400))
        assertFalse(Composer.guardsStop(sentAt = 10_000, now = 11_000))
        assertFalse(Composer.guardsStop(sentAt = null, now = 10_400))
    }

    @Test
    fun `a terminal only command points at the terminal only when the agent has its tui`() {
        assertEquals("/cost runs only in Claude's terminal. Run it there.", Composer.terminalOnly("/cost", "claude", chatOnly = false))
        assertEquals("/cost isn't available in the chat.", Composer.terminalOnly("/cost", "claude", chatOnly = true))
    }

    @Test
    fun `a folded prompt reads its line breaks as spaces`() {
        assertEquals("Fix these: 1) filter 2) sort", promptLine("Fix these:\n1) filter\n\n  2) sort "))
    }

    @Test
    fun `a prompt lists its images under its text`() {
        val images = listOf("/h/attachments/a.png", "/h/attachments/b.png")
        val block = "# Attached images\n\n- /h/attachments/a.png\n- /h/attachments/b.png"
        assertEquals("Fix CI\n\n$block", prompt(" Fix CI ", images))
        assertEquals(block, prompt("", images))
        assertEquals("Fix CI", prompt(" Fix CI ", emptyList()))
    }
}
