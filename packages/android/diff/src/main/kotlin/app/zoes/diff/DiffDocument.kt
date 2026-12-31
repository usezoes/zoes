package app.zoes.diff

import app.zoes.wire.DiffRow
import app.zoes.wire.GitDiff
import app.zoes.wire.Truncated

/** One row of a diff as the views draw it. */
data class DiffLine(
    val kind: Kind,
    val text: String,
    val old: Int? = null,
    val new: Int? = null,
    /** The changed words in `text`. */
    val words: List<IntRange> = emptyList(),
    /** `text` was cut at 1024 characters. */
    val cut: Boolean = false,
) {
    enum class Kind { HUNK, CONTEXT, ADDED, DELETED }

    val changed get() = kind == Kind.ADDED || kind == Kind.DELETED
}

/** A left and right row of the side-by-side view, as indices into the lines; a hunk or context line sits on both. */
data class SplitRow(val left: Int?, val right: Int?)

/** A `git.diff` reply made ready to draw. Build it off the main thread: its cost grows with the diff. */
class DiffDocument(diff: GitDiff) {
    /** What a diff screen shows: its lines, or why it has none. */
    enum class State { ROWS, BINARY, TOO_LARGE, IMAGE, UNCHANGED }

    val path = diff.path
    val oldPath = diff.oldPath
    val language = diff.language
    val added = diff.added
    val removed = diff.removed
    val truncated: Truncated? = diff.truncated
    val lines = diffLines(diff.lines)
    val state = when {
        diff.image == true -> State.IMAGE
        diff.binary == true -> State.BINARY
        diff.tooLarge == true -> State.TOO_LARGE
        lines.isEmpty() -> State.UNCHANGED
        else -> State.ROWS
    }

    /** Digits of the widest line number, so the gutter keeps one width. */
    val gutterDigits = maxOf(lines.maxOfOrNull { maxOf(it.old ?: 0, it.new ?: 0) }.toString().length, 2)
    val pairs = split(lines)

    // The rows of both layouts, made here so no screen walks every line in composition.
    val unified: List<DiffItem> = unifiedItems(lines)
    val beside: List<DiffItem> = splitItems(lines, pairs)
    val isOneSided: Boolean = oneSided(lines)
    val columns: Int = widestColumns(lines)

    /** The longest line's length, so side-by-side columns share one width. */
    val widest = lines.maxOfOrNull { if (it.kind == DiffLine.Kind.HUNK) 0 else it.text.length } ?: 0

    /** Where each change starts, for stepping through them. */
    val changes = changes(lines)
}

fun diffLines(rows: List<DiffRow>): List<DiffLine> = rows.map { r ->
    val kind = when (r.k) {
        "h" -> DiffLine.Kind.HUNK
        "a" -> DiffLine.Kind.ADDED
        "d" -> DiffLine.Kind.DELETED
        else -> DiffLine.Kind.CONTEXT
    }
    DiffLine(kind, r.t, r.o, r.n, r.w?.let { words(r.t, it) }.orEmpty(), r.cut ?: false)
}

/** pocketd's UTF-8 byte ranges of `text` as ranges of its chars; one that falls outside it or inside a character is dropped. */
internal fun words(text: String, bytes: List<List<Int>>): List<IntRange> {
    val at = HashMap<Int, Int>()
    var byte = 0
    var i = 0
    while (i < text.length) {
        at[byte] = i
        val point = text.codePointAt(i)
        byte += when {
            point < 0x80 -> 1
            point < 0x800 -> 2
            point < 0x10000 -> 3
            else -> 4
        }
        i += Character.charCount(point)
    }
    at[byte] = text.length
    return bytes.mapNotNull { range ->
        val start = range.getOrNull(0)?.let(at::get)
        val end = range.getOrNull(1)?.let(at::get)
        if (start != null && end != null && start <= end) start until end else null
    }
}

/** Pairs each run of deletions with the additions that follow it. */
internal fun split(lines: List<DiffLine>): List<SplitRow> {
    val rows = ArrayList<SplitRow>(lines.size)
    var i = 0
    while (i < lines.size) {
        if (!lines[i].changed) {
            rows += SplitRow(i, i)
            i++
            continue
        }
        val added = (i until lines.size).firstOrNull { lines[it].kind != DiffLine.Kind.DELETED } ?: lines.size
        val end = (added until lines.size).firstOrNull { lines[it].kind != DiffLine.Kind.ADDED } ?: lines.size
        for (k in 0 until maxOf(added - i, end - added)) rows += SplitRow((i + k).takeIf { it < added }, (added + k).takeIf { it < end })
        i = end
    }
    return rows
}

/** Each side's text as the highlighter should read it, and each line's place in the side it is coloured from: the old one for a deletion, else the new one. */
class Sides(lines: List<DiffLine>) {
    val old = mutableListOf<String>()
    val new = mutableListOf<String>()
    val at: List<Int?> = lines.map { line ->
        when (line.kind) {
            DiffLine.Kind.HUNK -> null
            DiffLine.Kind.DELETED -> old.size.also { old += line.text }
            DiffLine.Kind.ADDED -> new.size.also { new += line.text }
            DiffLine.Kind.CONTEXT -> new.size.also {
                old += line.text
                new += line.text
            }
        }
    }
}

/** The first line of each run of added and deleted ones. */
internal fun changes(lines: List<DiffLine>): List<Int> = lines.indices.filter { lines[it].changed && (it == 0 || !lines[it - 1].changed) }

/** The unchanged lines folded away above hunk `i`, by their old numbers; null when none are. */
fun hiddenAbove(i: Int, lines: List<DiffLine>): IntRange? {
    val hunk = lines.getOrNull(i)?.takeIf { it.kind == DiffLine.Kind.HUNK } ?: return null
    val (start, count) = oldRange(hunk.text) ?: return null
    val shown = lines.subList(0, i).lastOrNull { it.old != null }?.old ?: 0
    // A hunk that only adds names the line before it.
    val end = if (count == 0) start else start - 1
    return if (shown < end) shown + 1..end else null
}

private val OLD_RANGE = Regex("""-(\d+)(?:,(\d+))?""")

/** "@@ -40,7 +41,8 @@" reads as (40, 7); a count left out is 1. */
private fun oldRange(header: String): Pair<Int, Int>? {
    val (start, count) = OLD_RANGE.find(header)?.destructured ?: return null
    return (start.toIntOrNull() ?: return null) to (count.toIntOrNull() ?: 1)
}
