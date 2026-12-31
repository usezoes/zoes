package app.zoes.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AccessPillTest {
    @Test
    fun `a running agent is offered every access but its own settings`() {
        assertEquals(listOf("ask", "edits", "auto", "full"), AccessPill.choices.map { it.value })
        assertEquals("Auto", AccessPill.label("auto"))
        assertEquals("Agent’s settings", AccessPill.label("settings"))
    }

    @Test
    fun `only a switch into Full asks first`() {
        assertTrue(AccessPill.confirms("full", "edits"))
        assertFalse(AccessPill.confirms("full", "full"))
        assertFalse(AccessPill.confirms("auto", "ask"))
    }
}
