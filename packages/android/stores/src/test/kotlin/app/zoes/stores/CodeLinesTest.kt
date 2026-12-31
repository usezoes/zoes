package app.zoes.stores

import app.zoes.highlight.HighlightKind
import org.junit.Assert.assertEquals
import org.junit.Test

class CodeLinesTest {
    @Test
    fun `a last newline makes no line and any line ending splits`() {
        assertEquals(listOf("a", "b", "c"), CodeLines("a\r\nb\rc\n").source)
        assertEquals(listOf("a", ""), CodeLines("a\n\n").source)
        assertEquals(0, CodeLines("").count)
    }

    @Test
    fun `tabs are spelled out to draw and kept to quote`() {
        val lines = CodeLines("\tx")
        assertEquals(listOf("\tx"), lines.source)
        assertEquals(listOf("    x"), lines.shown)
        assertEquals(5, lines.columns)
    }

    @Test
    fun `the gutter fits the last line's number`() {
        assertEquals(2, CodeLines("a").digits)
        assertEquals(3, CodeLines("a\n".repeat(100)).digits)
    }

    @Test
    fun `a span over several lines is cut at each line's own ends`() {
        val spans = CodeLines("let a = 1 /* one\n\ntwo */ let b").spans("rust")
        assertEquals(listOf(10 to 16), spans[0].filter { it.kind == HighlightKind.COMMENT }.map { it.start to it.end })
        assertEquals(emptyList<Any>(), spans[1])
        assertEquals(listOf(0 to 6), spans[2].filter { it.kind == HighlightKind.COMMENT }.map { it.start to it.end })
        assertEquals(listOf(7 to 10), spans[2].filter { it.kind == HighlightKind.KEYWORD }.map { it.start to it.end })
    }
}
