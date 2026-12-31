package app.zoes.chat

import org.junit.Assert.assertEquals
import org.junit.Test

class PromptTextTest {
    @Test
    fun `a folded prompt reads its line breaks as spaces`() {
        assertEquals("Fix these: 1) filter 2) sort", promptLine("Fix these:\n1) filter\n\n  2) sort "))
    }

    @Test
    fun `a sent prompt splits back into its text and image paths`() {
        val block = "# Attached images\n\n- /h/a.png\n- /h/b c.png"
        val images = listOf("/h/a.png", "/h/b c.png")
        assertEquals("Fix CI" to images, splitImages("Fix CI\n\n$block"))
        assertEquals("" to images, splitImages(block))
        for (typed in listOf("Fix CI", "Explain\n\n# Attached images\n\nthis heading")) assertEquals(typed to emptyList<String>(), splitImages(typed))
    }
}
