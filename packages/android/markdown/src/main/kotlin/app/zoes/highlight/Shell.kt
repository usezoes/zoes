package app.zoes.highlight

internal enum class ShellFlavor { BASH, DOCKERFILE, MAKEFILE }

private val shellKeywords = Words("if then else elif fi for while until do done case esac in function select time coproc return exit local export declare readonly typeset unset shift source alias break continue eval exec trap")

/** Keywords after which the next word starts a command. */
private val shellCommandKeywords = Words("if then else elif do while until time ! exec eval")
private val dockerInstructions = Words("FROM RUN CMD LABEL MAINTAINER EXPOSE ENV ADD COPY ENTRYPOINT VOLUME USER WORKDIR ARG ONBUILD STOPSIGNAL HEALTHCHECK SHELL AS")
private val dockerShellInstructions = Words("RUN CMD ENTRYPOINT SHELL")
private val makeDirectives = Words("include -include sinclude ifeq ifneq ifdef ifndef else endif define endef export unexport override vpath")

private class Heredoc(val delimiter: String, val dash: Boolean)

private class ShellState {
    var command = true
    var lineStart = true
    var lastKeyword: String? = null
    val heredocs = ArrayList<Heredoc>()
}

internal fun Lexer.shell(flavor: ShellFlavor) {
    shellCode(flavor, ShellState(), '\u0000')
}

/** Lexes shell until `close` (left unconsumed) or the end. */
private fun Lexer.shellCode(flavor: ShellFlavor, s: ShellState, close: Char) {
    var depth = 0
    while (i < end) {
        val c = b[i]
        if (s.lineStart) {
            s.lineStart = false
            if (lineStart(flavor, s)) continue
        }
        val start = i
        when {
            c == '\n' -> {
                i++
                if (s.heredocs.isNotEmpty()) heredocBodies(s)
                s.command = true
                s.lineStart = true
            }
            c == ' ' || c == '\t' || c == '\r' -> i++
            c == '\\' -> {
                // The escaped character may be a surrogate pair; a word mustn't start inside it.
                i++
                if (i < end) skipScalar()
            }
            c == '#' && (start == 0 || isSpace(at(start - 1)) || at(start - 1) in ";|&(") -> {
                skipLine()
                comment(start, i)
            }
            c == '\'' -> {
                i++
                scanString(c, escapes = false, newlineEnds = false)
                emit(HighlightKind.STRING, start, i)
                // A value being assigned leaves the command still to come.
                if (at(start - 1) != '=') s.command = false
            }
            c == '"' -> {
                doubleQuoted(flavor)
                if (at(start - 1) != '=') s.command = false
            }
            c == '$' -> {
                expansion(flavor)
                if (at(start - 1) != '=') s.command = false
            }
            c == '`' -> {
                i++
                shellCode(flavor, ShellState(), '`')
                if (i < end) i++
                s.command = false
            }
            c == '<' && at(i + 1) == '<' && at(i + 2) != '<' -> heredocOperator(s)
            c == ';' || c == '|' || c == '&' || c == '(' || c == '{' -> {
                if (c == close && depth == 0) return
                if (c == '(' && close == ')') depth++
                i++
                s.command = true
            }
            c == ')' || c == '}' -> {
                if (c == close && depth == 0) return
                if (c == ')' && close == ')') depth--
                i++
                s.command = c == ')'
            }
            c == '<' || c == '>' || c == '!' -> i++
            else -> {
                if (c == close && depth == 0) return
                shellWord(flavor, s)
            }
        }
    }
}

/** A line's opening in Dockerfiles and Makefiles, and a console prompt; true when it took something. */
private fun Lexer.lineStart(flavor: ShellFlavor, s: ShellState): Boolean {
    when (flavor) {
        ShellFlavor.BASH -> {
            if (b[i] == '$' && at(i + 1) == ' ') {
                i += 2
                s.command = true
                return true
            }
            return false
        }
        ShellFlavor.DOCKERFILE -> {
            var k = i
            while (k < end && (b[k] == ' ' || b[k] == '\t')) k++
            val start = k
            while (k < end && isLetter(b[k])) k++
            if (!(k > start && dockerInstructions.contains(b, start, k))) return false
            emit(HighlightKind.KEYWORD, start, k)
            i = k
            s.command = dockerShellInstructions.contains(b, start, k)
            return true
        }
        ShellFlavor.MAKEFILE -> {
            if (b[i] == '\t') {
                // A recipe line: a command, perhaps quieted with `@` or let fail with `-`.
                i++
                while (i < end && (b[i] == '@' || b[i] == '-' || b[i] == '+')) i++
                s.command = true
                return true
            }
            var k = i
            while (k < end && b[k] == ' ') k++
            val start = k
            while (k < end && !isSpace(b[k]) && b[k] !in ":=#?+$") k++
            if (k <= start) return false
            if (makeDirectives.contains(b, start, k)) {
                emit(HighlightKind.KEYWORD, start, k)
                i = k
                s.command = false
                return true
            }
            var e = k
            while (e < end && (b[e] == ' ' || b[e] == '\t')) e++
            if (at(e) == '=' || (at(e) in "?+!" && at(e + 1) == '=')) {
                emit(HighlightKind.PROPERTY, start, k)
                i = k
                s.command = false
                return true
            }
            if (at(e) == ':') {
                if (at(e + 1) == '=' || (at(e + 1) == ':' && at(e + 2) == '=')) {
                    emit(HighlightKind.PROPERTY, start, k)
                } else {
                    // Targets: every word up to the colon.
                    var t = start
                    while (t < e) {
                        val w = t
                        while (t < e && !isSpace(b[t])) t++
                        emit(if (b[w] == '.') HighlightKind.KEYWORD else HighlightKind.FUNCTION, w, t)
                        while (t < e && isSpace(b[t])) t++
                    }
                }
                i = e
                s.command = false
                return true
            }
            return false
        }
    }
}

