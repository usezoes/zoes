package app.zoes.chat

/**
 * Where each top-level markdown block of `text` is, never splitting a fenced code block. Blank lines end a block unless
 * a list carries on past them.
 */
fun markdownBlocks(text: String): List<IntRange> {
    val blocks = ArrayList<IntRange>()
    var current: IntRange? = null
    var fence: Pair<Char, Int>? = null
    var list = false
    var afterBlank = false
    var start = 0
    while (start < text.length) {
        val next = text.indexOf('\n', start).let { if (it < 0) text.length else it }
        var end = next
        while (end > start && text[end - 1] == '\r') end--
        val line = text.substring(start, end)
        val range = start until end
        start = next + 1
        val opened = fence
        if (opened != null) {
            val block = current!!.first..range.last
            current = block
            if (closesFence(line, opened)) {
                fence = null
                blocks.add(block)
                current = null
            }
            continue
        }
        if (line.isBlank()) {
            afterBlank = true
            continue
        }
        val item = isListItem(line)
        val indented = line.startsWith("  ") || line.startsWith("\t")
        fence = opensFence(line)
        val heading = isHeading(line)
        val continues = !afterBlank || (list && (item || indented))
        val block = current
        if (block != null && continues && fence == null && !heading) {
            current = block.first..range.last
            list = list || item
        } else {
            block?.let(blocks::add)
            current = range
            list = item
        }
        if (heading) {
            blocks.add(current)
            current = null
        }
        afterBlank = false
    }
    current?.let(blocks::add)
    return blocks
}

/** `line` past its indent of up to three spaces; null when it's indented further. */
private fun unindented(line: String): String? = line.trimStart(' ').takeIf { line.length - it.length <= 3 }

private fun opensFence(line: String): Pair<Char, Int>? {
    val rest = unindented(line) ?: return null
    val ch = rest.firstOrNull()?.takeIf { it == '`' || it == '~' } ?: return null
    val len = rest.takeWhile { it == ch }.length
    return if (len < 3 || (ch == '`' && ch in rest.drop(len))) null else ch to len
}

private fun closesFence(line: String, fence: Pair<Char, Int>): Boolean {
    val rest = unindented(line) ?: return false
    val run = rest.takeWhile { it == fence.first }.length
    return run >= fence.second && rest.drop(run).isBlank()
}

private fun isHeading(line: String): Boolean {
    val rest = unindented(line) ?: return false
    val hashes = rest.takeWhile { it == '#' }.length
    return hashes in 1..6 && endsMarker(rest, hashes)
}

private fun isListItem(line: String): Boolean {
    val rest = line.trimStart()
    val digits = rest.takeWhile { it in '0'..'9' }.length
    val marker = when {
        digits == 0 && rest.firstOrNull() in setOf('-', '*', '+') -> 1
        digits in 1..9 && rest.getOrNull(digits) in setOf('.', ')') -> digits + 1
        else -> return false
    }
    return endsMarker(rest, marker)
}

private fun endsMarker(rest: String, at: Int) = rest.getOrNull(at).let { it == null || it == ' ' || it == '\t' }
