package app.zoes.chat

/**
 * How much of a streaming message shows. What arrives is let out at an even pace, so a whole paragraph landing at once
 * still reads as being written. Lengths are chars; times are ms on one clock.
 */
data class Reveal(private val from: Int, private val to: Int, private val start: Long, private val tookMs: Int) {
    /** The message is now `len` long: let out what's new from wherever the reveal is. */
    fun arrive(len: Int, now: Long): Reveal {
        if (len < to) return shown(len, now)
        if (len == to) return this
        val at = at(now)
        return Reveal(at, len, now, ((len - at) * 1000 / PACE).coerceIn(QUICKEST_MS, SLOWEST_MS))
    }

    /** Whether any of the message before `end` is still to show: a block ending before the reveal began is whole. */
    fun reaches(end: Int): Boolean = from < end

    /** Whether the newest words land past `end`, so nothing up to it still fades in. */
    fun past(end: Int, now: Long): Boolean = at(now) > end

    private fun at(now: Long): Int {
        if (tookMs == 0) return to
        val t = ((now - start).toDouble() / tookMs).coerceIn(0.0, 1.0)
        return from + ((to - from) * t).toInt()
    }

    /**
     * How much of `text` shows at `now`, in whole words: a word shows once the reveal reaches it. `text` may be a block of
     * the message starting at `offset`; the cut is then into the block.
     */
    fun cut(text: String, now: Long, offset: Int = 0): Int {
        val at = (at(now) - offset).coerceIn(0, text.length)
        if (at == 0) return 0
        return (at until text.length).firstOrNull { text[it].isWhitespace() } ?: text.length
    }

    /** How fast it lets text out, in chars a second, and how long since the last of it showed; null once shown whole. */
    fun pace(now: Long): Pace? =
        if (tookMs == 0 || to <= from) null else Pace((to - from) * 1000f / tookMs, (now - start - tookMs).coerceAtLeast(0))

    data class Pace(val rate: Float, val sinceMs: Long)

    /** Whether it's still letting text out, or fading in the last of it. */
    fun moving(now: Long): Boolean = now < start + tookMs + FADE_MS

    companion object {
        /** Chars a reply lets out each second, until a big chunk needs it faster. */
        private const val PACE = 320

        /** The fastest a whole chunk shows. */
        private const val QUICKEST_MS = 300

        /** The slowest. */
        private const val SLOWEST_MS = 1400

        /** How long a word takes to fade in once it shows. */
        const val FADE_MS = 240

        /** A message `len` long, all of it showing. */
        fun shown(len: Int, now: Long) = Reveal(len, len, now, 0)
    }
}

/** The lengths of the latest messages, for `streamIn` to tell what grew. */
fun textLengths(t: Transcript): Map<String, Int> = latestTexts(t).associate { it.id to it.text.length }

/**
 * Starts or extends a reveal for each latest message longer than it was `before`, and forgets finished ones. One that comes
 * in ahead of a message already held is from an older page, not new.
 */
fun streamIn(reveals: Map<String, Reveal>, before: Map<String, Int>, t: Transcript, now: Long): Map<String, Reveal> {
    val out = reveals.filterValues { it.moving(now) }.toMutableMap()
    val texts = latestTexts(t)
    val held = texts.indexOfLast { it.id in before }
    texts.forEachIndexed { ix, m ->
        val was = before[m.id] ?: if (ix < held) return@forEachIndexed else 0
        if (m.text.length > was) out[m.id] = (out[m.id] ?: Reveal.shown(was, now)).arrive(m.text.length, now)
    }
    return out
}

/** The messages of the last two turns, where new text lands. */
private fun latestTexts(t: Transcript): List<Message> = t.turns.takeLast(2).flatMap { it.blocks }.mapNotNull {
    when (it) {
        is Block.Text -> it.message
        is Block.Plan -> it.message
        else -> null
    }
}

/** Once offered, the jump button stays until the end is within 2, else it would go halfway through a scroll down. */
fun jumpVisibility(wasShown: Boolean, distance: Float): Boolean = distance > (if (wasShown) 2 else 320)

/**
 * A sent prompt held at the chat's top while its reply grows under it, by room padded under the list's end: the list keeps
 * to its end as ever.
 */
object PromptHold {
    /** The held prompt's row: the last sent but for the `steers` sent into its turn since, whose rows land under it. */
    fun row(rows: List<Row>, steers: Int): Int? =
        rows.indices.reversed().filter { rows[it] is Row.Prompt || rows[it] is Row.Pending }.getOrNull(steers)

    /** The room that holds the prompt at the top of a chat `viewport` tall when it and what follows are `below` tall; 0 once they fill it. */
    fun room(viewport: Float, below: Float): Float = (viewport - below).coerceAtLeast(0f)
}

/**
 * How a held prompt comes in: the list is already where it lands, the prompt alone slides up from 30% of the chat lower
 * and fades in, and the rest of its turn waits for it, then fades up.
 */
object PromptEntrance {
    const val RISE_MS = 560
    const val FADE_MS = 480
    const val REVEAL_MS = 320

    /** How far below its place the prompt starts, as a share of the chat's height. */
    const val DROP = 0.3f

    /** How far below its place the rest of the turn starts, in dp. */
    const val REVEAL_DROP = 10

    const val DURATION_MS = RISE_MS + REVEAL_MS

    /** How far along the prompt's slide is `t` ms in, 0 to 1. */
    fun slide(t: Long): Float = progress(t, RISE_MS)

    fun fade(t: Long): Float = progress(t, FADE_MS)

    /** The rest of the turn, 0 until the prompt has landed. */
    fun rest(t: Long): Float = progress(t - RISE_MS, REVEAL_MS)

    private fun progress(t: Long, over: Int): Float = (t.toFloat() / over).coerceIn(0f, 1f)
}
