package app.zoes.stores

import app.zoes.wire.TimelineBody
import app.zoes.wire.TimelineItem

/** A prompt on its way: shown under the transcript until the machine's timeline holds it. */
data class Outgoing(
    val key: Int,
    val text: String,
    val sentAt: Long,
    /** The newest seq held when it was sent; only a later item can be it. Null when newer ones may not have come yet: then its time tells. */
    val afterSeq: Int?,
    /** The machine took it; its item hasn't come yet. */
    val acked: Boolean = false,
    /** Why it didn't go; it stays, to be sent again or dropped. */
    val failure: String? = null,
    /** It went into a turn underway, which a stop can end before the agent reads it. */
    val steered: Boolean = false,
) {
    val sending get() = !acked && failure == null
}

/** A prompt the machine took must reach the timeline within this long of the agent being free, or it reads as not delivered. */
private const val GRACE_MS = 120_000L

/** How far the machine's clock may run behind the phone's. */
private const val SKEW_MS = 10_000L

/** How long `sent` still has to reach the timeline, at least; nothing or less once it reads as not delivered. An agent may hold it until its turn ends, last at `idleSince`. */
fun graceLeft(sent: Outgoing, idleSince: Long, onTurn: Boolean, now: Long): Long = if (onTurn) GRACE_MS else maxOf(sent.sentAt, idleSince) + GRACE_MS - now

/**
 * Drops the sends `item` is the echo of: the user's own prompt, come after they were sent. An agent tidies a
 * prompt's spaces, takes prompts sent into one turn as one, joined by newlines, and runs text left in its input on into
 * the one after it. A send that failed is dropped too: its reply was lost with the link, but the echo says the machine took it.
 */
fun settle(outgoing: List<Outgoing>, item: TimelineItem): List<Outgoing> {
    val body = item.body as? TimelineBody.User ?: return outgoing
    if (item.origin != null) return outgoing
    val echo = tidy(body.text)
    val later = outgoing.filter { if (it.afterSeq != null) item.seq > it.afterSeq else item.ts >= it.sentAt - SKEW_MS }
    var ending = emptyList<Outgoing>()
    for (last in later.indices) {
        var rest = echo
        val made = ArrayList<Outgoing>()
        for (send in later.subList(0, last + 1).asReversed()) {
            val text = tidy(send.text)
            if (!rest.endsWith(text)) {
                // A send that failed may never have reached the agent, so the prompts around it join without it.
                if (send.failure != null && made.isNotEmpty()) continue
                break
            }
            rest = rest.dropLast(text.length).trimEnd()
            made += send
        }
        if (rest.isEmpty()) return outgoing - made.toSet()
        if (ending.isEmpty()) ending = made
    }
    return outgoing - ending.toSet()
}

/** A slash command, which an agent may run without echoing a prompt; a prompt may start with a path instead. */
internal fun isCommand(text: String): Boolean {
    val name = text.removePrefix("/").takeWhile { !it.isWhitespace() }
    return text.startsWith("/") && name.isNotEmpty() && '/' !in name && '.' !in name
}

/** Claude echoes a shell command as `! cmd`. */
private fun tidy(text: String): String {
    val tidied = text.split(' ', '\n', '\r', '\t').filter { it.isNotEmpty() }.joinToString(" ")
    return if (tidied.startsWith("! ")) "!" + tidied.drop(2) else tidied
}
