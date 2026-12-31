package app.zoes.highlight

internal fun Lexer.html() {
    while (i < end) {
        val c = b[i]
        val start = i
        if (c != '<') {
            i++
            continue
        }
        if (matches("<!--", i)) {
            i += 4
            while (i < end && !matches("-->", i)) i++
            i = minOf(end, i + 3)
            comment(start, i)
        } else if (at(i + 1) == '!' || at(i + 1) == '?') {
            while (i < end && b[i] != '>') i++
            i = minOf(end, i + 1)
            emit(HighlightKind.KEYWORD, start, i)
        } else if (isLetter(at(i + 1)) || (at(i + 1) == '/' && isLetter(at(i + 2)))) {
            val closing = at(i + 1) == '/'
            i += if (closing) 2 else 1
            val name = i
            while (i < end && (isIdent(b[i]) || b[i] == '-' || b[i] == ':')) i++
            emit(HighlightKind.KEYWORD, name, i)
            val tag = b.substring(name, i).lowercase()
            val scriptType = tagAttributes()
            if (!closing && (tag == "script" || tag == "style")) {
                embedded(if (tag == "style") Language.CSS else scriptType?.let(::scriptLanguage) ?: Language.JAVASCRIPT, tag)
            }
        } else {
            i++
        }
    }
}

private fun scriptLanguage(type: String): Language {
    val t = type.lowercase()
    if ("json" in t) return Language.JSON
    if ("typescript" in t) return Language.TYPESCRIPT
    if (t.isEmpty() || "javascript" in t || t == "module") return Language.JAVASCRIPT
    return Language.TEXT
}

/** A tag's attributes through its `>`: names as attributes, values as strings. Returns its `type`, if it has one. */
private fun Lexer.tagAttributes(): String? {
    var scriptType: String? = null
    while (i < end) {
        val c = b[i]
        if (c == '>') {
            i++
            break
        }
        if (isSpace(c) || c == '/') {
            i++
            continue
        }
        if (c == '=') {
            i++
            while (i < end && isSpace(b[i])) i++
            val start = i
            if (at(i) == '"' || at(i) == '\'') {
                val q = b[i]
                i++
                while (i < end && b[i] != q) i++
                i = minOf(end, i + 1)
            } else {
                while (i < end && !isSpace(b[i]) && b[i] != '>') i++
            }
            emit(HighlightKind.STRING, start, i)
            if (scriptType == "") {
                val quoted = at(start) == '"' || at(start) == '\''
                scriptType = if (quoted) b.substring(start + 1, maxOf(start + 1, i - 1)) else b.substring(start, i)
            }
            continue
        }
        val start = i
        while (i < end && !isSpace(b[i]) && b[i] != '=' && b[i] != '>' && b[i] != '/') i++
        if (i == start) i++
        emit(HighlightKind.ATTRIBUTE, start, i)
        if (matches("type", start) && i - start == 4 && scriptType == null) scriptType = ""
    }
    return scriptType
}

/** The content of a `<script>` or `<style>` up to its closing tag, in its own language. */
private fun Lexer.embedded(language: Language, tag: String) {
    val start = i
    var k = i
    val close = "</$tag"
    while (k < end) {
        if (b[k] == '<' && k + close.length <= end) {
            var same = true
            for (j in close.indices) {
                if (b[k + j].code or (if (j > 1) 0x20 else 0) != close[j].code) {
                    same = false
                    break
                }
            }
            if (same) break
        }
        k++
    }
    lexRange(language, start, k)
    i = k
}

/** Lexes `start..<stop` as `language`, its spans after those found so far. */
private fun Lexer.lexRange(language: Language, start: Int, stop: Int) {
    if (start >= stop) return
    val inner = Lexer(b, start, stop)
    inner.lex(language)
    for (span in inner.out) emit(span.kind, span.start, span.end)
}

private class Fence(val ch: Char, val len: Int, val body: Int, val language: Language)

