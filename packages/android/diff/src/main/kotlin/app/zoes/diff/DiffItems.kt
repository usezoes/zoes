package app.zoes.diff

import app.zoes.highlight.HighlightSpan
import app.zoes.highlight.Highlighter

/** One item of a diff's list; `key` holds while the lines around it come and go. */
sealed interface DiffItem {
    val key: String

    /** The line of the document the item is at. */
    val line: Int

    /** The unchanged lines folded away above the hunk at `line`. */
    data class Fold(override val key: String, override val line: Int, val hidden: Int) : DiffItem

    data class Unified(override val key: String, override val line: Int) : DiffItem

    /** Side by side; a context line sits on both sides. */
    data class Split(override val key: String, val left: Int?, val right: Int?) : DiffItem {
        override val line get() = left ?: right ?: 0
    }
}

fun unifiedItems(lines: List<DiffLine>): List<DiffItem> {
    val keys = Keys(lines)
    return lines.indices.mapNotNull { i ->
        if (lines[i].kind != DiffLine.Kind.HUNK) DiffItem.Unified(keys.take(keys.of(i)), i) else fold(i, lines, keys)
    }
}

fun splitItems(lines: List<DiffLine>, pairs: List<SplitRow>): List<DiffItem> {
    val keys = Keys(lines)
    return pairs.mapNotNull { pair ->
        val hunk = pair.left?.takeIf { lines[it].kind == DiffLine.Kind.HUNK }
        if (hunk != null) fold(hunk, lines, keys)
        else DiffItem.Split(keys.take("${pair.left?.let(keys::of)}|${pair.right?.let(keys::of)}"), pair.left, pair.right)
    }
}

/** A hunk's header takes no room unless lines are folded away above it. */
private fun fold(i: Int, lines: List<DiffLine>, keys: Keys): DiffItem.Fold? =
    hiddenAbove(i, lines)?.let { DiffItem.Fold(keys.take(keys.of(i)), i, it.count()) }

private class Keys(private val lines: List<DiffLine>) {
    private val seen = HashSet<String>()

    fun of(i: Int): String = lines[i].let { if (it.kind == DiffLine.Kind.HUNK) it.text else "${it.old}/${it.new}" }

    /** A list crashes on a key twice, so one a strange diff repeats is told apart. */
    fun take(key: String): String = if (seen.add(key)) key else "$key#${seen.size}".also(seen::add)
}

/** The item showing `line`, else the first one past it. */
fun itemOf(items: List<DiffItem>, line: Int): Int {
    val at = items.indexOfFirst { it.line == line || it is DiffItem.Split && it.right == line }
    return if (at >= 0) at else items.indexOfFirst { it.line > line }.coerceAtLeast(0)
}

/** A new or deleted file: every line is the same change, so a tint behind each says nothing its number's colour doesn't. */
fun oneSided(lines: List<DiffLine>): Boolean =
    lines.none { it.kind == DiffLine.Kind.CONTEXT } && lines.mapNotNullTo(HashSet()) { it.kind.takeIf { k -> k != DiffLine.Kind.HUNK } }.size == 1

private const val TAB = 4

/** A line as drawn, tabs spread to the next stop, and where each offset of the line lands in it. */
class Spread(line: String) {
    val text: String
    private val moved: IntArray?

    init {
        if ('\t' !in line) {
            text = line
            moved = null
        } else {
            val out = StringBuilder()
            val at = IntArray(line.length + 1)
            line.forEachIndexed { i, c ->
                at[i] = out.length
                if (c == '\t') repeat(TAB - out.length % TAB) { out.append(' ') } else out.append(c)
            }
            at[line.length] = out.length
            text = out.toString()
            moved = at
        }
    }

    fun at(offset: Int): Int {
        val i = offset.coerceIn(0, moved?.lastIndex ?: text.length)
        return moved?.get(i) ?: i
    }

    /** How far a wrapped line's later rows sit in: two columns past where it starts. */
    val hang get() = text.indexOfFirst { it != ' ' }.let { if (it < 0) text.length else it } + 2
}

/** The columns a diff's widest line takes, wide characters two of them. */
fun widestColumns(lines: List<DiffLine>): Int = lines.maxOfOrNull { line ->
    if (line.kind == DiffLine.Kind.HUNK) 0 else Spread(line.text).text.let { text -> text.length + text.count(::wide) }
} ?: 0

/** East Asian wide characters, which a monospaced font's fallbacks draw about two columns wide. */
private fun wide(c: Char) = c in '\u1100'..'\u115F' || c in '\u2E80'..'\uA4CF' || c in '\uAC00'..'\uD7A3' || c in '\uF900'..'\uFAFF' || c in '\uFF00'..'\uFF60'

/**
 * Each line's syntax colours. A hunk's two sides are lexed as their own texts, so a deletion and its replacement never
 * parse as one program and an open comment ends with its hunk. Its cost grows with the diff.
 */
fun diffSpans(lines: List<DiffLine>, language: String): List<List<HighlightSpan>> {
    val out = MutableList(lines.size) { emptyList<HighlightSpan>() }
    var start = 0
    for (end in 1..lines.size) {
        if (end < lines.size && lines[end].kind != DiffLine.Kind.HUNK) continue
        val hunk = lines.subList(start, end)
        val sides = Sides(hunk)
        val old = lineSpans(sides.old, language)
        val new = lineSpans(sides.new, language)
        hunk.forEachIndexed { i, line ->
            val at = sides.at[i] ?: return@forEachIndexed
            out[start + i] = if (line.kind == DiffLine.Kind.DELETED) old[at] else new[at]
        }
        start = end
    }
    return out
}

/** The spans of the lines read as one text, cut back into each line's own. */
private fun lineSpans(lines: List<String>, language: String): List<List<HighlightSpan>> {
    val spans = Highlighter.spans(lines.joinToString("\n"), language)
    var from = 0
    var first = 0
    return lines.map { line ->
        val to = from + line.length
        while (first < spans.size && spans[first].end <= from) first++
        var i = first
        val own = buildList {
            while (i < spans.size && spans[i].start < to) {
                val span = spans[i++]
                add(HighlightSpan(maxOf(span.start, from) - from, minOf(span.end, to) - from, span.kind))
            }
        }
        from = to + 1
        own
    }
}
