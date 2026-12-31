package app.zoes.markdown

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private fun text(value: String) = MdInline.Text(value)
private fun code(value: String) = MdInline.Code(value)
private fun path(value: String, folder: Boolean = false) = MdInline.Path(value, folder)
private fun em(vararg content: MdInline) = MdInline.Emphasis(content.toList())
private fun strong(vararg content: MdInline) = MdInline.Strong(content.toList())
private fun struck(vararg content: MdInline) = MdInline.Strikethrough(content.toList())
private fun link(destination: String, vararg content: MdInline, title: String? = null) =
    MdInline.Link(destination, content.toList(), title)

private fun para(vararg content: MdInline) = MdBlock.Paragraph(content.toList())
private fun heading(level: Int, value: String) = MdBlock.Heading(level, listOf(text(value)))
private fun fence(language: String?, value: String) = MdBlock.Code(language, value, fenced = true)

private fun paragraph(markdown: String) = (parseMarkdown(markdown).first() as MdBlock.Paragraph).content

private inline fun <reified T : MdBlock> first(markdown: String) = parseMarkdown(markdown).first() as T

private val List<MdBlock>.text: String get() = joinToString("\n") { it.text }

private val MdBlock.text: String
    get() = when (this) {
        is MdBlock.Paragraph -> content.plainText
        is MdBlock.Heading -> content.plainText
        is MdBlock.ItemList -> items.joinToString("\n") { it.blocks.text }
        is MdBlock.Quote -> blocks.text
        is MdBlock.Alert -> (listOf(title.plainText) + body.map { it.text }).joinToString("\n")
        is MdBlock.Code -> code
        is MdBlock.Table -> (listOf(header) + rows).joinToString("\n") { row -> row.joinToString(" | ") { it.plainText } }
        MdBlock.Rule -> ""
    }

class ParserTest {
    @Test
    fun `nested emphasis merges text marks`() {
        assertEquals(
            listOf(text("This has "), strong(em(text("bold and italic"))), text(" text.")),
            paragraph("This has **_bold and italic_** text."),
        )
    }

    @Test
    fun `a soft break reflows to a space whatever the line ending`() {
        for (ending in listOf("\n", "\r\n", "\r")) {
            val inlines = paragraph("this sentence${ending}continues as a soft wrap")
            assertEquals(listOf(text("this sentence"), MdInline.SoftBreak, text("continues as a soft wrap")), inlines)
            assertEquals("this sentence continues as a soft wrap", inlines.plainText)
        }
    }

    @Test
    fun `a soft break reflows while a hard break survives`() {
        val inlines = paragraph("a\nb  \nc")
        assertEquals(listOf(text("a"), MdInline.SoftBreak, text("b"), MdInline.HardBreak, text("c")), inlines)
        assertEquals("a b\nc", inlines.plainText)
    }

    @Test
    fun `a hard break renders a newline`() {
        for (source in listOf("Owner: Jane  \nPersona: assistant", "Owner: Jane\\\nPersona: assistant")) {
            assertEquals(listOf(text("Owner: Jane"), MdInline.HardBreak, text("Persona: assistant")), paragraph(source))
        }
    }

    @Test
    fun `yaml frontmatter is off, giving a rule then a setext heading`() {
        assertEquals(listOf(MdBlock.Rule, heading(2, "Some text")), parseMarkdown("---\nSome text\n---"))
    }

    @Test
    fun `fenced yaml remains a code block`() {
        assertEquals(listOf(fence("yaml", "name: example")), parseMarkdown("```yaml\nname: example\n```"))
    }

    @Test
    fun `math stays literal, and code and escapes keep their dollars`() {
        val inlines = paragraph("\$x\$ `\$code\$` \\\$escaped\\\$")
        assertEquals("\$x\$ \$code\$ \$escaped\$", inlines.plainText)
        assertTrue(code("\$code\$") in inlines)
        assertEquals(listOf(text("spent \$5 and \$10 today")), paragraph("spent \$5 and \$10 today"))
    }

    @Test
    fun `an alert without a title is titled by its kind`() {
        assertEquals(
            listOf(MdBlock.Alert(MdAlertKind.WARNING, listOf(text("Warning")), listOf(para(text("Mind the gap."))))),
            parseMarkdown("> [!warning]\n> Mind the gap."),
        )
    }

    @Test
    fun `an alert takes its title from the rest of the tag line`() {
        assertEquals(
            listOf(MdBlock.Alert(MdAlertKind.TIP, listOf(text("Shortcut")), listOf(para(text("Press space."))))),
            parseMarkdown("> [!TIP] Shortcut\n> Press space."),
        )
    }

