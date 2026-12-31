package app.zoes.chat

/**
 * Names one reply of a chat for as long as its details are open. An older page can join the first turn held, which then
 * takes that page's id, so the reply's first block finds it again.
 */
data class TurnRef(val turn: String, val block: String? = null) {
    companion object {
        /** The reply holding turn `ix`: its prompt's turn and the steers sent into it. */
        fun of(t: Transcript, ix: Int): TurnRef? {
            val head = foldOf(t, ix) ?: return null
            return TurnRef(t.turns[head].id, folded(t, head).firstNotNullOfOrNull { t.turns[it].blocks.firstOrNull() }?.let(::blockId))
        }
    }
}

/** What the agent did in one reply, as its details list it. */
data class TurnWork(
    val live: Boolean,
    val steps: List<Step>,
    /** How long it took, in ms; 0 when nothing says. */
    val ms: Long,
    val start: Long?,
) {
    /** `next` is when the next thing the agent did began, which is when a thought ended. */
    data class Step(val id: String, val block: Block, val next: Long?)

    companion object {
        /** Null once the reply `ref` names has left the transcript, as after a rewind. */
        fun of(t: Transcript, ref: TurnRef): TurnWork? {
            val at = t.turns.indexOfFirst { it.id == ref.turn }.takeIf { it >= 0 }
                ?: t.turns.indexOfFirst { turn -> turn.blocks.any { blockId(it) == ref.block } }.takeIf { it >= 0 }
            val head = at?.let { foldOf(t, it) } ?: return null
            val turns = folded(t, head)
            val steps = turns.flatMap { ix ->
                Phase.steps(t.turns[ix].blocks).map { (i, block) -> Step("${t.turns[ix].id}/$i", block, nextAt(t, ix, i)) }
            }
            return TurnWork(atWorkOn(t, turns), steps, took(t, turns), start(t.turns[head]))
        }
    }
}

private fun blockId(block: Block): String = when (block) {
    is Block.Text -> block.message.id
    is Block.Thinking -> block.message.id
    is Block.Plan -> block.message.id
    is Block.Notice -> block.message.id
    is Block.Tool -> block.call.id
    is Block.Todos -> block.id
    is Block.Compacted -> block.id
}
