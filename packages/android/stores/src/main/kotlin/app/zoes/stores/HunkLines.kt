package app.zoes.stores

object HunkLines {
    data class Line(val number: Int?, val text: String)

    /** Removed lines have no place on the new side and added ones none on the old; without `line` none is numbered. */
    fun numbered(lines: List<String>, endingAt: Int?, left: Boolean): List<Line> {
        var next = endingAt
        return lines.asReversed().map { text ->
            val onSide = !text.startsWith(if (left) "+" else "-")
            Line(next.takeIf { onSide }, text).also { if (onSide) next = next?.minus(1) }
        }.asReversed()
    }
}
