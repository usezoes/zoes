package app.zoes.markdown

/**
 * Whether inline [code] names a folder, or null when it names no path at all: a path has no whitespace, no `://`, a
 * letter, and either a slash or a file name with an icon of its own.
 */
fun pathFolder(code: String): Boolean? {
    if (code.any(Char::isWhitespace) || "://" in code || code.none(Char::isLetter)) return null
    if ('/' !in code && !FileIcons.has(code)) return null
    return code.endsWith("/")
}
