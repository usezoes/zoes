package app.zoes.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WizardTest {
    private fun question(text: String, options: Int, multi: Boolean) = Question("Pick", text, (1..options).map { Choice("o$it") }, multi)

    private fun wizard(vararg questions: Question) = Wizard(questions.toList())

    @Test
    fun `a single pick moves on by itself, but not on the last page nor among several`() {
        val w = wizard(question("Which?", 2, false), question("Many?", 2, true), question("Last?", 2, false))
        assertTrue(w.advances)
        assertFalse(w.next().advances)
        assertFalse(w.next().next().advances)
    }

    @Test
    fun `the last page offers to send the answers`() {
        val w = wizard(question("A?", 2, false), question("B?", 2, false))
        assertEquals("Next", w.primary)
        assertEquals("Send answers", w.next().primary)
    }

    @Test
    fun `a page waits for a pick or for words`() {
        val w = wizard(question("A?", 2, false))
        assertFalse(w.canAdvance)
        assertFalse(w.type("  ").canAdvance)
        assertTrue(w.type("neither").canAdvance)
        assertTrue(w.select(0).canAdvance)
    }

    @Test
    fun `going back slides the other way and keeps the pick`() {
        val w = wizard(question("A?", 2, false), question("B?", 2, false)).select(1).next()
        assertTrue(w.forward)
        val back = w.back()
        assertFalse(back.forward)
        assertEquals(0, back.page)
        assertTrue(back.shows(1))
    }

    @Test
    fun `a second pick replaces a single answer and joins or leaves several`() {
        val one = wizard(question("Which?", 3, false)).select(0).select(2)
        assertEquals(listOf(false, false, true), (0..2).map(one::shows))
        val many = wizard(question("Which?", 3, true)).select(0).select(2).select(0)
        assertEquals(listOf(false, false, true), (0..2).map(many::shows))
    }

    @Test
    fun `a pick over typed words clears them and the picks they hid`() {
        val w = wizard(question("Which?", 3, true)).select(0).type("foo")
        assertFalse(w.shows(0))
        val picked = w.select(1)
        assertEquals("", picked.typed[0])
        assertTrue(picked.shows(1))
        assertFalse(picked.shows(0))
    }

    @Test
    fun `answers are keyed by question text and typed words win over picks`() {
        val w = wizard(question("Which files?", 3, true), question("Why?", 2, false)).select(0).select(2).next().select(0).type("  because  ")
        assertEquals(mapOf("Which files?" to "o1, o3", "Why?" to "because"), w.answers())
    }
}
