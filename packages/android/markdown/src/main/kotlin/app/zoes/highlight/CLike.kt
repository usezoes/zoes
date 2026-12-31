package app.zoes.highlight

/** What sets one curly-brace language apart from another. */
internal data class CSpec(
    val keywords: Words,
    /** Built-in lowercase types: `i32`, `string`, `int`. */
    val types: Words = Words(""),
    /** Keywords whose next word names a function, and those whose next word names a type. */
    val functionDecl: Words = Words(""),
    val typeDecl: Words = Words(""),
    val strings: Strings,
    val slashComments: Boolean = true,
    val hashComments: Boolean = false,
    val nestedComments: Boolean = false,
    /** `@name` is an attribute, annotation or decorator. */
    val annotations: Boolean = false,
    /** `#[derive(…)]` is an attribute (Rust). */
    val hashAttributes: Boolean = false,
    /** `#if`, `#available` are directives (Swift). */
    val hashDirectives: Boolean = false,
    val regex: Boolean = false,
    val jsx: Boolean = false,
    /** `SCREAMING_CASE` names a constant. */
    val screamingConstants: Boolean = true,
    /** `name!(…)` is a macro call (Rust). */
    val macros: Boolean = false,
    /** `{ key: value }` keys are properties (JavaScript). */
    val objectKeys: Boolean = false,
) {
    enum class Strings { C, RUST, SWIFT, GO, JS, PYTHON, KOTLIN, JAVA }
}

private const val NONE = '\u0000'

private enum class Decl { NONE, FUNCTION, TYPE }

private enum class Interpolation { NONE, DOLLAR_BRACE, BACKSLASH_PAREN, DOLLAR, BRACE }

/** State of a C-family lex: what came before the current token. */
private class CState {
    var prev = NONE
    var prevAt = -1
    var regexOK = true
    var pending = Decl.NONE
    val brackets = ArrayList<Char>()
    var lineStart = true
}

internal fun Lexer.clike(spec: CSpec) {
    code(spec, CState(), NONE)
}

/** Lexes code until `close` at depth 0 (left unconsumed), or the end. */
private fun Lexer.code(spec: CSpec, s: CState, close: Char) {
    val open = if (close == '}') '{' else if (close == ')') '(' else NONE
    var depth = 0
    while (i < end) {
        val c = b[i]
        if (isSpace(c)) {
            if (c == '\n') s.lineStart = true
            i++
            continue
        }
        val start = i
        val wasLineStart = s.lineStart
        s.lineStart = false
        when {
            c == '/' && spec.slashComments && at(i + 1) == '/' -> {
                skipLine()
                comment(start, i)
                continue
            }
            c == '/' && spec.slashComments && at(i + 1) == '*' -> {
                blockComment(spec.nestedComments)
                comment(start, i)
                continue
            }
            c == '#' && spec.hashComments -> {
                skipLine()
                comment(start, i)
                continue
            }
            c == '/' && spec.regex && s.regexOK -> {
                if (regexLiteral()) {
                    emit(HighlightKind.STRING, start, i)
                    s.regexOK = false
                    s.prev = '/'
                    continue
                }
                i++
            }
            c == '#' && spec.hashAttributes && (at(i + 1) == '[' || (at(i + 1) == '!' && at(i + 2) == '[')) -> {
                hashAttribute()
                emit(HighlightKind.ATTRIBUTE, start, i)
                s.regexOK = true
                continue
            }
            c == '#' && spec.strings == CSpec.Strings.SWIFT && swiftRawString() -> {
                emit(HighlightKind.STRING, start, i)
                s.regexOK = false
                s.prev = '"'
                continue
            }
            c == '#' && spec.hashDirectives && isIdentStart(at(i + 1)) -> {
                i++
                while (i < end && isIdent(b[i])) i++
                emit(HighlightKind.PREPROC, start, i)
                continue
            }
            c == '"' || c == '\'' || c == '`' -> {
                if (quote(spec, s, c)) {
                    s.regexOK = false
                    s.prev = c
                    s.pending = Decl.NONE
                    continue
                }
                i++
            }
            c == '@' && spec.annotations && isIdentStart(at(i + 1)) && (spec.strings != CSpec.Strings.PYTHON || wasLineStart) -> {
                i++
                while (i < end && (isIdent(b[i]) || (b[i] == '.' && isIdentStart(at(i + 1))))) i++
                emit(HighlightKind.ATTRIBUTE, start, i)
                s.regexOK = true
                continue
            }
            c == '<' && spec.jsx && s.regexOK && opensJSX() -> {
                jsxElement(spec)
                s.regexOK = false
                s.prev = '>'
                continue
            }
            isDigit(c) || (c == '.' && isDigit(at(i + 1)) && s.prev != '.') -> {
                number()
                s.regexOK = false
                s.prev = '0'
                s.prevAt = i - 1
                s.pending = Decl.NONE
                continue
            }
            isIdentStart(c) || c == '$' -> {
                if (prefixedString(spec)) {
                    s.regexOK = false
                    s.prev = '"'
                    continue
                }
                ident(spec, s)
                continue
            }
            else -> {
                if (c == close && depth == 0) return
                if (c == open) depth++ else if (c == close) depth--
                if (c == '(' || c == '[' || c == '{') {
                    s.brackets.add(c)
                } else if (c == ')' || c == ']' || c == '}') {
                    s.brackets.removeLastOrNull()
                }
                // A word after `)`, `]` or `}` divides; after any other mark a `/` opens a regex.
                s.regexOK = !(c == ')' || c == ']' || c == '}')
                if (c != '<' && c != '>' && c != ',') s.pending = Decl.NONE
                i++
            }
        }
        s.prev = c
        s.prevAt = start
    }
}