    @Test
    fun `a blockquote with an unknown tag stays a quote`() {
        assertEquals(
            listOf(MdBlock.Quote(listOf(para(text("[!DANGER]"), MdInline.SoftBreak, text("Careful."))))),
            parseMarkdown("> [!DANGER]\n> Careful."),
        )
    }

    @Test
    fun `an alert holds nested lists and code`() {
        for (tag in listOf("NOTE", "tip", "Important", "WARNING", "caution")) {
            val alert = first<MdBlock.Alert>("> [!$tag]\n> Steps:\n> - one\n>   1. inner\n> ```sh\n> make\n> ```")
            val kind = MdAlertKind.valueOf(tag.uppercase())
            assertEquals(kind, alert.kind)
            assertEquals(listOf(text(kind.title)), alert.title)
            assertEquals(para(text("Steps:")), alert.body.first())
            val list = alert.body[1] as MdBlock.ItemList
            assertEquals(true, (list.items.first().blocks.last() as MdBlock.ItemList).ordered)
            assertEquals(fence("sh", "make"), alert.body.last())
        }
    }

    @Test
    fun `an alert's title keeps its marks and its body may be empty`() {
        assertEquals(
            listOf(MdBlock.Alert(MdAlertKind.NOTE, listOf(text("Read "), strong(text("this"))), emptyList())),
            parseMarkdown("> [!NOTE] Read **this**"),
        )
    }

    @Test
    fun `a tag that isn't the quote's opening leaves it a quote`() {
        assertTrue(parseMarkdown("> Hello [!NOTE]").single() is MdBlock.Quote)
    }

    @Test
    fun `a code block without a language is labelled by how it was written`() {
        val labels = parseMarkdown("```\nfenced\n```\n\n    indented").map { (it as MdBlock.Code).label }
        assertEquals(listOf("code", "text"), labels)
    }

    @Test
    fun `a code block is labelled by its language in lowercase`() {
        assertEquals("swift", first<MdBlock.Code>("```Swift\nlet a = 1\n```").label)
    }

    @Test
    fun `a fence's language is the first word of its info string`() {
        assertEquals("typescript", first<MdBlock.Code>("```TypeScript title=\"a.ts\"\nx\n```").language)
    }

    @Test
    fun `indented code keeps its lines and is labelled text`() {
        assertEquals(listOf(MdBlock.Code(null, "a\n  b", fenced = false)), parseMarkdown("    a\n      b"))
    }

    @Test
    fun `an unclosed fence while streaming is a code block running to the end`() {
        assertEquals(
            listOf(para(text("Here:")), fence("swift", "let a = 1\n\nlet b")),
            parseMarkdown("Here:\n\n```swift\nlet a = 1\n\nlet b"),
        )
        assertEquals(listOf(fence(null, "")), parseMarkdown("```"))
    }

    @Test
    fun `a heading mark inside a fence is code, not a heading`() {
        assertEquals(listOf(fence("md", "## not a heading")), parseMarkdown("```md\n## not a heading\n```"))
    }

    @Test
    fun `a tilde fence holds backtick fences`() {
        assertEquals(listOf(fence(null, "```\ninner\n```")), parseMarkdown("~~~~\n```\ninner\n```\n~~~~"))
    }

    @Test
    fun `an inline triple backtick is code, not a fence`() {
        assertEquals(listOf(para(code("inline"), text(" code"))), parseMarkdown("```inline``` code"))
    }

    @Test
    fun `a fence indented under a list item is that item's code block`() {
        val list = first<MdBlock.ItemList>("1. Install:\n   ```sh\n   brew install x\n   ```\n2. Run")
        assertEquals(2, list.items.size)
        assertEquals(listOf(para(text("Install:")), fence("sh", "brew install x")), list.items.first().blocks)
    }

    @Test
    fun `blank lines between list items keep one loose list`() {
        val list = parseMarkdown("- one\n\n- two\n\n- three").single() as MdBlock.ItemList
        assertEquals(false, list.tight)
        assertEquals(3, list.items.size)
        assertEquals(true, first<MdBlock.ItemList>("- a\n- b").tight)
    }

    @Test
    fun `a list item carries on through an indented line`() {
        assertEquals("three continued", first<MdBlock.ItemList>("- three\n  continued").items.first().blocks.text)
    }

    @Test
    fun `an ordered list counts from its first number`() {
        val list = first<MdBlock.ItemList>("3. three\n4. four")
        assertEquals(true, list.ordered)
        assertEquals(3, list.start)
        assertEquals(listOf("three", "four"), list.items.map { it.blocks.text })
    }

