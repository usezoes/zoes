package app.zoes.diff

import app.zoes.diff.DiffLine.Kind
import app.zoes.wire.DiffRow
import app.zoes.wire.GitDiff
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DiffDocumentTest {
    private fun hunk(text: String) = DiffRow("h", text)
    private fun context(old: Int, new: Int, text: String) = DiffRow("c", text, o = old, n = new)
    private fun deleted(old: Int, text: String) = DiffRow("d", text, o = old)
    private fun added(new: Int, text: String) = DiffRow("a", text, n = new)

    private val diff = GitDiff("/t", "a", "text", added = 0, removed = 0, lines = emptyList())

    @Test
    fun `rows keep their kinds and line numbers`() {
        val lines = diffLines(listOf(hunk("@@ -1,2 +1,2 @@"), context(1, 1, "a"), deleted(2, "b"), added(2, "c").copy(cut = true)))
        assertEquals(listOf(Kind.HUNK, Kind.CONTEXT, Kind.DELETED, Kind.ADDED), lines.map { it.kind })
        assertEquals(listOf(null, 1, 2, null), lines.map { it.old })
        assertEquals(listOf(null, 1, null, 2), lines.map { it.new })
        assertTrue(lines.last().cut)
    }

    @Test
    fun `changed words move from bytes to characters`() {
        assertEquals(listOf(4 until 5), words("let b = 1;", listOf(listOf(4, 5))))
        assertEquals(listOf(4 until 5), words("é = 2", listOf(listOf(5, 6))))
        assertEquals(listOf(2 until 4), words("a 😀 b", listOf(listOf(2, 6))))
    }

    @Test
    fun `a range outside the text or inside a character is dropped`() {
        assertTrue(words("é", listOf(listOf(1, 2))).isEmpty())
        assertTrue(words("ab", listOf(listOf(1, 9), listOf(2, 1), listOf(1))).isEmpty())
    }

    @Test
    fun `side by side, each deletion stands beside the addition that follows it`() {
        val lines = diffLines(listOf(hunk("@@ -45,4 +45,5 @@"), context(45, 45, "ctx"), deleted(46, "old"), added(46, "new1"), added(47, "new2"), context(47, 48, "ctx2")))
        assertEquals(listOf("@@ -45,4 +45,5 @@", "ctx", "old", null, "ctx2"), split(lines).map { row -> row.left?.let { lines[it].text } })
        assertEquals(listOf("@@ -45,4 +45,5 @@", "ctx", "new1", "new2", "ctx2"), split(lines).map { row -> row.right?.let { lines[it].text } })
    }

    @Test
    fun `each side's text is its own lines in order, and every line knows its place in the side it is coloured from`() {
        val sides = Sides(diffLines(listOf(hunk("@@ -1,3 +1,3 @@"), context(1, 1, "a"), deleted(2, "\"b"), added(2, "c"), context(3, 3, "d"))))
        assertEquals(listOf("a", "\"b", "d"), sides.old)
        assertEquals(listOf("a", "c", "d"), sides.new)
        assertEquals(listOf(null, 0, 1, 1, 2), sides.at)
    }

    @Test
    fun `a document says when it has nothing to draw, and why`() {
        assertEquals(DiffDocument.State.UNCHANGED, DiffDocument(diff).state)
        assertEquals(DiffDocument.State.BINARY, DiffDocument(diff.copy(binary = true)).state)
        assertEquals(DiffDocument.State.IMAGE, DiffDocument(diff.copy(binary = true, image = true)).state)
        assertEquals(DiffDocument.State.TOO_LARGE, DiffDocument(diff.copy(tooLarge = true)).state)
        val drawn = DiffDocument(diff.copy(lines = listOf(hunk("@@ -1000 +1000 @@ a long header"), added(1000, "four"))))
        assertEquals(DiffDocument.State.ROWS, drawn.state)
        assertEquals(4, drawn.gutterDigits)
        assertEquals(4, drawn.widest)
    }

    @Test
    fun `a change is each run of added and deleted lines, found where it starts`() {
        val lines = diffLines(
            listOf(
                hunk("@@ -1,4 +1,4 @@"), context(1, 1, "a"), deleted(2, "b"), added(2, "B"), context(3, 3, "c"), added(4, "d"), hunk("@@ -9 +10 @@"), deleted(9, "e"),
            ),
        )
        assertEquals(listOf(2, 5, 7), changes(lines))
    }

    @Test
    fun `a hunk's header folds the unchanged lines between the hunk above and its own first line`() {
        val lines = diffLines(
            listOf(
                hunk("@@ -5,2 +5,2 @@ func a()"), context(5, 5, "a"), deleted(6, "b"), hunk("@@ -20 +20 @@"), context(20, 20, "c"),
                hunk("@@ -21,0 +22,1 @@"), added(22, "d"),
            ),
        )
        assertEquals(1..4, hiddenAbove(0, lines))
        assertEquals(7..19, hiddenAbove(3, lines))
        assertEquals(21..21, hiddenAbove(5, lines))
        assertNull(hiddenAbove(1, lines))
        assertNull(hiddenAbove(0, diffLines(listOf(hunk("@@ -1,2 +1,2 @@")))))
    }
}
