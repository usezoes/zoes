package app.zoes.chat

import org.junit.Assert.assertEquals
import org.junit.Test

class MarkdownBlocksTest {
    private fun parts(md: String) = markdownBlocks(md).map(md::substring)

    @Test
    fun `a long message becomes one part per markdown block, a list carrying on past its blank lines`() {
        val md = "## Step 1\nIntro line\nmore intro\n\n- one\n- two\n\n- three\n  continued\n\nLast."
        assertEquals(listOf("## Step 1", "Intro line\nmore intro", "- one\n- two\n\n- three\n  continued", "Last."), parts(md))
    }

    @Test
    fun `a fenced code block is never split`() {
        val md = "Run:\n```sh\nmake\n\n## not a heading\n```\nAfter\n\n~~~~\n```\n\n~~~~\n\n```unclosed\n\nrest"
        assertEquals(listOf("Run:", "```sh\nmake\n\n## not a heading\n```", "After", "~~~~\n```\n\n~~~~", "```unclosed\n\nrest"), parts(md))
    }

    @Test
    fun `inline backticks open no fence`() {
        assertEquals(2, parts("```inline``` code\n\nnext").size)
    }

    @Test
    fun `windows line endings stay out of the blocks`() {
        assertEquals(listOf("# A", "b\r\nc"), parts("# A\r\n\r\nb\r\nc\r\n"))
    }
}