internal fun Lexer.blockComment(nested: Boolean) {
    i += 2
    var depth = 1
    while (i < end) {
        if (b[i] == '*' && at(i + 1) == '/') {
            i += 2
            depth--
            if (depth == 0 || !nested) return
        } else if (nested && b[i] == '/' && at(i + 1) == '*') {
            i += 2
            depth++
        } else {
            i++
        }
    }
}

private fun Lexer.ident(spec: CSpec, s: CState) {
    val start = i
    while (i < end && isIdent(b[i])) i++
    val afterDot = s.prev == '.' && at(s.prevAt - 1) != '.'
    try {
        if (!afterDot && spec.keywords.contains(b, start, i)) {
            emit(HighlightKind.KEYWORD, start, i)
            s.pending = if (spec.functionDecl.contains(b, start, i)) {
                Decl.FUNCTION
            } else if (spec.typeDecl.contains(b, start, i)) {
                Decl.TYPE
            } else {
                Decl.NONE
            }
            s.regexOK = true
            return
        }
        s.regexOK = false
        var next = i
        while (next < end && (b[next] == ' ' || b[next] == '\t')) next++
        val after = at(next)
        val kind = if (spec.macros && at(i) == '!' && at(i + 1) != '=') {
            i++
            HighlightKind.FUNCTION
        } else if (s.pending == Decl.FUNCTION || after == '(') {
            if (s.pending == Decl.TYPE) HighlightKind.TYPE else HighlightKind.FUNCTION
        } else if (s.pending == Decl.TYPE) {
            HighlightKind.TYPE
        } else if (spec.screamingConstants && isConstant(start, i)) {
            HighlightKind.PROPERTY
        } else if (isUpper(b[start])) {
            HighlightKind.TYPE
        } else if (afterDot) {
            HighlightKind.PROPERTY
        } else if (spec.objectKeys && after == ':' && at(next + 1) != ':' && (s.prev == '{' || s.prev == ',') && s.brackets.lastOrNull() == '{') {
            HighlightKind.PROPERTY
        } else if (spec.types.contains(b, start, i)) {
            HighlightKind.TYPE
        } else {
            HighlightKind.PLAIN
        }
        s.pending = Decl.NONE
        emit(kind, start, i)
    } finally {
        s.prev = b[i - 1]
        s.prevAt = i - 1
    }
}

