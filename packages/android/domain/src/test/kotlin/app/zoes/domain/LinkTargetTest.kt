package app.zoes.domain

import app.zoes.domain.LinkTarget.File
import app.zoes.domain.LinkTarget.Web
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LinkTargetTest {
    @Test
    fun `a link opens a web page or a file`() {
        assertEquals(Web("https://x.dev/a#b"), LinkTarget.of("https://x.dev/a#b"))
        assertEquals(File("src/a.rs", null), LinkTarget.of("src/a.rs"))
        assertEquals(File("src/a.rs", 42), LinkTarget.of("src/a.rs:42:7"))
        assertEquals(File("src/a.rs", 42), LinkTarget.of("src/a.rs:42"))
        assertEquals(File("a.rs", 42), LinkTarget.of("a.rs#L42"))
        assertEquals(File("a.rs", 42), LinkTarget.of("a.rs#L42-L50"))
        assertEquals(File("/etc/hosts", null), LinkTarget.of("file:///etc/hosts"))
        assertEquals(File("docs/my notes+1.md", null), LinkTarget.of("docs/my%20notes+1.md"))
    }

    @Test
    fun `mail and phone links open outside, and a bare anchor goes nowhere`() {
        assertEquals(Web("mailto:a@b.dev"), LinkTarget.of("mailto:a@b.dev"))
        assertNull(LinkTarget.of("#usage"))
        assertNull(LinkTarget.of(""))
    }
}
