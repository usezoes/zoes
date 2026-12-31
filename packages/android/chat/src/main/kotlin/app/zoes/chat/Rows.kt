package app.zoes.chat

/** One list row; ids are stable across refreshes so the list keeps measured heights. */
sealed interface Row {
    val turn: Int?

    data class Prompt(override val turn: Int) : Row
    data class Fold(override val turn: Int) : Row
    data class Phase(override val turn: Int, val blocks: IntRange) : Row
    /** Sub-agents and commands that finished in the background, heading the turn the agent began itself to report on them. */
    data class Notice(override val turn: Int) : Row
    /** A notice block: why the agent went on, heading the turn it set going, or an error it went on after, in place. */
    data class Note(override val turn: Int, val block: Int) : Row
    data class Tasks(override val turn: Int, val block: Int) : Row
    /** One markdown block, `range` of the message, of a text or plan block. */
    data class Text(override val turn: Int, val block: Int, val range: IntRange) : Row
    /** An AskUserQuestion call: a marker that ends the phase before it. */
    data class Question(override val turn: Int, val block: Int) : Row
    /** A page `html_render` showed, drawn in the reply rather than folded into the work. */
    data class Page(override val turn: Int, val block: Int) : Row
    data class Compacted(override val turn: Int, val block: Int) : Row
    data class End(override val turn: Int) : Row
    /** What the agent is doing, under the reply it's at work on ([fold] holds its fold). Rebuilt with the trailer. */
    data class Live(val fold: Int) : Row {
        override val turn: Int? get() = null
    }
    data object Working : Row {
        override val turn: Int? get() = null
    }
    data class Pending(val index: Int) : Row {
        override val turn: Int? get() = null
    }

    fun id(t: Transcript): String = when (this) {
        is Prompt -> t.turns[turn].id
        is Notice -> "${t.turns[turn].id}#notice"
        is Fold -> "${t.turns[turn].id}#fold"
        is Phase -> "${t.turns[turn].id}#p${blocks.first}"
        is Text -> "${t.turns[turn].id}#$block.${range.first}"
        is Tasks -> "${t.turns[turn].id}#$block"
        is Question -> "${t.turns[turn].id}#$block"
        is Page -> "${t.turns[turn].id}#$block"
        is Compacted -> "${t.turns[turn].id}#$block"
        is Note -> "${t.turns[turn].id}#$block"
        is End -> "${t.turns[turn].id}#end"
        is Live -> "${t.turns[fold].id}#live"
        Working -> "working"
        is Pending -> "pending-$index"
    }
}

internal fun rowsFrom(rows: MutableList<Row>, t: Transcript, from: Int, pending: Int, sending: Boolean) {
    for (ix in from until t.turns.size) {
        val turn = t.turns[ix]
        if (turn.prompt != null) rows.add(Row.Prompt(ix))
        if (reported(t, ix).isNotEmpty()) rows.add(Row.Notice(ix))
        val lead = turn.blocks.takeWhile { it is Block.Notice }.size
        for (b in 0 until lead) rows.add(Row.Note(ix, b))
        // A turn stopped or failed before anything came has nothing to fold.
        val failedEmpty = turn.blocks.isEmpty() && turn.end is End.Failed
        if (foldsAt(t, ix) && !failedEmpty) rows.add(Row.Fold(ix))
        // Text after the turn's last step is the answer.
        val work = workEnd(turn)
        var phase: Int? = null
        fun flush(end: Int) {
            phase?.let { rows.add(Row.Phase(ix, it until end)) }
            phase = null
        }
        for (b in lead until work) {
            val block = turn.blocks[b]
            if (isWork(block)) {
                if (phase == null) phase = b
            } else if (block !is Block.Todos) {
                flush(b)
                plain(rows, ix, b, block)
            }
        }
        flush(work)
        val todos = turn.blocks.indexOfLast { it is Block.Todos }
        if (todos >= 0) rows.add(Row.Tasks(ix, todos))
        for (b in maxOf(work, lead) until turn.blocks.size) plain(rows, ix, b, turn.blocks[b])
        if (turn.end != null) rows.add(Row.End(ix))
    }
    for (i in 0 until pending) rows.add(Row.Pending(i))
    if (sending) rows.add(Row.Working)
    liveTail(t)?.let { rows.add(Row.Live(it)) }
}

