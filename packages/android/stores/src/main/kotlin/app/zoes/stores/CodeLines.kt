package app.zoes.stores

import app.zoes.highlight.HighlightSpan
import app.zoes.highlight.Highlighter

/** A source file as the code preview draws it. `source` is what a quote carries; `shown` has its tabs spelled out. */
class CodeLines(text: String) {
    val source: List<String> = text.split(BREAK).let { if (it.last().isEmpty()) it.dropLast(1) else it }
    val shown: List<String> = source.map { it.replace("\t", "    ") }

    val count get() = source.size

    /** Digits of the last line's number, so the gutter keeps one width. */
    val digits get() = maxOf(count.toString().length, 2)

    /** The widest line in monospace columns, a wide character taking two, so a sideways scroll knows how far to go. */
    val columns: Int = shown.maxOfOrNull { line -> minOf(line.length, MAX_CHARS) + line.take(MAX_CHARS).count(::wide) } ?: 0

    /** Each line's own highlight spans, in UTF-16 offsets of that line of `shown`. Call it off the main thread. */
    fun spans(language: String): List<List<HighlightSpan>> {
        val out = List(count) { mutableListOf<HighlightSpan>() }
        var line = 0
        var start = 0
        for (span in Highlighter.spans(shown.joinToString("\n"), language)) {
            while (line < count - 1 && start + shown[line].length + 1 <= span.start) start += shown[line++].length + 1
            var at = line
            var from = start
            while (at < count && from < span.end) {
                val low = maxOf(span.start, from) - from
                val high = minOf(span.end, from + shown[at].length) - from
                if (low < high) out[at] += HighlightSpan(low, high, span.kind)
                from += shown[at++].length + 1
            }
        }
        return out
    }

    companion object {
        /** The longest a line is drawn until the reader asks for the rest of it. */
        const val MAX_CHARS = 1024

        private val BREAK = Regex("\r\n|\r|\n")

        /** East Asian wide characters, which the monospace fallbacks draw about two columns wide. */
        private fun wide(c: Char) = c in '\u1100'..'\u115F' || c in '\u2E80'..'\uA4CF' || c in '\uAC00'..'\uD7A3' || c in '\uF900'..'\uFAFF' || c in '\uFF00'..'\uFF60'
    }
}
