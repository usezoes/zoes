package app.zoes.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MotionTest {
    private fun words(n: Int) = "word ".repeat(n)

    @Test
    fun `a chunk landing at once shows word by word within a second and a half`() {
        val text = words(128)
        val r = Reveal.shown(0, 0).arrive(text.length, 0)
        assertEquals(0, r.cut(text, 0))
        val half = r.cut(text, 700)
        assertTrue("$half", half in 300..339)
        assertTrue(text.take(half).endsWith("word"))
        assertEquals(text.length, r.cut(text, 1400))
    }

    @Test
    fun `a few words still take the quickest reveal`() {
        val text = words(2)
        val r = Reveal.shown(0, 0).arrive(text.length, 0)
        assertEquals(4, r.cut(text, 100))
        assertEquals(text.length, r.cut(text, 300))
    }

    @Test
    fun `text arriving mid reveal carries on from what shows`() {
        val text = words(128)
        val first = Reveal.shown(0, 0).arrive(320, 0)
        val more = first.arrive(text.length, 500)
        assertEquals(first.cut(text, 500), more.cut(text, 500))
        assertEquals(text.length, more.cut(text, 1900))
    }

    @Test
    fun `a reveal moves until its last word has faded in`() {
        assertFalse(Reveal.shown(0, 0).moving(Reveal.FADE_MS.toLong()))
        val r = Reveal.shown(0, 0).arrive(10, 0)
        assertTrue(r.moving(300L + Reveal.FADE_MS - 1))
        assertFalse(r.moving(300L + Reveal.FADE_MS))
    }

    @Test
    fun `text already there or rewritten shows at once`() {
        val text = "héllo wörld"
        assertEquals(text.length, Reveal.shown(text.length, 0).cut(text, 0))
        assertEquals(5, Reveal.shown(0, 0).arrive(text.length, 0).arrive(5, 10).cut("hé lo", 10))
    }

    @Test
    fun `a later block of a message shows only once the reveal reaches it`() {
        val block = words(64)
        val r = Reveal.shown(0, 0).arrive(block.length * 2, 0)
        assertEquals(0, r.cut(block, 500, offset = block.length))
        assertTrue(r.cut(block, 900, offset = block.length) in 1 until block.length)
        assertEquals(block.length, r.cut(block, 1400, offset = block.length))
    }

    @Test
    fun `a block that ended before the reveal began shows whole for all of it`() {
        val r = Reveal.shown(50, 0).arrive(90, 0)
        assertFalse(r.reaches(50))
        assertTrue(r.reaches(51))
    }

    @Test
    fun `a block the reveal has gone past stops fading, and the one it is in does not`() {
        val r = Reveal.shown(0, 0).arrive(320, 0)
        assertFalse(r.past(160, 500))
        assertTrue(r.past(160, 510))
        assertFalse(r.past(320, 5000))
    }

    @Test
    fun `only text that grew since the last update streams in`() {
        fun text(id: String, s: String) = Block.Text(Message(id, 0, s))
        val t = Transcript(listOf(Turn("u", null, listOf(text("same", "word word"), text("grew", "word word word"), text("new", "word word")))))
        val reveals = streamIn(emptyMap(), mapOf("same" to 9, "grew" to 4), t, 0)
        assertEquals(setOf("grew", "new"), reveals.keys)
        assertEquals(4, reveals.getValue("grew").cut("word word word", 0))
        assertEquals(0, reveals.getValue("new").cut("word word", 0))
        assertTrue(streamIn(reveals, textLengths(t), t, 2000).isEmpty())
    }

    @Test
    fun `text an older page brings in ahead of what is held streams nothing in`() {
        fun turn(id: String, vararg texts: String) = Turn(id, null, texts.map { Block.Text(Message(it, 0, "word word")) })
        val t = Transcript(listOf(turn("t", "older", "held"), turn("u", "late", "new")))
        assertEquals(setOf("new"), streamIn(emptyMap(), mapOf("held" to 9, "late" to 9), t, 0).keys)
        assertEquals(setOf("late", "new"), streamIn(emptyMap(), mapOf("held" to 9), t, 0).keys)
    }

    @Test
    fun `the jump button shows past 320 and hides at two`() {
        assertEquals(listOf(false, true), listOf(320f, 321f).map { jumpVisibility(false, it) })
        assertEquals(listOf(true, false), listOf(100f, 2f).map { jumpVisibility(true, it) })
    }

    @Test
    fun `the held prompt is the last sent, but for steers into its turn`() {
        val rows = listOf(Row.Prompt(0), Row.Text(0, 0, 0..3), Row.Prompt(1), Row.Fold(1), Row.Pending(0))
        assertEquals(listOf(4, 2), listOf(0, 1).map { PromptHold.row(rows, it) })
        assertEquals(null, PromptHold.row(listOf(Row.Fold(0)), 0))
        assertEquals(listOf(700f, 0f), listOf(100f, 900f).map { PromptHold.room(800f, it) })
    }

    @Test
    fun `the rest of a turn waits for its prompt to land, then fades up`() {
        val landed = PromptEntrance.RISE_MS.toLong()
        assertEquals(listOf(0f, 0f, 0f), listOf(PromptEntrance.slide(0), PromptEntrance.fade(0), PromptEntrance.rest(landed)))
        assertEquals(listOf(1f, 1f, 1f), listOf(PromptEntrance.slide(landed), PromptEntrance.fade(landed), PromptEntrance.rest(PromptEntrance.DURATION_MS.toLong())))
    }
}
