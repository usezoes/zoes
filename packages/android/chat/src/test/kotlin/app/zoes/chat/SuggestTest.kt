package app.zoes.chat

import app.zoes.wire.Command
import org.junit.Assert.assertEquals
import org.junit.Test

class SuggestTest {
    private val claude = Adapter("claude")

    private fun commands(text: String, listed: List<String> = emptyList()) =
        suggestions(text, text.length, claude, listed.map { Command(it) }, emptyList(), emptyList()) as Suggestions.Commands

    private fun picked(text: String, name: String, listed: List<String> = emptyList()): Pick {
        val list = commands(text, listed)
        return pick(list, list.rows.indexOfFirst { it.name == name }, text, text.length, claude)
    }

    @Test
    fun `a command is typed from a slash that starts a word to its first space`() {
        assertEquals(0 to "mo", word("/mo", 3, '/'))
        assertEquals(0 to "", word("/", 1, '/'))
        assertEquals(null, word("/model haiku", 12, '/'))
        assertEquals(0 to "mo", word("/model haiku", 3, '/'))
        assertEquals(4 to "mo", word("see /mo", 7, '/'))
        assertEquals(null, word("src/main", 8, '/'))
    }

    @Test
    fun `a mention starts the draft or follows whitespace`() {
        assertEquals(8 to "src/ma", word("look at @src/ma", 15, '@'))
        assertEquals(5 to "", word("line\n@", 6, '@'))
        assertEquals(null, word("mail me@host", 12, '@'))
        assertEquals(6 to "a", word("tiếng @a", 8, '@'))
    }

    @Test
    fun `files the agent touched come first, latest first, then the rest`() {
        val files = listOf("a.rs", "b.rs", "c.rs", "readme.md")
        assertEquals(listOf("c.rs", "b.rs", "a.rs"), rank("rs", listOf("c.rs", "b.rs"), files))
        assertEquals(files, rank("", emptyList(), files))
        assertEquals(listOf("readme.md"), rank("READ", emptyList(), files))
    }

    @Test
    fun `a picked file replaces the mention and the cursor follows it`() {
        assertEquals(Pick.Draft("fix @src/main.rs please", 17), replaced("fix @ma please", 4, 7, "@src/main.rs"))
        assertEquals(Pick.Draft("@main.rs ", 9), replaced("@ma", 0, 3, "@main.rs"))
    }

    @Test
    fun `a command the agent runs goes in the draft, ready for its argument, and one the phone runs runs`() {
        assertEquals(Pick.Draft("/goal ", 6), picked("/go", "goal"))
        assertEquals(Pick.Run(LocalCommand.MODEL, ""), picked("/mo", "model"))
    }

    @Test
    fun `a slash past the draft's start lists only what can go mid prompt and replaces only its word`() {
        assertEquals(listOf("implement", "goal"), commands("ok /", listOf("implement")).rows.map { it.name })
        assertEquals(Pick.Draft("ok /implement ", 14), picked("ok /imp", "implement", listOf("implement")))
        assertEquals("a slash after only whitespace still starts it", 5, commands(" \n/", listOf("implement")).count)
    }

    @Test
    fun `a command typed in full leads`() {
        assertEquals(1, commands("/model", listOf("remodel")).lead)
        assertEquals(0, commands("/mod", listOf("remodel")).lead)
    }

    @Test
    fun `a list nothing matches isn't shown`() {
        assertEquals(null, suggestions("/zzz", 4, claude, emptyList(), emptyList(), emptyList()))
        assertEquals(null, suggestions("@zzz", 4, claude, emptyList(), listOf("a.rs"), emptyList()))
        assertEquals(null, suggestions("hello", 5, claude, emptyList(), listOf("a.rs"), emptyList()))
    }

    @Test
    fun `touched files under the agent's folder come latest first, once each, with a sub-agent's`() {
        fun tool(kind: ToolKind) = Block.Tool(Call("", "", kind, CallStatus.Ok))
        fun transcript(vararg blocks: Block) = Transcript(listOf(Turn("", blocks = blocks.toList())))
        val sub = transcript(tool(ToolKind.Edit("/r/b.rs")))
        val t = transcript(
            tool(ToolKind.Read("/r/a.rs")), tool(ToolKind.Agent(SubAgent("", sub))), tool(ToolKind.Shell("ls")), tool(ToolKind.Read("/r/a.rs")),
            tool(ToolKind.Read("/x/z.rs")), tool(ToolKind.Write("/r/c.rs")),
        )
        assertEquals(listOf("c.rs", "a.rs", "b.rs"), touched(t, "/r"))
    }

    @Test
    fun `a new session lists the skills and only the commands sent as prompts`() {
        val listed = listOf(Command("ship", scope = "project"), Command("review"))
        val list = suggestions("/", 1, claude, listed, emptyList(), emptyList(), launching = true) as Suggestions.Commands
        assertEquals(setOf(CommandKind.Send), list.rows.map { it.kind }.toSet())
        assertEquals(listOf("ship" to "Project", "review" to null), list.rows.filter { it.skill }.map { it.name to it.scopeLabel })
    }
}
