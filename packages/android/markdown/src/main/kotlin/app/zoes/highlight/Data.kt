package app.zoes.highlight

private val yamlConstants = Words("true false yes no on off null True False Yes No On Off Null TRUE FALSE YES NO ON OFF NULL ~")

internal fun Lexer.json() {
    while (i < end) {
        val c = b[i]
        val start = i
        if (c == '"') {
            i++
            scanString(c, escapes = true, newlineEnds = true)
            var k = i
            while (k < end && isSpace(b[k])) k++
            emit(if (at(k) == ':') HighlightKind.PROPERTY else HighlightKind.STRING, start, i)
        } else if (c == '/' && at(i + 1) == '/') {
            skipLine()
            comment(start, i)
        } else if (c == '/' && at(i + 1) == '*') {
            blockComment(nested = false)
            comment(start, i)
        } else if (isDigit(c) || (c == '-' && isDigit(at(i + 1)))) {
            if (c == '-') {
                emit(HighlightKind.NUMBER, i, i + 1)
                i++
            }
            number()
        } else if (isLetter(c)) {
            while (i < end && isIdent(b[i])) i++
            if (matches("true", start) || matches("false", start) || matches("null", start)) emit(HighlightKind.KEYWORD, start, i)
        } else {
            i++
        }
    }
}

internal fun Lexer.toml() {
    var lineStart = true
    while (i < end) {
        val c = b[i]
        val start = i
        if (c == '\n') {
            lineStart = true
            i++
            continue
        }
        if (c == ' ' || c == '\t' || c == '\r') {
            i++
            continue
        }
        val atLineStart = lineStart
        lineStart = false
        if (c == '#') {
            skipLine()
            comment(start, i)
        } else if (c == '[' && atLineStart) {
            // A table header: its keys.
            while (at(i) == '[') i++
            while (i < end && b[i] != '\n' && b[i] != ']') {
                if (b[i] == '"' || b[i] == '\'') {
                    val q = i
                    i++
                    scanString(b[q], escapes = b[q] == '"', newlineEnds = true)
                    emit(HighlightKind.STRING, q, i)
                } else if (isIdent(b[i]) || b[i] == '-') {
                    val w = i
                    while (i < end && (isIdent(b[i]) || b[i] == '-')) i++
                    emit(HighlightKind.PROPERTY, w, i)
                } else {
                    i++
                }
            }
            while (i < end && b[i] == ']') i++
        } else if (c == '"' || c == '\'') {
            val triple = at(i + 1) == c && at(i + 2) == c
            i += if (triple) 3 else 1
            if (triple) {
                while (i < end && !(b[i] == c && at(i + 1) == c && at(i + 2) == c)) {
                    i += if (c == '"' && b[i] == '\\') 2 else 1
                }
                i = minOf(end, i + 3)
                while (at(i) == c) i++
            } else {
                scanString(c, escapes = c == '"', newlineEnds = true)
            }
            var k = i
            while (k < end && (b[k] == ' ' || b[k] == '\t')) k++
            emit(if (!triple && at(k) == '=') HighlightKind.PROPERTY else HighlightKind.STRING, start, i)
        } else if (isDigit(c) || ((c == '-' || c == '+') && isDigit(at(i + 1)))) {
            if (!isDigit(c)) i++
            while (i < end && (isIdent(b[i]) || b[i] in "-:.+" && isDigit(at(i + 1)) || b[i] == '.')) i++
            emit(if (isTomlKey()) HighlightKind.PROPERTY else HighlightKind.NUMBER, start, i)
        } else if (isIdent(c) || c == '-') {
            while (i < end && (isIdent(b[i]) || b[i] == '-' || b[i] == '.')) i++
            if (isTomlKey()) {
                emit(HighlightKind.PROPERTY, start, i)
            } else if (matches("true", start) || matches("false", start)) {
                emit(HighlightKind.KEYWORD, start, i)
            } else if (matches("inf", start) || matches("nan", start)) {
                emit(HighlightKind.NUMBER, start, i)
            }
        } else {
            i++
        }
    }
}

/** Whether `=` (not `==`) follows, so the word just read is a key. */
private fun Lexer.isTomlKey(): Boolean {
    var k = i
    while (k < end && (b[k] == ' ' || b[k] == '\t')) k++
    return at(k) == '=' && at(k + 1) != '='
}

internal fun Lexer.yaml() {
    while (i < end) yamlLine()
}

private fun Lexer.yamlLine() {
    val lineStart = i
    while (i < end && (b[i] == ' ' || b[i] == '\t')) i++
    val indent = i - lineStart
    if (at(i) == '#') {
        val start = i
        skipLine()
        comment(start, i)
    } else if (matches("---", i) || matches("...", i)) {
        skipLine()
    } else {
        while ((at(i) == '-' || at(i) == '?') && (at(i + 1) == ' ' || at(i + 1) == '\n' || i + 1 >= end)) {
            i++
            while (i < end && b[i] == ' ') i++
        }
        yamlKey()
        yamlValue(indent)
    }
    if (i < end && b[i] == '\n') i++
}

