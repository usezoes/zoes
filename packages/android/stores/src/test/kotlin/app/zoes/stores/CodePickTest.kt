package app.zoes.stores

import app.zoes.diff.DiffLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CodePickTest {
    @Test
    fun `a tap picks a line, a second stretches the pick either way, and one on the pick clears it`() {
        val one = LinePick.tapped(2, null)
        assertEquals(2..2, one?.lines)
        val down = LinePick.tapped(4, one)
        assertEquals(2..4, down?.lines)
        assertEquals(1..4, LinePick.tapped(1, down)?.lines)
        assertNull(LinePick.tapped(3, down))
    }

    @Test
    fun `dragging stretches the pick from where the press started`() {
        assertEquals(2..5, LinePick(5).drag(2).lines)
        assertEquals(5, LinePick(5).drag(2).anchor)
    }

    @Test
    fun `picked code quotes as its path, lines and a block fenced in the file's language`() {
        val quote = CodeQuote.code(listOf("a", "b", "c", "d"), 1..2, "rust")!!
        assertEquals("src/a.rs:2-3\n```rust\nb\nc\n```", quote.payload("src/a.rs"))
        assertEquals("Lines 2–3", quote.title)
        val one = CodeQuote.code(listOf("hi"), 0..0, "text")!!
        assertEquals("notes.txt:1\n```\nhi\n```", one.payload("notes.txt"))
        assertEquals("Line 1", one.title)
        assertNull(CodeQuote.code(listOf("", "  "), 0..1, "rust"))
    }

    @Test
    fun `matches ignore case and point at UTF-16 ranges of their line`() {
        val find = CodeFind.of("ab", listOf("xAb ab", "é ab", "none"))
        assertEquals(listOf(0, 0, 1), find.matches.map { it.line })
        assertEquals(listOf(1 to 3, 4 to 6, 2 to 4), find.matches.map { it.start to it.end })
        assertEquals(2, find.inLine(0).size)
        assertTrue(find.inLine(2).isEmpty())
        assertEquals("1 of 3", find.position)
        assertEquals("No matches", CodeFind.of("zz", listOf("a")).position)
    }

    @Test
    fun `stepping wraps around at both ends`() {
        val back = CodeFind.of("a", listOf("a", "a", "a")).step(-1)
        assertEquals("3 of 3", back.position)
        assertEquals("1 of 3", back.step().position)
    }

    @Test
    fun `a search run again over reloaded lines resumes at the first match from the old current one`() {
        val old = CodeFind.of("a", listOf("a", "b a", "a")).step(2)
        val find = CodeFind.of("a", listOf("a", "x", "b a a", "a")).resume(old.match!!)
        assertEquals(CodeFind.Match(2, 2, 3), find.match)
        assertEquals("4 of 4", find.resume(CodeFind.Match(9, 0, 1)).position)
    }

    private val diff = listOf(
        DiffLine(DiffLine.Kind.HUNK, "@@ -1,2 +1,3 @@"),
        DiffLine(DiffLine.Kind.CONTEXT, "a", old = 1, new = 1),
        DiffLine(DiffLine.Kind.DELETED, "b", old = 2),
        DiffLine(DiffLine.Kind.ADDED, "c", new = 2),
        DiffLine(DiffLine.Kind.ADDED, "d", new = 3),
        DiffLine(DiffLine.Kind.HUNK, "@@ -9 +10 @@"),
        DiffLine(DiffLine.Kind.CONTEXT, "z", old = 9, new = 10),
    )

    @Test
    fun `in a diff a pick stops at the edge of its hunk`() {
        val sameHunk = { a: Int, b: Int -> LinePick.sameHunk(diff, a, b) }
        val pick = LinePick(1).drag(4, sameHunk)
        assertEquals(1..4, pick.lines)
        assertEquals(1..4, pick.drag(6, sameHunk).lines)
        assertEquals(6..6, LinePick.tapped(6, pick, sameHunk)?.lines)
    }

    @Test
    fun `picked diff lines quote with their signs, numbered on the new side unless they only remove`() {
        val quote = CodeQuote.diff(diff, 1..4)!!
        assertEquals("src/a.rs:1-3, uncommitted change\n```diff\n a\n-b\n+c\n+d\n```", quote.payload("src/a.rs"))
        assertEquals("a\nb\nc\nd", quote.plain)
        assertEquals("src/a.rs:2 (before), uncommitted change\n```diff\n-b\n```", CodeQuote.diff(diff, 2..2)!!.payload("src/a.rs"))
        assertNull(CodeQuote.diff(diff, 0..0))
    }
}