    @Test
    fun `an ordered list may use parentheses and start at zero`() {
        val list = first<MdBlock.ItemList>("0) zero\n1) one")
        assertEquals(true, list.ordered)
        assertEquals(0, list.start)
    }

    @Test
    fun `nested lists mix ordered, bullet and task items`() {
        val all = parseMarkdown("1. first\n   - bullet\n     - [x] done\n     - [ ] todo\n2. second\n\n- [ ] top task")
        assertEquals(2, all.size)
        val outer = all.first() as MdBlock.ItemList
        assertEquals(true, outer.ordered)
        val inner = outer.items.first().blocks.last() as MdBlock.ItemList
        assertEquals(false, inner.ordered)
        val tasks = inner.items.first().blocks.last() as MdBlock.ItemList
        assertEquals(listOf(true, false), tasks.items.map { it.checked })
        assertEquals(listOf("done", "todo"), tasks.items.map { it.blocks.text })
        assertEquals(false, (all.last() as MdBlock.ItemList).items.first().checked)
        assertEquals(null, outer.items.last().checked)
    }

    @Test
    fun `text with CJK, emoji and right-to-left scripts keeps its characters and marks`() {
        assertEquals(listOf(text("中文"), strong(text("强调")), text("文字")), paragraph("中文**强调**文字"))
        assertEquals(listOf(text("👍🏽 "), strong(text("ok")), text(" 🎉 👨‍👩‍👧")), paragraph("👍🏽 **ok** 🎉 👨‍👩‍👧"))
        assertEquals(listOf(text("مرحبا "), strong(text("بالعالم")), text(" שלום")), paragraph("مرحبا **بالعالم** שלום"))
        assertEquals(listOf(text("日本語の"), path("パス/ファイル.md")), paragraph("日本語の`パス/ファイル.md`"))
    }

    @Test
    fun `a table keeps its alignments, header and cells`() {
        assertEquals(
            listOf(
                MdBlock.Table(
                    listOf(MdAlignment.LEFT, MdAlignment.CENTER, MdAlignment.RIGHT, MdAlignment.NONE),
                    listOf("a", "b", "c", "d").map { listOf(text(it)) },
                    listOf(listOf("1", "2", "3", "4").map { listOf(text(it)) }),
                ),
            ),
            parseMarkdown("| a | b | c | d |\n|:--|:-:|--:|---|\n| 1 | 2 | 3 | 4 |"),
        )
    }

    @Test
    fun `a table cell takes escaped pipes and inline code holding them`() {
        val table = first<MdBlock.Table>("| op | meaning |\n|---|---|\n| `a \\| b` | either \\| or |")
        assertEquals(listOf(listOf(code("a | b")), listOf(text("either | or"))), table.rows.first())
    }

    @Test
    fun `a row short of cells is padded and one with too many is cut`() {
        val table = first<MdBlock.Table>("| a | b |\n|---|---|\n| 1 |\n| 1 | 2 | 3 |")
        assertEquals(
            listOf(listOf(listOf(text("1")), emptyList()), listOf(listOf(text("1")), listOf(text("2")))),
            table.rows,
        )
    }

    @Test
    fun `a table cell holds inline marks, links and paths`() {
        val table = first<MdBlock.Table>("| file | note |\n|---|---|\n| `src/main.rs` | **bold** [link](https://x.dev) |")
        assertEquals(
            listOf(listOf(path("src/main.rs")), listOf(strong(text("bold")), text(" "), link("https://x.dev", text("link")))),
            table.rows.first(),
        )
    }

    @Test
    fun `inline code naming a file or folder is a path`() {
        assertEquals(false, pathFolder("crates/pocket/src/desktop.rs"))
        assertEquals(false, pathFolder("CHANGELOG.md"))
        assertEquals(true, pathFolder(".zoes/"))
        for (code in listOf("make app", "v*", "type:", "Desktop", "self.items", "0.1/5", "https://x.dev/a")) assertEquals(code, null, pathFolder(code))
    }

    @Test
    fun `inline code naming a path parses as a path, and other code stays code`() {
        assertEquals(
            listOf(
                text("See "), path("src/a.rs"), text(", "), path("Package.swift"), text(", "), path("docs/", folder = true), text(" and "),
                code("make app"), text("."),
            ),
            paragraph("See `src/a.rs`, `Package.swift`, `docs/` and `make app`."),
        )
    }

