package app.zoes.chat

import app.zoes.chat.Bubble.Kind
import app.zoes.chat.Bubble.Segment
import org.junit.Assert.assertEquals
import org.junit.Test

class BubbleTest {
    private fun kinds(text: String) = Bubble.segments(text).map { it.kind }
    private fun links(text: String) = Bubble.spans(text).mapNotNull { (it.kind as? Kind.Link)?.url }

    @Test
    fun `a bubble shows a skill and a file as chips, a link as a link, and code without its backticks`() {
        assertEquals(
            listOf(
                Segment("/review-pr", Kind.Command), Segment(" focus on "), Segment("connect.ts", Kind.Mention("src/connect.ts")), Segment(" and "),
                Segment("github.com/acme/ferry/issues/212", Kind.Link("https://github.com/acme/ferry/issues/212")), Segment(" with "), Segment("WalletTimeout", Kind.Code),
            ),
            Bubble.segments("/review-pr focus on @src/connect.ts and github.com/acme/ferry/issues/212 with `WalletTimeout`"),
        )
    }

    @Test
    fun `a file name or an email is no link, but an address with a scheme, a www or a path is`() {
        assertEquals(emptyList<String>(), links("fix parser.rs and notes.md, mail a@b.com, see src/utils.rs, ftp://x.com/a mailto:a@b.co"))
        assertEquals(
            listOf("https://x.io/a?b=1", "https://www.apple.com", "https://github.com/a/b"),
            links("go to https://x.io/a?b=1, then www.apple.com or (github.com/a/b)."),
        )
    }

    @Test
    fun `a mention or code swallows the link it holds, and code the chip it holds`() {
        assertEquals(listOf(Kind.Mention("github.com/a/b")), kinds("@github.com/a/b"))
        assertEquals(listOf(Kind.Code), kinds("`see github.com/a/b`"))
        assertEquals(listOf(Kind.Code), kinds("`x /review @a.rs`"))
        for (plain in listOf("a ` b", "``", "a `x\ny` b")) assertEquals(listOf(Kind.Plain), kinds(plain))
    }

    @Test
    fun `a path, an address or an MCP server's tag is no chip, and a skill leaves its punctuation out`() {
        assertEquals(listOf(Kind.Plain), kinds("see /usr/bin and /notes.md, a/b, a@b and @mcp/linear"))
        assertEquals(listOf(Segment("/review", Kind.Command), Segment(", then")), Bubble.segments("/review, then"))
        assertEquals("ui/", mentionName("src/ui/"))
    }

    @Test
    fun `lines starting with a quote mark make a block of their own`() {
        assertEquals(
            listOf(
                Bubble.Block(false, listOf(Segment("check it"))),
                Bubble.Block(true, listOf(Segment("Retries stop after 3\nand show "), Segment("WalletTimeout", Kind.Code))),
                Bubble.Block(false, listOf(Segment("Keep it short"))),
            ),
            Bubble.blocks("check it\n> Retries stop after 3\n> and show `WalletTimeout`\nKeep it short"),
        )
    }

    @Test
    fun `a blank line beside a quote is the gap between blocks`() {
        assertEquals(listOf("a", "q", "b"), Bubble.blocks("a\n\n> q\n\nb").map { it.segments.single().text })
        assertEquals(listOf("a\n\nb"), Bubble.blocks("a\n\nb").map { it.segments.single().text })
        assertEquals(emptyList<Bubble.Block>(), Bubble.blocks(""))
    }

    @Test
    fun `a quote mark needs the space after it, and is no quote mid-line`() {
        assertEquals(listOf(false, false), listOf(">tight", "a > b").map { Bubble.blocks(it).single().quote })
    }
}