private fun Lexer.shellWord(flavor: ShellFlavor, s: ShellState) {
    val start = i
    while (i < end && !isSpace(b[i]) && b[i] !in ";|&()<>\"'`$" && !(b[i] == '}' && i > start)) i++
    if (i == start) i++
    // `NAME=value` sets a variable and leaves the command still to come.
    if (s.command) {
        var eq = start
        while (eq < i && b[eq] != '=') eq++
        if (eq < i && eq > start && isIdentStart(b[start]) && (start until eq).all { isIdent(b[it]) && b[it] != '$' }) {
            emit(HighlightKind.PROPERTY, start, eq)
            return
        }
    }
    val word = b.substring(start, i)
    // `in` is a keyword only where `for`, `case` or `select` expect it.
    val expectedIn = word == "in" && (s.lastKeyword == "for" || s.lastKeyword == "case" || s.lastKeyword == "select")
    if (shellKeywords.contains(b, start, i) && (s.command || expectedIn)) {
        emit(HighlightKind.KEYWORD, start, i)
        s.lastKeyword = word
        s.command = shellCommandKeywords.contains(b, start, i)
        return
    }
    if (flavor == ShellFlavor.DOCKERFILE && word == "AS") {
        emit(HighlightKind.KEYWORD, start, i)
        return
    }
    // `[ … ]` and `[[ … ]]` test; they name no command.
    if (word == "[" || word == "[[") {
        s.command = false
        return
    }
    if (s.command) {
        emit(HighlightKind.FUNCTION, start, i)
        s.command = false
        return
    }
    if (word.all(::isDigit)) emit(HighlightKind.NUMBER, start, i)
}

/** `$name`, `$1`, `${…}` as variables, `$(…)` and `` `…` `` as commands, `$'…'` as a string. */
private fun Lexer.expansion(flavor: ShellFlavor) {
    val start = i
    val next = at(i + 1)
    if (next == '\'') {
        i += 2
        scanString(next, escapes = true, newlineEnds = false)
        emit(HighlightKind.STRING, start, i)
    } else if (next == '(' && flavor != ShellFlavor.MAKEFILE) {
        i += 2
        shellCode(flavor, ShellState(), ')')
        if (i < end) i++
    } else if (next == '{' || next == '(') {
        val close = if (next == '{') '}' else ')'
        i += 2
        var depth = 0
        while (i < end) {
            if (b[i] == next) {
                depth++
            } else if (b[i] == close) {
                if (depth == 0) break
                depth--
            }
            i++
        }
        if (i < end) i++
        emit(HighlightKind.PROPERTY, start, i)
    } else if (isIdentStart(next)) {
        i++
        while (i < end && isIdent(b[i]) && b[i] != '$') i++
        emit(HighlightKind.PROPERTY, start, i)
    } else if (isDigit(next) || next in "?#@*!-$<^%+|") {
        i += 2
        emit(HighlightKind.PROPERTY, start, i)
    } else {
        i++
    }
}

private fun Lexer.doubleQuoted(flavor: ShellFlavor) {
    var from = i
    i++
    while (i < end) {
        val c = b[i]
        if (c == '"') {
            i++
            break
        }
        if (c == '\\') {
            i += 2
            continue
        }
        if (c == '$' && (isIdentStart(at(i + 1)) || at(i + 1) in "{(?#@*!0123456789")) {
            emit(HighlightKind.STRING, from, i)
            expansion(flavor)
            from = i
            continue
        }
        if (c == '`') {
            emit(HighlightKind.STRING, from, i)
            i++
            shellCode(flavor, ShellState(), '`')
            if (i < end) i++
            from = i
            continue
        }
        i++
    }
    emit(HighlightKind.STRING, from, minOf(i, end))
}

/** `<<EOF`, `<<-EOF`, `<<'EOF'`: the delimiter as a string, and its body to read from the next line. */
private fun Lexer.heredocOperator(s: ShellState) {
    i += 2
    val dash = at(i) == '-'
    if (dash) i++
    while (i < end && b[i] == ' ') i++
    val start = i
    val quote = if (at(i) == '\'' || at(i) == '"') at(i) else '\u0000'
    if (quote != '\u0000') i++
    val word = i
    while (i < end && (isIdent(b[i]) || b[i] == '-' || b[i] == '.')) i++
    val delimiter = b.substring(word, i)
    if (quote != '\u0000' && at(i) == quote) i++
    emit(HighlightKind.STRING, start, i)
    if (delimiter.isNotEmpty()) s.heredocs.add(Heredoc(delimiter, dash))
}

/** The bodies of the heredocs opened on the line just ended, each through its delimiter line. */
private fun Lexer.heredocBodies(s: ShellState) {
    for (doc in s.heredocs) {
        val start = i
        while (i < end) {
            val line = i
            while (i < end && b[i] != '\n') i++
            var k = line
            if (doc.dash) while (k < i && b[k] == '\t') k++
            var e = i
            while (e > k && (b[e - 1] == '\r' || b[e - 1] == ' ')) e--
            if (e - k == doc.delimiter.length && b.startsWith(doc.delimiter, k)) break
            if (i < end) i++
        }
        emit(HighlightKind.STRING, start, i)
        if (i < end) i++
    }
    s.heredocs.clear()
}
