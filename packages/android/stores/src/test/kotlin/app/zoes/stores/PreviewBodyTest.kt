package app.zoes.stores

import app.zoes.stores.PreviewBody.NoteKind
import app.zoes.wire.FileKind
import app.zoes.wire.FsRead
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private fun read(kind: String, size: Long = 4, text: String? = null, language: String? = null, mime: String? = null, data: String? = null) =
    FsRead(tree = "/r", path = "x", kind = kind, size = size, mtime = 1, text = text, language = language, mime = mime, data = data)

class PreviewBodyTest {
    @Test
    fun `markdown text renders unless its source is asked for, and code shows as code`() {
        val md = read(FileKind.TEXT, text = "# hi", language = "markdown")
        assertEquals(PreviewBody.Markdown("# hi"), PreviewBody.of(md, "README.md", false))
        assertEquals(PreviewBody.Code("# hi", "markdown"), PreviewBody.of(md, "README.md", true))
        assertEquals(PreviewBody.Code("fn a() {}", "rust"), PreviewBody.of(read(FileKind.TEXT, text = "fn a() {}", language = "rust"), "a.rs", false))
        assertTrue(PreviewBody.hasSource(md, "README.md"))
        assertFalse(PreviewBody.hasSource(read(FileKind.TEXT, text = "x", language = "rust"), "a.rs"))
    }

    @Test
    fun `files without text show the image or say why not, and nothing while loading`() {
        assertEquals(PreviewBody.Note("Binary file · 4 B", NoteKind.BINARY), PreviewBody.of(read(FileKind.BINARY), "x.md", false))
        assertEquals(
            PreviewBody.Note("Too large to preview · 3 MB", NoteKind.TOO_LARGE),
            PreviewBody.of(read(FileKind.TOO_LARGE, size = 3L * 1024 * 1024), "big.log", false),
        )
        assertEquals(
            PreviewBody.Note("Can't read this file", NoteKind.UNREADABLE, PreviewBody.UNREADABLE_WHY),
            PreviewBody.of(read(FileKind.UNREADABLE), "gone.rs", false),
        )
        assertEquals(PreviewBody.Image("iVBO"), PreviewBody.of(read(FileKind.IMAGE, mime = "image/png", data = "iVBO"), "logo.png", false))
        assertEquals(PreviewBody.Loading, PreviewBody.of(PreviewPhase.Loading, "a.rs", false))
        assertEquals(PreviewBody.Failed("Not connected to Studio"), PreviewBody.of(PreviewPhase.Failed("Not connected to Studio"), "a.rs", false))
        assertEquals(PreviewBody.Folder, PreviewBody.of(PreviewPhase.Folder, "docs", false))
    }

    @Test
    fun `code highlights in the machine's language, else the one its path names`() {
        assertEquals("html", PreviewBody.language(read(FileKind.TEXT, language = "html"), "a.htm"))
        assertEquals("makefile", PreviewBody.language(read(FileKind.TEXT), "Makefile"))
        assertEquals("makefile", PreviewBody.language(read(FileKind.TEXT, language = "text"), "Makefile"))
    }

    @Test
    fun `an SVG draws unless its source is asked for`() {
        val svg = read(FileKind.TEXT, text = "<svg/>", language = "text", mime = "image/svg+xml")
        assertEquals(PreviewBody.Svg("<svg/>"), PreviewBody.of(svg, "icon.svg", false))
        assertEquals(PreviewBody.Code("<svg/>", "html"), PreviewBody.of(svg, "icon.svg", true))
        assertTrue(PreviewBody.hasSource(svg, "icon.svg"))
    }

    @Test
    fun `a cut file says how much of it shows`() {
        val cut = read(FileKind.TEXT, size = 3L * 1024 * 1024, text = "a".repeat(512 * 1024)).copy(truncated = true)
        assertEquals("Showing the first 512 KB of 3 MB", PreviewBody.truncation(cut))
        assertNull(PreviewBody.truncation(read(FileKind.TEXT, text = "a")))
    }

