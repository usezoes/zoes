package app.zoes.highlight

/** A set of words, from a space-separated list. */
internal class Words(list: String) {
    private val set = list.split(' ').filter { it.isNotEmpty() }.toHashSet()
    private val longest = set.maxOfOrNull { it.length } ?: 0

    fun contains(b: String, start: Int, end: Int): Boolean = end - start <= longest && b.substring(start, end) in set
}

/** The text being lexed and the spans found so far. Every lexer reads `b` between `i` and `end` and calls `emit`. */
internal class Lexer(val b: String, start: Int = 0, val end: Int = b.length) {
    var i = start
    val out = ArrayList<HighlightSpan>()

    /** The unit at `k`, or NUL past the end. */
    fun at(k: Int): Char = if (k < end && k >= 0) b[k] else '\u0000'

    fun emit(kind: HighlightKind, start: Int, stop: Int) {
        // A token never reaches back over one already found.
        val last = out.lastOrNull()
        val from = maxOf(start, last?.end ?: 0)
        if (kind == HighlightKind.PLAIN || from >= stop) return
        if (last != null && last.kind == kind && last.end == from) {
            out[out.lastIndex] = last.copy(end = stop)
        } else {
            out.add(HighlightSpan(from, stop, kind))
        }
    }

    /** Whether the text at `k` spells `s`. */
    fun matches(s: String, k: Int): Boolean = k + s.length <= end && b.startsWith(s, k)

    fun skipLine() {
        while (i < end && b[i] != '\n') i++
    }

    /** A comment from `start` to `stop`, with any web address in it marked as a URL. */
    fun comment(start: Int, stop: Int) {
        var k = start
        var from = start
        while (k < stop) {
            if (b[k] == 'h' && matchesURL(k)) {
                var e = k
                while (e < stop && !isURLEnd(b[e])) e++
                while (e > k && b[e - 1] in ".,;:!?") e--
                emit(HighlightKind.COMMENT, from, k)
                emit(HighlightKind.URL, k, e)
                k = e
                from = e
                continue
            }
            k++
        }
        emit(HighlightKind.COMMENT, from, stop)
    }

    fun matchesURL(k: Int): Boolean = matches("https://", k) || matches("http://", k)

    fun isURLEnd(c: Char): Boolean = c <= ' ' || c == ')' || c == '>' || c == '"' || c == '\'' || c == '`'

    /** A number at `i`: decimal, hex, octal or binary, with underscores, a fraction, an exponent and a suffix. */
    fun number() {
        val start = i
        if (b[i] == '0' && at(i + 1) in "xXoObB") {
            i += 2
            while (i < end && isIdent(b[i])) i++
        } else {
            while (i < end && (isDigit(b[i]) || b[i] == '_')) i++
            if (at(i) == '.' && isDigit(at(i + 1))) {
                i++
                while (i < end && (isDigit(b[i]) || b[i] == '_')) i++
            }
            if ((at(i) == 'e' || at(i) == 'E') && (isDigit(at(i + 1)) || ((at(i + 1) == '+' || at(i + 1) == '-') && isDigit(at(i + 2))))) {
                i += 2
                while (i < end && isDigit(b[i])) i++
            }
            // Suffixes: 10u32, 1.5f, 10L, 10n.
            while (i < end && isIdent(b[i])) i++
        }
        emit(HighlightKind.NUMBER, start, i)
    }

    /** Steps over one code point, so a surrogate pair is never split. */
    fun skipScalar() {
        i++
        if (i < end && b[i].isLowSurrogate() && b[i - 1].isHighSurrogate()) i++
    }
}

// ASCII only: `Char.isDigit` and friends also accept other scripts.
internal fun isDigit(c: Char): Boolean = c in '0'..'9'
internal fun isLetter(c: Char): Boolean = c in 'a'..'z' || c in 'A'..'Z'
internal fun isUpper(c: Char): Boolean = c in 'A'..'Z'

/** Letters, digits, `_`, `$` and anything non-ASCII, so a word never ends inside a character. */
internal fun isIdent(c: Char): Boolean = isLetter(c) || isDigit(c) || c == '_' || c == '$' || c.code >= 0x80
internal fun isIdentStart(c: Char): Boolean = isLetter(c) || c == '_' || c.code >= 0x80
internal fun isSpace(c: Char): Boolean = c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == '\u000C'
