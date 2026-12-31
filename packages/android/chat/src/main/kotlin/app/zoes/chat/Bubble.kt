package app.zoes.chat

/** The user's prompt as its bubble shows it. */
object Bubble {
    const val COLLAPSED_LINES = 5
    const val LINE_HEIGHT = 24
    const val NOT_DELIVERED = "Not delivered — tap to retry"

    sealed interface Kind {
        data object Plain : Kind

        /** A `/command` or `/skill`, as a chip. */
        data object Command : Kind

        /** An `@path`, as a chip of its name. */
        data class Mention(val path: String) : Kind

        data class Link(val url: String) : Kind

        /** `code` between backticks, shown without them. */
        data object Code : Kind
    }

    /** A run of a prompt's text, and how it shows. */
    data class Segment(val text: String, val kind: Kind = Kind.Plain)

    /** A stretch of the raw text and how it shows; never `Plain`. */
    data class Mark(val range: IntRange, val kind: Kind)

    /** A paragraph, or a quote. */
    data class Block(val quote: Boolean, val segments: List<Segment>)

    /** A quote line's `> `. */
    private const val QUOTE = "> "

    /** The chips, links and code in `text`, in order and apart. A chip or code wins over a link it holds, and code over a chip. */
    fun spans(text: String): List<Mark> {
        val out = codeRanges(text).mapTo(ArrayList()) { Mark(it, Kind.Code) }
        fun add(range: IntRange, kind: Kind) {
            if (out.none { it.range.first <= range.last && range.first <= it.range.last }) out.add(Mark(range, kind))
        }
        val marks = marks(text)
        marks.commands.forEach { add(it, Kind.Command) }
        marks.mentions.forEach { add(it, Kind.Mention(text.substring(it).drop(1))) }
        links(text).forEach { (range, url) -> add(range, Kind.Link(url)) }
        return out.sortedBy { it.range.first }
    }

    /** `text` as paragraphs and quotes, the lines of each kept together. */
    fun blocks(text: String): List<Block> {
        if (text.isEmpty()) return emptyList()
        val spans = spans(text)
        val out = ArrayList<Block>()
        val run = ArrayList<IntRange>()
        var quote = false
        fun flush() {
            if (quote) {
                val parts = run.flatMapIndexed { i, line ->
                    val said = segments(text, spans, line.first + QUOTE.length..line.last)
                    if (i > 0) listOf(Segment("\n")) + said else said
                }
                out.add(Block(true, joined(parts)))
            } else {
                // A blank line beside a quote is the gap between blocks, not a line of its own.
                val from = run.firstOrNull { !it.isEmpty() }
                val to = run.lastOrNull { !it.isEmpty() }
                if (from != null && to != null) out.add(Block(false, segments(text, spans, from.first..to.last)))
            }
            run.clear()
        }
        var start = 0
        for (line in text.split('\n')) {
            val quoted = line.startsWith(QUOTE)
            if (run.isNotEmpty() && quoted != quote) flush()
            quote = quoted
            run.add(start until start + line.length)
            start += line.length + 1
        }
        flush()
        return out
    }

    fun segments(text: String): List<Segment> = segments(text, spans(text), text.indices)

    private fun segments(text: String, spans: List<Mark>, within: IntRange): List<Segment> {
        val out = ArrayList<Segment>()
        var at = within.first
        for ((range, kind) in spans) {
            if (range.first < within.first || range.last > within.last) continue
            if (range.first > at) out.add(Segment(text.substring(at, range.first)))
            val said = text.substring(range)
            out.add(
                when (kind) {
                    is Kind.Mention -> Segment(mentionName(kind.path), kind)
                    Kind.Code -> Segment(said.drop(1).dropLast(1), kind)
                    else -> Segment(said, kind)
                },
            )
            at = range.last + 1
        }
        if (at <= within.last) out.add(Segment(text.substring(at..within.last)))
        return out
    }

    private fun joined(segments: List<Segment>): List<Segment> = segments.fold(ArrayList()) { out, s ->
        val last = out.lastOrNull()
        if (s.kind == Kind.Plain && last?.kind == Kind.Plain) out[out.lastIndex] = Segment(last.text + s.text) else out.add(s)
        out
    }

    private val code = Regex("`[^`\n]+`")

    /** Each `` `code` `` on one line, backticks included. */
    private fun codeRanges(text: String): List<IntRange> = code.findAll(text).map { it.range }.toList()

    /** A bare `parser.rs` or `notes.md` passes for a host, as does an email, so a link is one with a scheme, a `www.`, or a path after its host. */
    private val link = Regex(
        "(?<![\\w@/.:-])(?:https?://[^\\s<>\"`]+|www\\.[^\\s<>\"`/]+\\.[^\\s<>\"`]+|(?:[a-z0-9-]+\\.)+[a-z]{2,}(?::\\d+)?/[^\\s<>\"`]*)",
        RegexOption.IGNORE_CASE,
    )

    private fun links(text: String): List<Pair<IntRange, String>> = link.findAll(text).map { found ->
        var said = found.value.trimEnd(*".,;:!?'*_".toCharArray())
        if (said.endsWith(')') && '(' !in said) said = said.dropLast(1)
        val url = if (said.startsWith("http", ignoreCase = true)) said else "https://$said"
        found.range.first until found.range.first + said.length to url
    }.toList()

    /** Growing or shrinking by `delta` dp takes longer the further it goes, up to 850 ms. */
    fun tweenMs(delta: Float): Int = minOf(220 + delta * 0.32f, 850f).toInt()

    /** Under the last prompt the agent hasn't taken: when it will. */
    fun waiting(who: String, count: Int): String =
        if (count > 1) "$who reads these $count after its current step" else "$who reads this after its current step"
}