    @Test
    fun `a header with no body rows is a table of one row`() {
        assertEquals(emptyList<Any>(), first<MdBlock.Table>("| a |\n|---|").rows)
    }

    @Test
    fun `bare web addresses and emails become links`() {
        assertEquals(
            listOf(text("Go to "), link("http://www.example.com", text("www.example.com")), text(" now")),
            paragraph("Go to www.example.com now"),
        )
        assertEquals(
            listOf(text("See "), link("https://x.dev/a?b=1", text("https://x.dev/a?b=1")), text(".")),
            paragraph("See https://x.dev/a?b=1."),
        )
        assertEquals(listOf(text("Mail "), link("mailto:foo@bar.com", text("foo@bar.com"))), paragraph("Mail foo@bar.com"))
        assertEquals(listOf(link("https://a.b/c", text("https://a.b/c"))), paragraph("<https://a.b/c>"))
    }

    @Test
    fun `a reference link resolves to its definition`() {
        assertEquals(
            listOf(
                para(
                    text("Read "), link("https://docs.dev", text("the docs"), title = "Docs"), text(" and "),
                    link("https://docs.dev", text("d"), title = "Docs"), text("."),
                ),
            ),
            parseMarkdown("Read [the docs][d] and [d].\n\n[d]: https://docs.dev \"Docs\""),
        )
    }

    @Test
    fun `emphasis follows CommonMark's flanking rules`() {
        val cases = listOf(
            "snake_case_name" to listOf(text("snake_case_name")),
            "*a **b** c*" to listOf(em(text("a "), strong(text("b")), text(" c"))),
            "**a*b*c**" to listOf(strong(text("a"), em(text("b")), text("c"))),
            "foo*bar*baz" to listOf(text("foo"), em(text("bar")), text("baz")),
            "~~gone~~ and ~one~" to listOf(struck(text("gone")), text(" and "), struck(text("one"))),
            "a * not emphasis *" to listOf(text("a * not emphasis *")),
            "2 * 3 * 4" to listOf(text("2 * 3 * 4")),
            "***both***" to listOf(em(strong(text("both")))),
            "\\*literal\\*" to listOf(text("*literal*")),
        )
        for ((source, expected) in cases) assertEquals(source, expected, paragraph(source))
    }

    @Test
    fun `smart punctuation is off`() {
        assertEquals(listOf(text("\"quoted\" -- it's...")), paragraph("\"quoted\" -- it's..."))
    }

    @Test
    fun `headings take levels one to six, ATX or setext`() {
        assertEquals(
            listOf("a", "b", "c", "d", "e", "f").mapIndexed { i, value -> heading(i + 1, value) } + para(text("####### g")),
            parseMarkdown("# a\n## b\n### c\n#### d\n##### e\n###### f\n####### g"),
        )
        assertEquals(listOf(heading(1, "Title")), parseMarkdown("Title\n====="))
    }

    @Test
    fun `an image keeps its alt text and title`() {
        assertEquals(
            listOf(MdInline.Image("https://x.dev/i.png", "alt b", "T")),
            paragraph("![alt *b*](https://x.dev/i.png \"T\")"),
        )
    }

    @Test
    fun `a link keeps its marks and title`() {
        assertEquals(
            listOf(link("src/a.rs#L3", strong(text("a")), text(" b"), title = "t")),
            paragraph("[**a** b](src/a.rs#L3 \"t\")"),
        )
    }

    @Test
    fun `thematic breaks in each style are rules`() {
        assertEquals(List(3) { MdBlock.Rule }, parseMarkdown("***\n\n- - -\n\n___"))
    }

    @Test
    fun `a quote holds blocks and nests`() {
        assertEquals(
            listOf(MdBlock.Quote(listOf(para(text("a")), MdBlock.Quote(listOf(para(text("b"))))))),
            parseMarkdown("> a\n>\n> > b"),
        )
    }

    @Test
    fun `an inline br breaks the line`() {
        assertEquals(listOf(text("a"), MdInline.HardBreak, text("b")), paragraph("a<br/>b"))
    }

    @Test
    fun `other html shows as its source`() {
        assertEquals(listOf(text("a Vec<T> here")), paragraph("a Vec<T> here"))
        assertEquals(listOf(para(text("<div class=\"x"))), parseMarkdown("<div class=\"x"))
    }

    @Test
    fun `html comments show nothing`() {
        assertEquals(emptyList<MdBlock>(), parseMarkdown("<!-- a comment -->"))
        assertFalse("hidden" in paragraph("a <!-- hidden --> b").plainText)
    }
}
