package app.zoes.stores

import app.zoes.diff.DiffLine

/** Lines picked to quote, from where the press started to where it ends, numbered from 0. */
data class LinePick(val anchor: Int, val end: Int = anchor) {
    val lines get() = minOf(anchor, end)..maxOf(anchor, end)

    /** Stretches the pick to `to`, if `allowed` from its anchor. */
    fun drag(to: Int, allowed: (Int, Int) -> Boolean = { _, _ -> true }) = if (allowed(anchor, to)) copy(end = to) else this

    companion object {
        /** What a tap on `line` leaves picked: that line, the pick stretched to it, or nothing when it was picked already. */
        fun tapped(line: Int, pick: LinePick?, allowed: (Int, Int) -> Boolean = { _, _ -> true }): LinePick? {
            if (pick == null) return LinePick(line)
            if (line in pick.lines) return null
            val anchor = if (line < pick.lines.first) pick.lines.last else pick.lines.first
            return if (allowed(anchor, line)) LinePick(anchor, line) else LinePick(line)
        }

        /** Whether no hunk header sits between rows `a` and `b` of a diff, as a pick stays inside one hunk. */
        fun sameHunk(lines: List<DiffLine>, a: Int, b: Int): Boolean =
            a in lines.indices && b in lines.indices && (minOf(a, b)..maxOf(a, b)).none { lines[it].kind == DiffLine.Kind.HUNK }
    }
}

/** Picked lines quoted into an agent's input, in the desktop's format (`add_to_chat.rs`). `lines` count from 1. */
data class CodeQuote(
    val lines: IntRange,
    val text: String,
    val language: String,
    /** The lines as Copy takes them: a diff's without their signs. */
    val plain: String = text,
    /** What the payload says after the lines: which change a diff's are from. */
    val note: String = "",
) {
    /** "Line 40" or "Lines 40–58". */
    val title get() = if (lines.first == lines.last) "Line ${lines.first}" else "Lines ${lines.first}–${lines.last}"

    /** The text to put in the agent's input, naming `path`. */
    fun payload(path: String): String {
        val at = if (lines.first == lines.last) "${lines.first}" else "${lines.first}-${lines.last}"
        return "$path:$at$note\n```$language\n$text\n```"
    }

    companion object {
        /** Source lines `pick` of `lines`; null when they're all blank. */
        fun code(lines: List<String>, pick: IntRange, language: String): CodeQuote? {
            if (pick.first !in lines.indices || pick.last !in lines.indices) return null
            val text = lines.subList(pick.first, pick.last + 1).joinToString("\n")
            if (text.isBlank()) return null
            return CodeQuote(pick.first + 1..pick.last + 1, text, if (language == "text") "" else language)
        }

        /** Diff rows `pick`, each with its sign, numbered on the new side unless they only remove lines. */
        fun diff(lines: List<DiffLine>, pick: IntRange): CodeQuote? {
            if (pick.first !in lines.indices || pick.last !in lines.indices) return null
            val picked = lines.subList(pick.first, pick.last + 1).filter { it.kind != DiffLine.Kind.HUNK }
            val new = picked.mapNotNull { it.new }
            val numbers = new.ifEmpty { picked.mapNotNull { it.old } }
            if (numbers.isEmpty()) return null
            return CodeQuote(
                numbers.min()..numbers.max(), picked.joinToString("\n") { sign(it.kind) + it.text }, "diff",
                plain = picked.joinToString("\n") { it.text }, note = (if (new.isEmpty()) " (before)" else "") + ", uncommitted change",
            )
        }

        private fun sign(kind: DiffLine.Kind) = when (kind) {
            DiffLine.Kind.ADDED -> "+"
            DiffLine.Kind.DELETED -> "-"
            DiffLine.Kind.CONTEXT, DiffLine.Kind.HUNK -> " "
        }
    }
}

/** Where a query appears in some lines, ignoring case, and which match is current. */
data class CodeFind(val query: String, val matches: List<Match>, val current: Int = 0) {
    /** `start` and `end` are UTF-16 offsets in the line. */
    data class Match(val line: Int, val start: Int, val end: Int)

    val match get() = matches.getOrNull(current)

    private val byLine by lazy { matches.groupBy { it.line } }

    /** "3 of 12", or "No matches" once there is a query. */
    val position get() = when {
        query.isEmpty() -> ""
        matches.isEmpty() -> "No matches"
        else -> "${current + 1} of ${matches.size}"
    }

    /** The next match, or with `by = -1` the previous one, wrapping at the ends. */
    fun step(by: Int = 1) = if (matches.isEmpty()) this else copy(current = (current + by).mod(matches.size))

    /** Makes current the first match at or after `from`, else the last, so searching reloaded lines stays in place. */
    fun resume(from: Match): CodeFind {
        val at = matches.indexOfFirst { it.line > from.line || it.line == from.line && it.start >= from.start }
        return copy(current = if (at < 0) maxOf(matches.size - 1, 0) else at)
    }

    fun inLine(line: Int): List<Match> = byLine[line].orEmpty()

    companion object {
        fun of(query: String, lines: List<String>): CodeFind {
            if (query.isEmpty()) return CodeFind(query, emptyList())
            val matches = buildList {
                lines.forEachIndexed { line, text ->
                    var at = text.indexOf(query, ignoreCase = true)
                    while (at >= 0) {
                        add(Match(line, at, at + query.length))
                        at = text.indexOf(query, at + query.length, ignoreCase = true)
                    }
                }
            }
            return CodeFind(query, matches)
        }
    }
}
