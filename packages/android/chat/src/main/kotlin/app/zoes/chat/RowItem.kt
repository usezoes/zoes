package app.zoes.chat

import app.zoes.domain.AgentName
import app.zoes.domain.TimeText
import app.zoes.domain.modelName
import java.util.TimeZone

/** One row as it draws, worked out from the session alone so a row redraws only when this changes. */
data class RowItem(val id: String, val gap: Int, val content: RowContent)

sealed interface RowContent {
    data class Prompt(val text: String, val images: List<String>, val at: Long) : RowContent
    data class Speaker(val who: String) : RowContent

    /** Sub-agents that failed, which the reply may not mention. */
    data class Failed(val calls: List<Call>) : RowContent

    /** What finished in the background; `call` is the first, which a tap shows. */
    data class Notice(val label: String, val call: String?) : RowContent
    data class Note(val text: String, val error: Boolean) : RowContent
    data class Tasks(val todos: List<Todo>) : RowContent

    /** Block `text` of the message, starting at `offset`. `planHeader` heads a plan that doesn't open on its own heading. */
    data class Text(val message: String, val text: String, val offset: Int, val planHeader: Boolean) : RowContent
    data class Question(val asked: AskedQuestion) : RowContent
    data class Page(val title: String) : RowContent
    data class Compacted(val auto: Boolean) : RowContent
    data class Interrupted(val text: String, val details: TurnRef?) : RowContent
    data class Error(val text: String, val details: TurnRef?) : RowContent
    data class Footer(
        val answer: String,
        /** The prompt a retry sends again. */
        val retry: String?,
        /** The reply, when it has activity to look into. */
        val details: TurnRef?,
        val stats: String,
    ) : RowContent

    data class Working(val who: String, val model: String, val live: Live, val start: Long?, val details: TurnRef?) : RowContent {
        /** The time ticks without the row being rebuilt. */
        fun label(now: Long): String {
            val on = live as? Live.Working ?: return liveLabel(who, model, live)
            return liveLabel(who, model, if (start == null) on else on.copy(secs = (now - start).coerceAtLeast(0) / 1000))
        }
    }

    data object Sending : RowContent
    data class Pending(val send: PendingSend) : RowContent
}

/** A prompt the transcript doesn't show yet. */
data class PendingSend(val key: Int, val text: String, val failed: Boolean)

/** Builds the rows the list shows; the agent's work stays out of them, but for its tasks and a sub-agent that failed. */
class RowBuilder(
    private val t: Transcript,
    private val rows: List<Row>,
    private val ids: List<String>,
    private val pending: List<PendingSend>,
    provider: String,
    model: String?,
    /** The agent waits on the user, whose card says so. */
    private val asking: Boolean,
    private val stopping: Boolean,
    private val now: Long,
    private val zone: TimeZone = TimeZone.getDefault(),
) {
    private val who = AgentName.who(provider)
    private val model = model?.let(::modelName).orEmpty()

    fun items(): List<RowItem> {
        val out = ArrayList<RowItem>(rows.size)
        var prev: Int? = null
        rows.forEachIndexed { ix, row ->
            val content = content(row) ?: return@forEachIndexed
            out.add(RowItem(ids[ix], gap(prev, row, ix), content))
            prev = ix
        }
        return out
    }

    private fun gap(prev: Int?, row: Row, ix: Int): Int {
        if (row is Row.Fold) return if (prev == null) 16 else 18
        if (row is Row.Phase) return 8
        val gap = topGap(prev?.let(rows::get), row)
        // Text on either side of work left out reads as paragraphs of one message.
        return if (prev == null || prev == ix - 1) gap else maxOf(gap, 10)
    }

    private fun content(row: Row): RowContent? = when (row) {
        is Row.Prompt -> t.turns[row.turn].prompt?.let { m ->
            val (text, images) = splitImages(m.text)
            RowContent.Prompt(text, images, m.at)
        }
        is Row.Fold -> RowContent.Speaker(who)
        is Row.Phase -> t.turns[row.turn].blocks.slice(row.blocks).mapNotNull { it.call }.filter { it.agent != null && it.status == CallStatus.Failed }
            .takeIf { it.isNotEmpty() }?.let(RowContent::Failed)
        is Row.Notice -> reported(t, row.turn).let { RowContent.Notice(noticeLabel(it), it.firstOrNull()?.id) }
        is Row.Note -> (block(row.turn, row.block) as? Block.Notice)?.let { RowContent.Note(it.message.text.trimStart('\n').substringBefore('\n'), it.error) }
        is Row.Tasks -> (block(row.turn, row.block) as? Block.Todos)?.let { RowContent.Tasks(it.todos) }
        is Row.Text -> text(row)
        is Row.Question -> block(row.turn, row.block).call?.let(::askedQuestion)?.let(RowContent::Question)
        is Row.Page -> when (val kind = block(row.turn, row.block).call?.kind) {
            is ToolKind.Page -> RowContent.Page(kind.title)
            is ToolKind.Write -> RowContent.Page(fileName(kind.path))
            else -> null
        }
        is Row.Compacted -> (block(row.turn, row.block) as? Block.Compacted)?.let { RowContent.Compacted(it.auto) }
        is Row.End -> end(row.turn)
        is Row.Live -> if (asking && !stopping) null else {
            val turns = folded(t, row.fold)
            RowContent.Working(who, model, liveState(t, turns, stopping, now), start(t.turns[row.fold]), TurnRef.of(t, row.fold))
        }
        Row.Working -> RowContent.Sending
        is Row.Pending -> pending.getOrNull(row.index)?.let(RowContent::Pending)
    }

    private fun block(turn: Int, block: Int) = t.turns[turn].blocks[block]

    private fun text(row: Row.Text): RowContent? {
        val block = block(row.turn, row.block)
        val m = when (block) {
            is Block.Text -> block.message
            is Block.Plan -> block.message
            else -> return null
        }
        val text = m.text.substring(row.range)
        return RowContent.Text(m.id, text, row.range.first, planHeader = block is Block.Plan && row.range.first == 0 && !text.startsWith("#"))
    }

    /** Null while a later turn carries the reply on, or something it started runs on. */
    private fun end(turn: Int): RowContent? {
        val end = t.turns[turn].end
        if (end is End.Failed) {
            return if (interrupted(end.error)) RowContent.Interrupted("Interrupted · What should $who do instead?", details(turn))
            else RowContent.Error(end.error, details(turn))
        }
        val turns = reply(t, turn) ?: return null
        val fold = foldOf(t, turn) ?: return null
        if (atWorkOn(t, folded(t, fold))) return null
        val first = t.turns[turns.first]
        val ms = took(t, turns)
        val stats = listOfNotNull(TimeText.elapsed(ms / 1000), start(first)?.let { TimeText.clock(it + ms, zone) })
        return RowContent.Footer(answer(t, turns), first.prompt?.text, details(turn), stats.joinToString(" · "))
    }

    private fun details(turn: Int): TurnRef? = TurnRef.of(t, turn)?.takeIf { TurnWork.of(t, it)?.steps?.isNotEmpty() == true }
}

fun fileName(path: String): String = path.split('/', '\\').lastOrNull { it.isNotEmpty() } ?: path