private fun plain(rows: MutableList<Row>, turn: Int, b: Int, block: Block) {
    when (block) {
        is Block.Text -> markdownBlocks(block.message.text).mapTo(rows) { Row.Text(turn, b, it) }
        is Block.Plan -> markdownBlocks(block.message.text).mapTo(rows) { Row.Text(turn, b, it) }
        is Block.Tool -> {
            if (block.call.kind is ToolKind.Questions) rows.add(Row.Question(turn, b))
            if (shownPage(block.call)) rows.add(Row.Page(turn, b))
        }
        is Block.Compacted -> rows.add(Row.Compacted(turn, b))
        is Block.Notice -> rows.add(Row.Note(turn, b))
        is Block.Thinking, is Block.Todos -> {}
    }
}

/** A step of a phase: thinking, a tool call or a sub-agent, but not a question or a page shown, which stand apart. */
fun isWork(b: Block): Boolean = when (b) {
    is Block.Thinking -> true
    is Block.Tool -> b.call.kind !is ToolKind.Questions && !shownPage(b.call)
    else -> false
}

/**
 * Whether [c] showed a page, or wrote an HTML file, which the user will want to open: one being made or that failed
 * stays a step of the work. An edit to a page stays a step too, as a reply may edit one many times.
 */
fun shownPage(c: Call): Boolean {
    if (c.status != CallStatus.Ok) return false
    return when (val kind = c.kind) {
        is ToolKind.Page -> kind.html.isNotEmpty() || kind.path.isNotEmpty()
        is ToolKind.Write -> isHtml(kind.path)
        else -> false
    }
}

fun isHtml(path: String): Boolean {
    val name = path.split('/', '\\').lastOrNull { it.isNotEmpty() } ?: path
    val dot = name.lastIndexOf('.')
    if (dot <= 0) return false
    return name.substring(dot + 1).lowercase() in setOf("html", "htm")
}

internal fun workEnd(turn: Turn): Int = turn.blocks.indexOfLast(::isWork) + 1

internal fun compaction(turn: Turn): Boolean =
    turn.prompt == null && turn.blocks.isNotEmpty() && turn.blocks.all { it is Block.Compacted }

/**
 * Whether turn [ix] heads a reply with a fold: a prompt's turn, unless it steered the one before, or a turn the agent
 * begins itself, as when a hook or a background task sets it going, other than a compaction.
 */
internal fun foldsAt(t: Transcript, ix: Int): Boolean {
    val turn = t.turns[ix]
    return if (turn.prompt != null) !steered(t, ix) else !compaction(turn)
}

/**
 * Whether turn [ix]'s prompt came while the agent was still on the turn before, which it carries on: that turn never
 * ends, as the agent ends and times the two as one.
 */
internal fun steered(t: Transcript, ix: Int): Boolean = t.turns[ix].prompt != null && ix > 0 && working(t.turns[ix - 1])

fun foldOf(t: Transcript, turn: Int): Int? = (minOf(turn, t.turns.lastIndex) downTo 0).firstOrNull { foldsAt(t, it) }

/** The turns of the reply whose fold sits on [turn]. */
fun folded(t: Transcript, turn: Int): IntRange =
    turn until ((turn + 1..t.turns.lastIndex).firstOrNull { foldsAt(t, it) || compaction(t.turns[it]) } ?: t.turns.size)

/** Sub-agents and commands still running after their own turn ended. */
fun inBackground(t: Transcript): List<Call> = t.turns.filter { it.end != null }.flatMap { it.blocks }.mapNotNull { it.call }
    .filter { it.status == CallStatus.Running && (it.kind is ToolKind.Agent || it.kind is ToolKind.Shell) }