/** A mapping key at `i`, if the line has one: up to a `:` that a space or the line's end follows. */
private fun Lexer.yamlKey() {
    val start = i
    var k = i
    if (at(k) == '"' || at(k) == '\'') {
        val q = at(k)
        k++
        while (k < end && b[k] != q && b[k] != '\n') k += if (b[k] == '\\' && q == '"') 2 else 1
        k++
    } else {
        if (at(k) in "[{|>&*!%@`") return
        while (k < end && b[k] != '\n') {
            if (b[k] == ':' && (isSpace(at(k + 1)) || k + 1 >= end)) break
            if (b[k] == '#' && k > start && b[k - 1] == ' ') return
            k++
        }
    }
    if (!(at(k) == ':' && (isSpace(at(k + 1)) || k + 1 >= end) && k > start)) return
    var e = k
    while (e > start && b[e - 1] == ' ') e--
    emit(HighlightKind.PROPERTY, start, e)
    i = k + 1
}

private fun Lexer.yamlValue(indent: Int) {
    while (i < end && (b[i] == ' ' || b[i] == '\t')) i++
    while (at(i) == '&' || at(i) == '*' || at(i) == '!') {
        val start = i
        while (i < end && !isSpace(b[i])) i++
        emit(HighlightKind.TYPE, start, i)
        while (i < end && b[i] == ' ') i++
    }
    val start = i
    val c = at(i)
    if (c == '|' || c == '>') {
        // A block scalar: every following line indented past the key.
        skipLine()
        while (i < end) {
            var k = i + 1
            var spaces = 0
            while (k < end && b[k] == ' ') {
                k++
                spaces++
            }
            if (at(k) != '\n' && spaces <= indent && k < end) break
            if (k >= end) break
            i = k
            skipLine()
        }
        emit(HighlightKind.STRING, start + 1, i)
        return
    }
    if (c == '"' || c == '\'') {
        i++
        while (i < end && b[i] != c) {
            i += if (c == '"' && b[i] == '\\') 2 else 1
        }
        i = minOf(end, i + 1)
        emit(HighlightKind.STRING, start, i)
    } else if (c == '[' || c == '{') {
        yamlFlow()
    } else if (c != '\n' && c != '\u0000' && c != '#') {
        while (i < end && b[i] != '\n' && !(b[i] == '#' && b[i - 1] == ' ')) i++
        var e = i
        while (e > start && (b[e - 1] == ' ' || b[e - 1] == '\r')) e--
        emit(yamlScalar(start, e), start, e)
    }
    while (i < end && b[i] == ' ') i++
    if (at(i) == '#') {
        val c0 = i
        skipLine()
        comment(c0, i)
    } else {
        skipLine()
    }
}

private fun Lexer.yamlScalar(start: Int, stop: Int): HighlightKind {
    if (yamlConstants.contains(b, start, stop)) return HighlightKind.KEYWORD
    var k = start
    if (at(k) == '-' || at(k) == '+') k++
    if (!(k < stop && (isDigit(b[k]) || b[k] == '.'))) return HighlightKind.STRING
    for (j in k until stop) if (!(isDigit(b[j]) || b[j] in "._xXoOeE+-abcdefABCDEF")) return HighlightKind.STRING
    return HighlightKind.NUMBER
}

/** `[a, b]` and `{k: v}` on one line or many. */
private fun Lexer.yamlFlow() {
    var depth = 0
    while (i < end) {
        val c = b[i]
        val start = i
        if (c == '[' || c == '{') {
            depth++
            i++
        } else if (c == ']' || c == '}') {
            depth--
            i++
            if (depth == 0) return
        } else if (c == '"' || c == '\'') {
            i++
            scanString(c, escapes = c == '"', newlineEnds = false)
            emit(HighlightKind.STRING, start, i)
        } else if (c == '#' && i > 0 && isSpace(b[i - 1])) {
            skipLine()
            comment(start, i)
        } else if (isSpace(c) || c == ',') {
            i++
        } else {
            while (i < end && b[i] !in ",[]{}\n" && !(b[i] == ':' && isSpace(at(i + 1)))) i++
            var e = i
            while (e > start && b[e - 1] == ' ') e--
            emit(if (at(i) == ':') HighlightKind.PROPERTY else yamlScalar(start, e), start, e)
            if (at(i) == ':') i++
        }
    }
}