private fun Lexer.isConstant(start: Int, stop: Int): Boolean {
    if (stop - start < 2 || !isUpper(b[start])) return false
    for (k in start until stop) if (!(isUpper(b[k]) || isDigit(b[k]) || b[k] == '_')) return false
    return true
}

/** `#[…]` or `#![…]` through its closing bracket, strings inside included. */
private fun Lexer.hashAttribute() {
    while (i < end && b[i] != '[') i++
    var depth = 0
    while (i < end) {
        val c = b[i]
        if (c == '"') {
            i++
            scanString(c, escapes = true, newlineEnds = false)
            continue
        }
        if (c == '[') {
            depth++
        } else if (c == ']') {
            depth--
            if (depth == 0) {
                i++
                return
            }
        }
        i++
    }
}

/** Scans to just past the closing `quote`, returning false when the string ran out unclosed. */
internal fun Lexer.scanString(quote: Char, escapes: Boolean, newlineEnds: Boolean): Boolean {
    while (i < end) {
        val c = b[i]
        if (c == quote) {
            i++
            return true
        }
        if (escapes && c == '\\') {
            i++
            if (i < end) skipScalar()
            continue
        }
        if (newlineEnds && c == '\n') return false
        i++
    }
    return false
}

/** A regex literal at `/`, through its flags; false (and `i` unmoved) if the line ends first. */
private fun Lexer.regexLiteral(): Boolean {
    val start = i
    i++
    var inClass = false
    while (i < end) {
        val c = b[i]
        if (c == '\n') break
        if (c == '\\') {
            i += 2
            continue
        }
        if (c == '[') {
            inClass = true
        } else if (c == ']') {
            inClass = false
        } else if (c == '/' && !inClass) {
            i++
            while (i < end && isLetter(b[i])) i++
            return true
        }
        i++
    }
    i = start
    return false
}

/** Swift `#"…"#` and `#"""…"""#` at `#`; false (and `i` unmoved) for any other `#`. */
private fun Lexer.swiftRawString(): Boolean {
    var k = i
    while (at(k) == '#') k++
    if (at(k) != '"') return false
    val hashes = k - i
    val triple = at(k + 1) == '"' && at(k + 2) == '"'
    i = k + if (triple) 3 else 1
    while (i < end) {
        if (b[i] == '"' && (!triple || (at(i + 1) == '"' && at(i + 2) == '"'))) {
            val q = i + if (triple) 3 else 1
            var h = 0
            while (h < hashes && at(q + h) == '#') h++
            if (h == hashes) {
                i = q + h
                return true
            }
        }
        if (!triple && b[i] == '\n') return true
        i++
    }
    return true
}

/** A string at a quote, by the language's rules; false when `c` opens no string here (a Rust lifetime). */
private fun Lexer.quote(spec: CSpec, s: CState, c: Char): Boolean {
    val start = i
    val triple = at(i + 1) == c && at(i + 2) == c
    val strings = spec.strings
    when {
        c == '\'' && (strings == CSpec.Strings.RUST || strings == CSpec.Strings.GO || strings == CSpec.Strings.JAVA ||
            strings == CSpec.Strings.KOTLIN || strings == CSpec.Strings.C) -> {
            // A character, unless it's a Rust lifetime: `'a` with no closing quote right after one character.
            i++
            if (at(i) == '\\') {
                scanString(c, escapes = true, newlineEnds = true)
            } else {
                val ch = i
                if (i < end) skipScalar()
                if (at(i) == c) {
                    i++
                } else if (strings == CSpec.Strings.RUST && isIdentStart(at(ch))) {
                    while (i < end && isIdent(b[i])) i++
                    s.prev = 'a'
                    return true
                } else {
                    scanString(c, escapes = true, newlineEnds = true)
                }
            }
            emit(HighlightKind.STRING, start, i)
        }
        strings == CSpec.Strings.GO && c == '`' -> {
            i++
            scanString(c, escapes = false, newlineEnds = false)
            emit(HighlightKind.STRING, start, i)
        }
        strings == CSpec.Strings.JS && c == '`' -> {
            i++
            interpolated(spec, start, c, triple = false, escapes = true, newlineEnds = false, opener = Interpolation.DOLLAR_BRACE)
        }
        strings == CSpec.Strings.PYTHON -> pythonString(spec, start, "", c)
        c == '"' && (strings == CSpec.Strings.SWIFT || strings == CSpec.Strings.KOTLIN || strings == CSpec.Strings.JAVA) -> {
            i += if (triple) 3 else 1
            val opener = when (strings) {
                CSpec.Strings.SWIFT -> Interpolation.BACKSLASH_PAREN
                CSpec.Strings.KOTLIN -> Interpolation.DOLLAR
                else -> Interpolation.NONE
            }
            interpolated(spec, start, c, triple, escapes = !(strings == CSpec.Strings.KOTLIN && triple), newlineEnds = !triple, opener = opener)
        }
        c == '`' || (strings == CSpec.Strings.SWIFT && c == '\'') -> return false
        else -> {
            i++
            scanString(c, escapes = true, newlineEnds = strings != CSpec.Strings.RUST)
            emit(HighlightKind.STRING, start, i)
        }
    }
    return true
}

