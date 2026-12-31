package app.zoes.chat

import app.zoes.wire.AgentTimeline
import app.zoes.wire.TimelineItem

/**
 * What a chat holds of its agent's timeline, oldest first by seq. Start a new one once the agent's `resets` moves; its
 * `epoch` moves on every prompt and drops nothing.
 */
data class Held(
    val items: List<TimelineItem> = emptyList(),
    val hasOlder: Boolean = false,
    /** The first page came. */
    val loaded: Boolean = false,
) {
    /**
     * Takes a page of the timeline: the latest, or with [older], the one before what's held. A latest page that starts
     * past [after], the newest seq held when it was asked for, with more before it, leaves a gap: what's held before it
     * goes and the page is taken as the first, so items that aren't adjacent never show as if they were.
     */
    fun page(timeline: AgentTimeline, older: Boolean, after: Int? = null): Held {
        val first = timeline.items.firstOrNull()?.seq
        val gap = !older && timeline.hasOlder && after != null && first != null && after < first
        val kept = if (gap) items.filter { it.seq >= first } else items
        val more = if (older || gap || !loaded) timeline.hasOlder else hasOlder
        return Held(upsert(kept, timeline.items), more, loaded = true)
    }

    fun stream(item: TimelineItem): Held {
        val next = upsert(items, listOf(item))
        return if (next === items) this else copy(items = next)
    }
}

private fun upsert(held: List<TimelineItem>, new: List<TimelineItem>): List<TimelineItem> {
    val out = ArrayList(held)
    val index = HashMap<String, Int>()
    held.forEachIndexed { i, item -> index[item.id] = i }
    var changed = false
    var sorted = true
    for (item in new) {
        val at = index[item.id]
        if (at == null) {
            if (out.isNotEmpty() && out.last().seq > item.seq) sorted = false
            index[item.id] = out.size
            out.add(item)
        } else {
            if (out[at] == item) continue
            if (out[at].seq != item.seq) sorted = false
            out[at] = item
        }
        changed = true
    }
    if (!sorted) out.sortBy { it.seq }
    return if (changed) out else held
}

/** Half open. Not an [IntRange], whose empty ranges are all equal. */
data class Span(val start: Int, val end: Int)

/** How the rows moved: those in [remeasure] hold their ids but show something new, and the [replace] span's rows gave way to [count] others. */
data class Change(val remeasure: Span, val replace: Span, val count: Int)

/** One agent's chat as the view shows it; rebuilt only when the agent's items change. */
class Session {
    var transcript = Transcript()
        private set
    var rows: List<Row> = emptyList()
        private set
    var ids: List<String> = emptyList()
        private set
    private val fold = Fold()
    private var pending = 0
    private var sending = false

    /**
     * Refolds what changed in [items], with a row per send in [pending], and returns how the rows moved, if they did.
     * [sending] is whether one is still on its way.
     */
    fun update(items: List<TimelineItem>, pending: Int = 0, sending: Boolean = false): Change? {
        val turns = transcript.turns.size
        val (next, replaced) = fold.refold(items, transcript)
        transcript = next
        this.pending = pending
        this.sending = sending
        return resplice(turns - replaced.size, replaced)
    }

    private fun resplice(from: Int, old: List<Turn>): Change? {
        var lo = 0
        var hi = rows.size
        while (lo < hi) {
            val mid = (lo + hi) / 2
            val turn = rows[mid].turn
            if (turn != null && turn < from) lo = mid + 1 else hi = mid
        }
        val keep = lo
        val oldRows = rows.drop(keep)
        val next = ArrayList(rows.subList(0, keep))
        rowsFrom(next, transcript, from, pending, sending)
        val newRows = next.subList(keep, next.size)
        val newIds = newRows.map { it.id(transcript) }
        val (range, count) = splice(ids.drop(keep), newIds)
        // Ids hold while a row's content changes (a tool finishing, text streaming in): the list measures those rows
        // afresh where they are, keeping their height until then, rather than replacing them.
        val first = (0 until range.start).firstOrNull { oldRows[it] != newRows[it] || !sameContent(old, from, transcript, newRows[it]) }
            ?: range.start
        rows = next
        ids = ids.take(keep) + newIds
        if (first >= range.end && count == 0) return null
        return Change(Span(keep + first, keep + range.start), Span(keep + range.start, keep + range.end), count)
    }
}

internal fun sameContent(old: List<Turn>, from: Int, new: Transcript, row: Row): Boolean {
    val turn = row.turn ?: return true
    if (turn - from !in old.indices || turn >= new.turns.size) return false
    val a = old[turn - from]
    val b = new.turns[turn]
    return when (row) {
        is Row.Prompt -> a.prompt == b.prompt
        is Row.Text -> text(a, row.block).slice(row.range) == text(b, row.block).slice(row.range)
        is Row.Phase -> slice(a.blocks, row.blocks) == slice(b.blocks, row.blocks)
        is Row.Tasks -> a.blocks.getOrNull(row.block) == b.blocks.getOrNull(row.block)
        is Row.Question -> a.blocks.getOrNull(row.block) == b.blocks.getOrNull(row.block)
        is Row.Page -> a.blocks.getOrNull(row.block) == b.blocks.getOrNull(row.block)
        is Row.Compacted -> a.blocks.getOrNull(row.block) == b.blocks.getOrNull(row.block)
        is Row.Note -> a.blocks.getOrNull(row.block) == b.blocks.getOrNull(row.block)
        is Row.Fold, is Row.Notice -> true
        is Row.End -> a.end == b.end
        is Row.Live, Row.Working, is Row.Pending -> true
    }
}

private fun slice(a: List<Block>, r: IntRange): List<Block>? = if (r.last < a.size) a.slice(r) else null

internal fun text(turn: Turn, block: Int): String = when (val b = turn.blocks.getOrNull(block)) {
    is Block.Text -> b.message.text
    is Block.Plan -> b.message.text
    else -> ""
}
