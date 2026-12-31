package app.zoes.chat

/** A prompt folded onto one line, its line breaks read as spaces. */
fun promptLine(text: String): String = text.lines().map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" ")

/** `text`'s lines as Rust's `str::lines` reads them: split at `\n`, a trailing `\r` dropped, no empty last line. */
internal fun lines(text: String): List<String> {
    val out = text.split('\n')
    return (if (out.last().isEmpty()) out.dropLast(1) else out).map { it.removeSuffix("\r") }
}

/** A run of whitespace read as one space. */
internal fun oneLine(s: String): String = s.split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")

internal const val IMAGES_HEADING = "# Attached images\n\n"

/** A sent prompt's typed text and the image paths attached under it. */
fun splitImages(prompt: String): Pair<String, List<String>> {
    val under = prompt.lastIndexOf("\n\n$IMAGES_HEADING")
    val (end, block) = when {
        under >= 0 -> under to under + 2
        prompt.startsWith(IMAGES_HEADING) -> 0 to 0
        else -> return prompt to emptyList()
    }
    val paths = lines(prompt.substring(block + IMAGES_HEADING.length)).map { line ->
        if (!line.startsWith("- ")) return prompt to emptyList()
        line.drop(2)
    }
    return if (paths.isEmpty()) prompt to emptyList() else prompt.substring(0, end) to paths
}