/** A string with code inside: `${…}`, `\(…)`, `$name` or `{…}`. Code inside reads as code; the rest is string. */
private fun Lexer.interpolated(
    spec: CSpec,
    start: Int,
    quote: Char,
    triple: Boolean,
    escapes: Boolean,
    newlineEnds: Boolean,
    opener: Interpolation,
) {
    var from = start
    while (i < end) {
        val c = b[i]
        if (c == quote && (!triple || (at(i + 1) == quote && at(i + 2) == quote))) {
            i += if (triple) 3 else 1
            // A Kotlin or Swift raw `"""` ends at the last of a run of quotes.
            while (triple && at(i) == quote) i++
            break
        }
        if (newlineEnds && c == '\n') break
        var skip = 0
        var close = NONE
        when {
            (opener == Interpolation.DOLLAR_BRACE || opener == Interpolation.DOLLAR) && c == '$' && at(i + 1) == '{' -> {
                skip = 2
                close = '}'
            }
            opener == Interpolation.BACKSLASH_PAREN && c == '\\' && at(i + 1) == '(' -> {
                skip = 2
                close = ')'
            }
            opener == Interpolation.BRACE && c == '{' && at(i + 1) == '{' -> {
                i += 2
                continue
            }
            opener == Interpolation.BRACE && c == '{' -> {
                skip = 1
                close = '}'
            }
        }
        if (close != NONE) {
            emit(HighlightKind.STRING, from, i)
            i += skip
            code(spec, CState(), close)
            if (i < end) i++
            from = i
            continue
        }
        if (opener == Interpolation.DOLLAR && c == '$' && isIdentStart(at(i + 1))) {
            emit(HighlightKind.STRING, from, i)
            i++
            while (i < end && isIdent(b[i]) && b[i] != '$') i++
            from = i
            continue
        }
        if (escapes && c == '\\') {
            i++
            if (i < end) skipScalar()
            continue
        }
        i++
    }
    emit(HighlightKind.STRING, from, i)
}