internal fun Lexer.markdown() {
    var fence: Fence? = null
    while (i < end) {
        val lineStart = i
        var k = i
        while (k < end && b[k] == ' ') k++
        val indent = k - lineStart
        var lineEnd = k
        while (lineEnd < end && b[lineEnd] != '\n') lineEnd++
        val open = fence
        if (open != null) {
            var run = 0
            while (k + run < lineEnd && b[k + run] == open.ch) run++
            var rest = k + run
            while (rest < lineEnd && isSpace(b[rest])) rest++
            if (indent <= 3 && run >= open.len && rest == lineEnd) {
                if (open.language == Language.TEXT) {
                    emit(HighlightKind.STRING, open.body, lineStart)
                } else {
                    lexRange(open.language, open.body, lineStart)
                }
                emit(HighlightKind.STRING, lineStart, lineEnd)
                fence = null
            }
            i = if (lineEnd < end) lineEnd + 1 else end
            continue
        }
        val c = at(k)
        if (indent <= 3 && (c == '`' || c == '~')) {
            var run = 0
            while (k + run < lineEnd && b[k + run] == c) run++
            var infoHasBacktick = false
            if (c == '`') for (j in k + run until lineEnd) if (b[j] == c) infoHasBacktick = true
            if (run >= 3 && !infoHasBacktick) {
                var w = k + run
                while (w < lineEnd && b[w] == ' ') w++
                val word = w
                while (w < lineEnd && !isSpace(b[w])) w++
                val label = b.substring(word, w)
                emit(HighlightKind.STRING, lineStart, lineEnd)
                val body = if (lineEnd < end) lineEnd + 1 else end
                fence = Fence(c, run, body, Language.of(Highlighter.language(label)))
                i = body
                continue
            }
        }
        if (indent <= 3 && c == '#') {
            var hashes = 0
            while (k + hashes < lineEnd && b[k + hashes] == '#') hashes++
            if (hashes <= 6 && (k + hashes == lineEnd || b[k + hashes] == ' ' || b[k + hashes] == '\t')) {
                emit(HighlightKind.TITLE, k, lineEnd)
                i = if (lineEnd < end) lineEnd + 1 else end
                continue
            }
        }
        i = k
        // Quote and list markers lead the line.
        while (i < lineEnd) {
            val m = b[i]
            if (m == '>') {
                emit(HighlightKind.KEYWORD, i, i + 1)
                i++
            } else if ((m == '-' || m == '*' || m == '+') && (at(i + 1) == ' ' || i + 1 == lineEnd)) {
                emit(HighlightKind.KEYWORD, i, i + 1)
                i++
                if (matches(" [ ]", i) || matches(" [x]", i) || matches(" [X]", i)) {
                    emit(HighlightKind.KEYWORD, i + 1, i + 4)
                    i += 4
                }
            } else if (isDigit(m)) {
                var d = i
                while (d < lineEnd && isDigit(b[d])) d++
                if (!(d - i <= 9 && (at(d) == '.' || at(d) == ')') && (at(d + 1) == ' ' || d + 1 == lineEnd))) break
                emit(HighlightKind.KEYWORD, i, d + 1)
                i = d + 1
            } else if (m == ' ' || m == '\t') {
                i++
            } else {
                break
            }
        }
        markdownInline(lineEnd)
        i = if (lineEnd < end) lineEnd + 1 else end
    }
    val open = fence ?: return
    if (open.language == Language.TEXT) emit(HighlightKind.STRING, open.body, end) else lexRange(open.language, open.body, end)
}

/** Code spans, links' destinations, autolinks, web addresses and HTML in one line. */
private fun Lexer.markdownInline(lineEnd: Int) {
    while (i < lineEnd) {
        val c = b[i]
        val start = i
        if (c == '\\') {
            i += 2
        } else if (c == '`') {
            var run = 0
            while (at(i + run) == c) run++
            var k = i + run
            var closed = false
            while (k < lineEnd) {
                if (b[k] == c) {
                    var r = 0
                    while (at(k + r) == c) r++
                    if (r == run) {
                        k += r
                        closed = true
                        break
                    }
                    k += r
                } else {
                    k++
                }
            }
            i = if (closed) k else i + run
            if (closed) emit(HighlightKind.STRING, start, i)
        } else if (c == ']' && at(i + 1) == '(') {
            i += 2
            val url = i
            while (i < lineEnd && b[i] != ')' && b[i] != ' ') i++
            emit(HighlightKind.URL, url, i)
        } else if (c == '<' && matchesURL(i + 1)) {
            i++
            val url = i
            while (i < lineEnd && b[i] != '>') i++
            emit(HighlightKind.URL, url, i)
        } else if (c == 'h' && matchesURL(i) && (i == 0 || !isIdent(b[i - 1]))) {
            while (i < lineEnd && !isURLEnd(b[i])) i++
            while (i > start && b[i - 1] in ".,;:!?") i--
            emit(HighlightKind.URL, start, i)
        } else if (c == '<' && matches("<!--", i)) {
            while (i < lineEnd && !matches("-->", i)) i++
            i = minOf(lineEnd, i + 3)
            comment(start, i)
        } else if (c == '<' && (isLetter(at(i + 1)) || (at(i + 1) == '/' && isLetter(at(i + 2))))) {
            i += if (at(i + 1) == '/') 2 else 1
            val name = i
            while (i < lineEnd && (isIdent(b[i]) || b[i] == '-')) i++
            emit(HighlightKind.KEYWORD, name, i)
        } else {
            i++
        }
    }
}
