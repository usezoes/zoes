package app.zoes.diff

import app.zoes.highlight.HighlightKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiffItemsTest {
    private fun hunk(header: String) = DiffLine(DiffLine.Kind.HUNK, header)
    private fun context(n: Int, text: String = "") = DiffLine(DiffLine.Kind.CONTEXT, text, old = n, new = n)
    private fun added(n: Int, text: String = "") = DiffLine(DiffLine.Kind.ADDED, text, new = n)
    private fun deleted(n: Int, text: String = "") = DiffLine(DiffLine.Kind.DELETED, text, old = n)

    private val lines = listOf(hunk("@@ -12,2 +12,2 @@"), context(12), deleted(13), added(13), hunk("@@ -14,1 +14,1 @@"), context(14))

    private fun shape(items: List<DiffItem>) = items.map {
        when (it) {
            is DiffItem.Fold -> "fold ${it.hidden}"
            is DiffItem.Unified -> "${it.line}"
            is DiffItem.Split -> "${it.left}|${it.right}"
        }
    }

    @Test
    fun `a hunk's header takes a row only when lines are folded away above it`() {
        assertEquals(listOf("fold 11", "1", "2", "3", "5"), shape(unifiedItems(lines)))
        assertEquals(listOf("fold 11", "1|1", "2|3", "5|5"), shape(splitItems(lines, split(lines))))
    }

    @Test
    fun `every item has its own key, which holds as lines come in above`() {
        val items = unifiedItems(lines)
        assertEquals(items.size, items.map { it.key }.toSet().size)
        val grown = unifiedItems(listOf(context(11)) + lines.drop(1))
        assertEquals(items.drop(1).map { it.key }, grown.drop(1).map { it.key })
        assertEquals(2, unifiedItems(listOf(context(1), context(1))).map { it.key }.toSet().size)
    }

    @Test
    fun `scrolling to a line finds its item, or the next one when it draws none`() {
        val items = splitItems(lines, split(lines))
        assertEquals(2, itemOf(items, 3))
        assertEquals(3, itemOf(items, 4))
    }

    @Test
    fun `a new or deleted file is one sided`() {
        assertTrue(oneSided(listOf(hunk("@@ -0,0 +1,2 @@"), added(1), added(2))))
        assertTrue(oneSided(listOf(deleted(1))))
        assertFalse(oneSided(lines))
        assertFalse(oneSided(listOf(deleted(1), added(1))))
    }

    @Test
    fun `tabs spread to the next stop and offsets move with them`() {
        val spread = Spread("\tif\tx")
        assertEquals("    if  x", spread.text)
        assertEquals(listOf(0, 4, 8, 9), listOf(0, 1, 4, 5).map(spread::at))
        assertEquals(6, spread.hang)
        assertEquals(4, Spread("  return").hang)
    }

    @Test
    fun `the widest line counts wide characters twice and no hunk header`() {
        assertEquals(6, widestColumns(listOf(hunk("@@ -1,1 +1,1 @@ a long header"), context(1, "ab"), context(2, "漢字漢"))))
    }

    @Test
    fun `each side is coloured as its own text, and a hunk's open comment ends with it`() {
        val spans = diffSpans(
            listOf(
                hunk("@@ -1,2 +1,3 @@"), deleted(1, "/* gone"), added(1, "const a = 1"), context(2, "const b = 2"), added(3, "/* open"),
                hunk("@@ -9,1 +10,1 @@"), context(9, "const c = 3"),
            ),
            "typescript",
        )
        fun first(line: Int) = spans[line].first().kind
        assertEquals(listOf(HighlightKind.COMMENT, HighlightKind.KEYWORD, HighlightKind.KEYWORD), listOf(1, 2, 3).map(::first))
        assertEquals(HighlightKind.COMMENT, first(4))
        assertEquals(HighlightKind.KEYWORD, first(6))
        assertEquals(emptyList<Any>(), spans[0])
    }
}
