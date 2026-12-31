package app.zoes.stores

import app.zoes.wire.FsEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

private fun entry(name: String, dir: Boolean = false, ignored: Boolean? = null) = FsEntry(name = name, dir = dir, size = 1, mtime = 1, ignored = ignored)

private fun FileTree.paths(filter: FileFilter = FileFilter()) = rows(filter).map { it.path }

class FileTreeTest {
    @Test
    fun `the tree nests what an open folder holds and hides what a folded one holds`() {
        val tree = FileTree(
            mapOf(
                "" to listOf(entry("open", dir = true), entry("shut", dir = true), entry("a.rs")),
                "open" to listOf(entry("b.rs")),
                "shut" to listOf(entry("c.rs")),
            ),
        ).toggle("open")
        assertEquals(listOf("open", "open/b.rs", "shut", "a.rs"), tree.paths())
        assertEquals(listOf(0, 1, 0, 0), tree.rows(FileFilter()).map { it.depth })
        assertEquals(listOf(true, false, false, false), tree.rows(FileFilter()).map { it.open })
    }

    @Test
    fun `folding a folder keeps the open folders inside it, and reopening shows them open`() {
        val listed = FileTree(mapOf("" to listOf(entry("a", dir = true)), "a" to listOf(entry("b", dir = true)), "a/b" to listOf(entry("c.rs"))))
        val folded = listed.toggle("a").toggle("a/b").toggle("a")
        assertEquals(listOf("a"), folded.paths())
        assertEquals(listOf(""), folded.shown)
        assertEquals(listOf("a", "a/b", "a/b/c.rs"), folded.toggle("a").paths())
        assertEquals(listOf("", "a", "a/b"), folded.toggle("a").shown)
    }

    @Test
    fun `revealing a folder opens it and every folder holding it`() {
        val tree = FileTree().reveal("a/b/c").reveal("")
        assertEquals(setOf("a", "a/b", "a/b/c"), tree.open)
        assertEquals(listOf("", "a", "a/b", "a/b/c"), tree.shown)
    }

    @Test
    fun `listing a folder as it already is changes nothing`() {
        val tree = FileTree().listed("", listOf(entry("a.rs")))
        assertSame(tree, tree.listed("", listOf(entry("a.rs"))))
        assertEquals(emptyList<String>(), tree.listed("", emptyList()).paths())
    }

    @Test
    fun `a folder folded while its listing loads stays folded, and its listing waits for the next open`() {
        val opened = FileTree(mapOf("" to listOf(entry("a", dir = true)))).toggle("a")
        assertTrue(opened.rows(FileFilter()).first().loading)
        val folded = opened.toggle("a").listed("a", listOf(entry("x.rs")))
        assertEquals(listOf("a"), folded.paths())
        assertEquals(listOf("a", "a/x.rs"), folded.toggle("a").paths())
    }

    @Test
    fun `ignored files hide unless asked, dotfiles show unless asked, as the desktop's defaults`() {
        val tree = FileTree(
            mapOf("" to listOf(entry("target", dir = true, ignored = true), entry(".env", ignored = true), entry(".gitignore"), entry("a.rs"))),
        )
        assertEquals(listOf(".gitignore", "a.rs"), tree.paths())
        assertEquals(listOf("target", ".env", ".gitignore", "a.rs"), tree.paths(FileFilter(hideIgnored = false)))
        assertEquals(listOf("target", "a.rs"), tree.paths(FileFilter(hideIgnored = false, hideDotfiles = true)))
    }

    @Test
    fun `a folder that is gone takes everything listed and open inside it`() {
        val tree = FileTree(
            mapOf("" to listOf(entry("a", dir = true)), "a" to listOf(entry("b", dir = true)), "a/b" to emptyList(), "ab" to emptyList()),
            setOf("a", "a/b", "ab"),
        ).gone("a")
        assertEquals(listOf("", "ab"), tree.listings.keys.sorted())
        assertEquals(setOf("ab"), tree.open)
    }

    @Test
    fun `an open folder that couldn't be listed says why instead of loading, until it is asked again or listed`() {
        val why = "Studio didn't answer in time"
        val failed = FileTree(mapOf("" to listOf(entry("a", dir = true))), setOf("a")).failed("a", why)
        val row = failed.rows(FileFilter()).single()
        assertEquals(why, row.failure)
        assertFalse(row.loading)
        assertTrue(failed.retrying("a").rows(FileFilter()).single().loading)
        val listed = failed.listed("a", emptyList())
        assertTrue(listed.failures.isEmpty())
        assertNull(listed.rows(FileFilter()).single().failure)
    }

    @Test
    fun `a failed root says why, and a folder the machine refused folds what it held while one lost to the link keeps it`() {
        val held = TreeFiles().listed("", listOf(entry("a", dir = true))).listed("a", listOf(entry("b.rs")))
        val opened = held.copy(files = held.files.toggle("a")).asked("a")
        val lost = opened.failed("a", "Not connected to Studio", refused = false)
        assertEquals(listOf("a", "a/b.rs"), lost.rows.map { it.path })
        assertTrue(lost.hasFailures)
        val refused = lost.failed("a", "That folder is gone", refused = true)
        assertEquals(listOf("a"), refused.rows.map { it.path })
        assertTrue(refused.waiting.isEmpty())
        val root = refused.failed("", "Not connected to Studio", refused = false)
        assertEquals("Not connected to Studio", root.failure)
        assertNull(root.listed("", listOf(entry("a", dir = true))).failure)
    }
}