internal fun Lexer.css() {
    var depth = 0
    var declaring = false
    var statementStart = true
    while (i < end) {
        val c = b[i]
        val start = i
        if (isSpace(c)) {
            i++
            continue
        }
        if (c == '/' && at(i + 1) == '*') {
            blockComment(nested = false)
            comment(start, i)
            continue
        }
        if (c == '/' && at(i + 1) == '/') {
            skipLine()
            comment(start, i)
            continue
        }
        if (statementStart) {
            statementStart = false
            // Inside a block, a statement that reaches `{` before `;` or `}` is a nested rule's selector.
            declaring = depth > 0 && !selectorAhead()
        }
        when {
            c == '{' -> {
                depth++
                i++
                statementStart = true
            }
            c == '}' -> {
                depth = maxOf(0, depth - 1)
                i++
                statementStart = true
            }
            c == ';' -> {
                i++
                statementStart = true
            }
            c == '"' || c == '\'' -> {
                i++
                scanString(c, escapes = true, newlineEnds = true)
                emit(HighlightKind.STRING, start, i)
            }
            c == '@' -> {
                i++
                while (i < end && (isIdent(b[i]) || b[i] == '-')) i++
                emit(HighlightKind.KEYWORD, start, i)
            }
            c == '!' && matches("!important", i) -> {
                i += 10
                emit(HighlightKind.KEYWORD, start, i)
            }
            declaring -> cssDeclaration()
            else -> cssSelectorToken()
        }
    }
}

private fun Lexer.selectorAhead(): Boolean {
    var k = i
    var parens = 0
    while (k < end) {
        val c = b[k]
        if (c == '(') {
            parens++
        } else if (c == ')') {
            parens--
        } else if (parens == 0) {
            if (c == '{') return true
            if (c == ';' || c == '}') return false
        }
        if (c == '"' || c == '\'') {
            k++
            while (k < end && b[k] != c && b[k] != '\n') k++
        }
        k++
    }
    return false
}

/** One token of `name: value`. */
private fun Lexer.cssDeclaration() {
    val c = b[i]
    val start = i
    var k = i
    while (k < end && (isIdent(b[k]) || b[k] == '-')) k++
    if (k > i) {
        var e = k
        while (e < end && b[e] == ' ') e++
        val isName = at(e) == ':' && !isPropertyValueContext()
        if (isDigit(c) || (c == '-' && (isDigit(at(i + 1)) || at(i + 1) == '.'))) {
            i++
            while (i < end && (isIdent(b[i]) || b[i] == '.' || b[i] == '%')) i++
            emit(HighlightKind.NUMBER, start, i)
            return
        }
        i = k
        if (isName) {
            emit(HighlightKind.PROPERTY, start, i)
        } else if (at(i) == '(') {
            emit(HighlightKind.FUNCTION, start, i)
            if (matches("url", start) && i - start == 3) {
                val open = i + 1
                while (i < end && b[i] != ')' && b[i] != '\n') i++
                if (at(open) != '"' && at(open) != '\'') emit(HighlightKind.STRING, open, i) else i = open
            }
        }
        return
    }
    if (c == '#') {
        i++
        while (i < end && isIdent(b[i])) i++
        emit(HighlightKind.NUMBER, start, i)
        return
    }
    if (c == '.' && isDigit(at(i + 1))) {
        i++
        while (i < end && (isIdent(b[i]) || b[i] == '%')) i++
        emit(HighlightKind.NUMBER, start, i)
        return
    }
    i++
}

/** Whether a `:` was already seen in this declaration (so a word before another `:` is a value, as in `a:hover` inside a value). */
private fun Lexer.isPropertyValueContext(): Boolean {
    var k = i - 1
    while (k >= 0) {
        val c = b[k]
        if (c == ';' || c == '{' || c == '}') return false
        if (c == ':') return true
        k--
    }
    return false
}

private fun Lexer.cssSelectorToken() {
    val c = b[i]
    val start = i
    when {
        c == '.' || c == '#' -> {
            i++
            while (i < end && (isIdent(b[i]) || b[i] == '-')) i++
            emit(HighlightKind.PROPERTY, start, i)
        }
        c == ':' -> {
            i++
            if (at(i) == ':') i++
            while (i < end && (isIdent(b[i]) || b[i] == '-')) i++
            emit(HighlightKind.ATTRIBUTE, start, i)
        }
        c == '[' -> {
            i++
            val name = i
            while (i < end && (isIdent(b[i]) || b[i] == '-')) i++
            emit(HighlightKind.ATTRIBUTE, name, i)
        }
        isIdentStart(c) || c == '-' -> {
            while (i < end && (isIdent(b[i]) || b[i] == '-')) i++
            var e = i
            while (e < end && b[e] == ' ') e++
            if (at(e) == ':' && isPreludeFeature()) {
                emit(HighlightKind.PROPERTY, start, i)
            } else if (isDigit(c)) {
                emit(HighlightKind.NUMBER, start, i)
            } else {
                emit(HighlightKind.KEYWORD, start, i)
            }
        }
        isDigit(c) -> {
            while (i < end && (isIdent(b[i]) || b[i] == '.' || b[i] == '%')) i++
            emit(HighlightKind.NUMBER, start, i)
        }
        else -> i++
    }
}

/** Whether the word just read sits inside an at-rule's parentheses, as `max-width` does in `@media (max-width: 600px)`. */
private fun Lexer.isPreludeFeature(): Boolean {
    var k = i - 1
    while (k >= 0 && b[k] != '\n') {
        if (b[k] == '(') return true
        if (b[k] == ')') return false
        k--
    }
    return false
}