/** Whether the agent is still at work on [turns]: the last of them is open, or a sub-agent one started runs on. */
fun atWorkOn(t: Transcript, turns: IntRange): Boolean {
    val open = !turns.isEmpty() && turns.last == t.turns.lastIndex && working(t.turns[turns.last])
    return open || turns.any { t.turns[it].blocks.any(::runningAgent) }
}

/**
 * The fold of the last reply while the agent is at work on it, or on a sub-agent of any reply in the background; the
 * live line sits under the newest exchange rather than on a fold.
 */
fun liveTail(t: Transcript): Int? {
    val fold = foldOf(t, t.turns.lastIndex) ?: return null
    return if (atWorkOn(t, t.turns.indices)) fold else null
}

/**
 * The sub-agents and commands turn [ix] reports on: it's one the agent began itself, and they finished after their own
 * turn ended, since the turn before [ix] began and by the time [ix] did.
 */
fun reported(t: Transcript, ix: Int): List<Call> {
    val turn = t.turns[ix]
    if (ix == 0 || turn.prompt != null || compaction(turn)) return emptyList()
    val at = start(turn) ?: return emptyList()
    val since = start(t.turns[ix - 1]) ?: return emptyList()
    val out = ArrayList<Call>()
    for (own in t.turns.subList(0, ix)) {
        val end = endedAt(own) ?: continue
        for (block in own.blocks) {
            val c = block.call ?: continue
            if (c.status == CallStatus.Running || (c.kind !is ToolKind.Agent && c.kind !is ToolKind.Shell)) continue
            val done = c.at + (c.durationMs ?: continue)
            if (done > end && done > since && done <= at) out.add(c)
        }
    }
    return out
}

internal fun start(turn: Turn): Long? = turn.prompt?.at ?: turn.blocks.firstNotNullOfOrNull(::blockAt)

private fun endedAt(turn: Turn): Long? {
    val end = turn.end ?: return null
    return start(turn)?.plus(end.durationMs)
}

fun runningAgent(b: Block): Boolean {
    val c = b.call ?: return false
    return c.status == CallStatus.Running && c.kind is ToolKind.Agent
}

/** The turns of the reply [turn] closes, or null while a later turn carries it on. A reply is a turn and the steers sent into it. */
fun reply(t: Transcript, turn: Int): IntRange? {
    if (turn + 1 < t.turns.size && steered(t, turn + 1)) return null
    val start = (turn downTo 0).firstOrNull { it == 0 || !steered(t, it) } ?: return null
    return start..turn
}

/** How long, in ms, a reply that ended well took, summed over its turns; null when its last turn failed or is still open. */
fun worked(t: Transcript, turns: IntRange): Long? {
    val replied = t.turns.slice(turns)
    if (replied.lastOrNull()?.end !is End.Done) return null
    return replied.sumOf { (it.end as? End.Done)?.durationMs ?: 0 }
}

fun atWork(t: Transcript): Boolean = t.turns.lastOrNull()?.let(::working) ?: false

/** An open turn holding only a compaction is the agent tidying up between prompts, not working. */
internal fun working(turn: Turn): Boolean =
    turn.end == null && (turn.prompt != null || !turn.blocks.all { it is Block.Compacted })

/** None above a phase, whose rail runs on from the fold, or "Sending…", which brings its own. */
fun topGap(prev: Row?, row: Row): Int = when {
    prev == null -> 16
    row is Row.Prompt || row is Row.Pending || (prev is Row.Pending && row is Row.Live) -> 14
    row is Row.Phase || row is Row.Working -> 0
    prev is Row.Text && row is Row.Text && prev.turn == row.turn && prev.block == row.block -> 10
    row is Row.Tasks -> 12
    row is Row.Question || row is Row.Page || row is Row.Compacted || row is Row.Notice || row is Row.Note -> 8
    else -> 6
}

data class Splice(val range: Span, val count: Int)

fun splice(old: List<String>, new: List<String>): Splice {
    var shared = 0
    while (shared < old.size && shared < new.size && old[shared] == new[shared]) shared++
    return Splice(Span(shared, old.size), new.size - shared)
}