    @Test
    fun `the subtitle names the folder and the lines of code, the size of other files, and says rendered for markdown`() {
        assertEquals("src/ · 2 lines", PreviewBody.subtitle(read(FileKind.TEXT, size = 2048, text = "a\nb\n"), "src/a.rs"))
        assertEquals("1 line", PreviewBody.subtitle(read(FileKind.TEXT, size = 2048, text = "a"), "a.rs"))
        assertEquals("Rendered", PreviewBody.subtitle(read(FileKind.TEXT, text = "# hi", language = "markdown"), "README.md"))
        assertEquals("1 line", PreviewBody.subtitle(read(FileKind.TEXT, text = "# hi", language = "markdown"), "README.md", source = true))
        assertEquals("web/ · 2 KB", PreviewBody.subtitle(read(FileKind.BINARY, size = 2048), "web/a.zip"))
        assertEquals("src", PreviewBody.subtitle(read(FileKind.UNREADABLE), "src/a.rs"))
        assertNull(PreviewBody.subtitle(null, "a.rs"))
    }

    @Test
    fun `an image's subtitle gives its pixels and size, an SVG's its size and drawn size`() {
        val png = read(FileKind.IMAGE, size = 612, mime = "image/png", data = "iVBO")
        assertEquals("160 × 100 · 612 B", PreviewBody.subtitle(png, "a.png", pixels = 160 to 100))
        assertEquals("612 B", PreviewBody.subtitle(png, "a.png"))
        val svg = read(FileKind.TEXT, size = 1434, text = """<svg viewBox="0 0 200 100"></svg>""", mime = "image/svg+xml")
        assertEquals("1.4 KB · 200 × 100", PreviewBody.subtitle(svg, "logo.svg"))
        assertEquals(64 to 32, SvgSize.of("""<svg width="64px" height="32"><g/></svg>"""))
        assertNull(SvgSize.of("<svg></svg>"))
        assertNull(SvgSize.of("""<svg viewBox="0 0 1e20 10"></svg>"""))
    }

    @Test
    fun `a format is the mime's subtype, and a change reads relative to now`() {
        assertEquals("PNG", ImageFacts.format("image/png"))
        assertEquals("SVG", ImageFacts.format("image/svg+xml"))
        assertNull(ImageFacts.format(null))
        assertEquals("3 days ago", ImageFacts.changed(7 * 86_400_000L, 10 * 86_400_000L))
        assertEquals("1 hour ago", ImageFacts.changed(0, 3_600_000))
        assertEquals("just now", ImageFacts.changed(0, 1000))
    }

    @Test
    fun `the SVG page loads nothing but itself and follows the appearance`() {
        val page = svgPage("<svg/>")
        assertTrue("default-src 'none'" in page)
        assertTrue("color-scheme: light dark" in page)
        assertTrue("<body><svg/></body>" in page)
    }

    @Test
    fun `git letters read as the Explorer's words and colours`() {
        assertEquals(listOf("Added", "Untracked", "Modified"), listOf("A", "?", "M").map(GitLetter::word))
        assertEquals(GitLetter.tone("A"), GitLetter.tone("?"))
        assertEquals(GitLetter.Tone.LOST, GitLetter.tone("D"))
        assertEquals(GitLetter.Tone.CHANGED, GitLetter.tone("M"))
    }

    @Test
    fun `a go-to-file hit marks the letters that matched in the base name and the folder`() {
        val hit = SearchHit.of("packages/pocket/src/explorer.rs", "expl")
        assertEquals("explorer.rs", hit.name)
        assertEquals("packages/pocket/src", hit.folder)
        assertEquals(listOf(0, 1, 2, 3), hit.marked)
        assertEquals(listOf(3, 4), SearchHit.of("docs/naïve.md", "ve").marked)
        assertTrue(SearchHit.of("a.rs", "").marked.isEmpty())
        val both = SearchHit.of("src/wallet/connect.ts", "wconn")
        assertEquals(listOf(4), both.folderMarked)
        assertEquals(listOf(0, 1, 2, 3), both.marked)
    }
}
