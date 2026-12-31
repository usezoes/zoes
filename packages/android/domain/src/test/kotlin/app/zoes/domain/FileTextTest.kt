package app.zoes.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FileTextTest {
    @Test
    fun `a path an agent names from a folder inside the tree is the tree's own`() {
        assertEquals("pkg/main.go", FileText.named("/r/pkg/main.go", cwd = "/r/pkg", top = "/r"))
        assertEquals("pkg/main.go", FileText.named("main.go", cwd = "/r/pkg", top = "/r"))
        assertEquals("go.mod", FileText.named("../go.mod", cwd = "/r/pkg", top = "/r"))
        assertNull(FileText.named("/etc/hosts", cwd = "/r/pkg", top = "/r"))
    }

    @Test
    fun `names languages by their id in any case, and sizes, as the desktop's Explorer`() {
        assertEquals("TypeScript", FileText.language("tsx"))
        assertEquals("HTML", FileText.language("HTML"))
        assertEquals("Shell", FileText.language("bash"))
        assertEquals("Plain text", FileText.language("text"))
        assertEquals("612 B", FileText.size(612))
        assertEquals("2 KB", FileText.size(2048))
        assertEquals("84 KB", FileText.size(86_016))
        assertEquals("1.4 KB", FileText.size(1434))
        assertEquals("3 MB", FileText.size(3L * 1024 * 1024))
    }

    @Test
    fun `a path splits into folder, base name and extension, and a dotfile has none`() {
        assertEquals("src/chat", FileText.folder("src/chat/view.rs"))
        assertEquals("", FileText.folder("README.md"))
        assertEquals("view.rs", FileText.baseName("src/chat/view.rs"))
        assertEquals("PNG", FileText.ext("a/logo.PNG"))
        assertEquals("", FileText.ext(".env"))
        assertEquals("", FileText.ext("Makefile"))
        assertTrue(FileText.isMarkdown("docs/PLAN.MD"))
    }

    @Test
    fun `a relative path joins its tree and folder`() {
        assertEquals("/Users/me/app/src/a.rs", FileText.absolute("/Users/me/app", "src/a.rs"))
        assertEquals("/Users/me/app", FileText.absolute("/Users/me/app", ""))
        assertEquals("src", FileText.join("", "src"))
        assertEquals("src/a.rs", FileText.join("src", "a.rs"))
    }

    @Test
    fun `a markdown file's link finds its file beside it, inside the tree or nowhere`() {
        assertEquals("docs/lanes.md", FileText.linked("lanes.md", file = "docs/README.md", tree = "/w"))
        assertEquals("src/a.rs", FileText.linked("../src/./a.rs", file = "docs/README.md", tree = "/w"))
        assertEquals("src/a.rs", FileText.linked("/w/src/a.rs", file = "docs/README.md", tree = "/w"))
        assertNull(FileText.linked("../../etc/passwd", file = "docs/README.md", tree = "/w"))
        assertNull(FileText.linked("/etc/passwd", file = "README.md", tree = "/w"))
    }

    @Test
    fun `an absolute or file path inside the tree loses its prefix, a relative one stays, one outside has none`() {
        assertEquals("src/a.rs", FileText.relative("/Users/me/app/src/a.rs", "/Users/me/app"))
        assertEquals("src/a.rs", FileText.relative("file:///Users/me/app/src/a.rs", "/Users/me/app/"))
        assertEquals("src/a.rs", FileText.relative("./src/a.rs", "/Users/me/app"))
        assertNull(FileText.relative("/Users/me/app-2/a.rs", "/Users/me/app"))
        assertNull(FileText.relative("../other/a.rs", "/Users/me/app"))
    }

    @Test
    fun `a path under a home folder reads from tilde, and any other as it is`() {
        assertEquals("~/.worktrees/zoes/calm-otter", FileText.home("/Users/me/.worktrees/zoes/calm-otter"))
        assertEquals("~/dev", FileText.home("/home/me/dev"))
        assertEquals("/srv/app", FileText.home("/srv/app"))
    }
}
