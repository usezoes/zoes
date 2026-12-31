package app.zoes.chat

/** What a prompt's text marks out: the commands and skills it names and the files it mentions. */
data class Marks(val commands: List<IntRange>, val mentions: List<IntRange>)

/** An MCP server's tag, which names no file. */
private const val MCP_TAG = "@mcp/"

/**
 * Each `/skill` and `@path` in `text`, at its start or after whitespace. A skill's name starts with a letter and may end in
 * punctuation, as `/review,`, but not run on into a path, as `/usr/bin` or `/notes.md`.
 */
fun marks(text: String): Marks {
    val commands = ArrayList<IntRange>()
    val mentions = ArrayList<IntRange>()
    fun past(from: Int, part: (Char) -> Boolean): Int = (from until text.length).firstOrNull { !part(text[it]) } ?: text.length
    var i = 0
    var afterSpace = true
    while (i < text.length) {
        val at = i++
        val c = text[at]
        if (afterSpace && c == '@') {
            i = past(at + 1) { it.isLetterOrDigit() || it in "_./-" }
            if (i > at + 1 && !text.startsWith(MCP_TAG, at)) mentions.add(at until i)
        } else if (afterSpace && c == '/' && text.getOrNull(at + 1)?.isLetter() == true) {
            val name = past(at + 1) { it.isLetterOrDigit() || it in "_-:" }
            val end = at + 1 + text.substring(at + 1, name).trimEnd(':').length
            i = past(name) { !it.isWhitespace() }
            if (text.substring(end, i).none { it.isLetterOrDigit() || it == '/' }) commands.add(at until end)
        }
        afterSpace = text[i - 1].isWhitespace()
    }
    return Marks(commands, mentions)
}

/** What a mention shows: its file's name, or a folder's name and `/`. */
fun mentionName(path: String): String = path.substring(path.removeSuffix("/").lastIndexOf('/') + 1)
