package app.zoes.chat

/** A prompt held on the phone. `beaten` is one a stop took back from the agent before it read it. */
data class Queued(val key: Int, val text: String, val beaten: Boolean = false)

/** Prompts held behind the agent's turn: one goes as each turn ends, unless the turn was stopped or failed. */
data class Queue(
    val waiting: List<Queued> = emptyList(),
    /** A stop is on its way and the turn doesn't show it yet. */
    val stopping: Boolean = false,
    /** The agent refused a send, so the next would be refused too. */
    val refused: Boolean = false,
    /** The turn the user chose to carry on past. */
    private val resumed: String? = null,
    /** Something was queued while stopping: the user means to go on once the stop lands. */
    private val goesOn: Boolean = false,
) {
    fun add(send: Queued) = copy(waiting = waiting + send, goesOn = goesOn || stopping)

    fun without(key: Int) = copy(waiting = waiting.filter { it.key != key })

    /** The turn shows the stop. `beaten` are the sends the agent hadn't taken; they wait for the user rather than going on their own. */
    fun stopped(t: Transcript, beaten: List<Queued> = emptyList()): Queue {
        val next = copy(waiting = beaten.map { it.copy(beaten = true) } + waiting, stopping = false, goesOn = false)
        return if (goesOn && beaten.isEmpty()) next.resume(t) else next
    }

    fun resume(t: Transcript) = copy(refused = false, resumed = t.turns.lastOrNull()?.id)

    fun paused(t: Transcript): Boolean {
        val last = t.turns.lastOrNull()
        val stopped = stopping || last?.end is End.Failed || waiting.any { it.beaten }
        return waiting.isNotEmpty() && (refused || (stopped && (last == null || resumed != last.id)))
    }

    /** What goes now that the agent is free. */
    fun next(t: Transcript): Queued? = if (paused(t)) null else waiting.firstOrNull()

    companion object {
        /** The longest a stop reads as under way, should the turn never show it ended. */
        const val STOP_MS = 10_000L

        /** The composer's text once a held send comes back to it: under what was already typed. */
        fun editing(draft: String, held: String) = if (draft.isBlank()) held else "$draft\n\n$held"
    }
}

/**
 * Whether the agent is on a turn as the chat sees it. `working` is pocketd's status: the transcript shows a stop at once
 * where status trails it, so status decides only while the transcript has no turn.
 */
fun onTurn(t: Transcript, working: Boolean): Boolean = if (t.turns.isEmpty()) working else atWork(t)