/** A string whose prefix is a word: Rust `r#"…"#`, `b"…"`, `br"…"`, Python `f"…"`, `rb'…'`. */
private fun Lexer.prefixedString(spec: CSpec): Boolean {
    val start = i
    when (spec.strings) {
        CSpec.Strings.RUST -> {
            var k = i
            if (at(k) == 'b' || at(k) == 'c') k++
            val raw = at(k) == 'r'
            if (raw) k++
            var hashes = 0
            while (raw && at(k + hashes) == '#') hashes++
            val q = at(k + hashes)
            if (!(k > i && (q == '"' || (q == '\'' && !raw && hashes == 0 && at(i) == 'b')))) {
                // `r#type`: a raw identifier.
                if (raw && hashes == 1 && isIdentStart(q) && k == i + 1) {
                    i = k + 1
                    while (i < end && isIdent(b[i])) i++
                    emit(HighlightKind.PLAIN, start, i)
                    return true
                }
                return false
            }
            i = k + hashes + 1
            if (q == '\'') {
                scanString(q, escapes = true, newlineEnds = true)
            } else if (raw) {
                while (i < end) {
                    if (b[i] == q) {
                        var h = 0
                        while (h < hashes && at(i + 1 + h) == '#') h++
                        if (h == hashes) {
                            i += 1 + hashes
                            break
                        }
                    }
                    i++
                }
            } else {
                scanString(q, escapes = true, newlineEnds = false)
            }
            emit(HighlightKind.STRING, start, i)
            return true
        }
        CSpec.Strings.PYTHON -> {
            var k = i
            while (k - i < 3 && at(k) in "rRbBuUfF") k++
            val q = at(k)
            if (!(k > i && (q == '"' || q == '\''))) return false
            val prefix = b.substring(i, k).lowercase()
            i = k
            pythonString(spec, start, prefix, q)
            return true
        }
        else -> return false
    }
}

private fun Lexer.pythonString(spec: CSpec, start: Int, prefix: String, q: Char) {
    val triple = at(i + 1) == q && at(i + 2) == q
    i += if (triple) 3 else 1
    val opener = if ('f' in prefix) Interpolation.BRACE else Interpolation.NONE
    interpolated(spec, start, q, triple, escapes = true, newlineEnds = !triple, opener = opener)
}

/** A JSX element at `<`: its tags as tags, attribute names as attributes, `{…}` as code, the rest as text. */
private fun Lexer.jsxElement(spec: CSpec) {
    i++
    if (at(i) == '>') {
        i++
        jsxChildren(spec)
        return
    }
    jsxName()
    while (i < end) {
        val c = b[i]
        if (isSpace(c)) {
            i++
        } else if (c == '/' && at(i + 1) == '>') {
            i += 2
            return
        } else if (c == '>') {
            i++
            jsxChildren(spec)
            return
        } else if (c == '{') {
            i++
            code(spec, CState(), '}')
            if (i < end) i++
        } else if (isIdentStart(c)) {
            val start = i
            while (i < end && (isIdent(b[i]) || b[i] == '-' || b[i] == ':')) i++
            emit(HighlightKind.ATTRIBUTE, start, i)
        } else if (c == '"' || c == '\'') {
            val start = i
            i++
            scanString(c, escapes = false, newlineEnds = false)
            emit(HighlightKind.STRING, start, i)
        } else {
            i++
        }
    }
}

/** Whether the `<` at `i` opens a JSX element rather than a type parameter list (`<T,>`, `<T extends U>`). */
private fun Lexer.opensJSX(): Boolean {
    if (at(i + 1) == '>') return true
    if (!isIdentStart(at(i + 1))) return false
    var k = i + 1
    while (k < end && (isIdent(b[k]) || b[k] == '.' || b[k] == '-' || b[k] == ':')) k++
    val next = at(k)
    if (!(isSpace(next) || next == '>' || next == '/')) return false
    while (k < end && isSpace(b[k])) k++
    return !matches("extends ", k)
}

private fun Lexer.jsxName() {
    val start = i
    while (i < end && (isIdent(b[i]) || b[i] == '.' || b[i] == '-' || b[i] == ':')) i++
    emit(if (isUpper(at(start))) HighlightKind.TYPE else HighlightKind.KEYWORD, start, i)
}

private fun Lexer.jsxChildren(spec: CSpec) {
    while (i < end) {
        val c = b[i]
        if (c == '<' && at(i + 1) == '/') {
            i += 2
            jsxName()
            while (i < end && b[i] != '>') i++
            if (i < end) i++
            return
        } else if (c == '<' && (isIdentStart(at(i + 1)) || at(i + 1) == '>')) {
            jsxElement(spec)
        } else if (c == '{') {
            i++
            code(spec, CState(), '}')
            if (i < end) i++
        } else {
            i++
        }
    }
}
