package app.zoes.chat

import app.zoes.domain.TimeText
import java.util.Locale

/** Where a sub-agent stands, as its mark shows it. */
enum class Mark {
    /** Running, nothing heard from it yet. */
    STARTING, RUNNING, DONE, FAILED
}

/** What a spawned agent shows of itself. */
object Agent {
    /** Chars a sub-agent's name keeps before it's cut. */
    private const val NAME_MAX = 55

    /** Lines a brief shows until "Show more". */
    const val BRIEF_LINES = 3

    fun mark(call: Call, agent: SubAgent): Mark = when (call.status) {
        CallStatus.Running -> if (agent.transcript.turns.all { it.blocks.isEmpty() }) Mark.STARTING else Mark.RUNNING
        CallStatus.Ok -> Mark.DONE
        CallStatus.Failed -> Mark.FAILED
    }

    /** The task's first line, cut past 56 chars. */
    fun name(agent: SubAgent): String {
        val line = lines(agent.description).map { it.trim() }.firstOrNull { it.isNotEmpty() } ?: return "Subagent"
        return if (line.length <= NAME_MAX + 1) line else line.take(NAME_MAX) + "…"
    }

    /** What the sub-agent did: its tool calls and the notes it wrote between them. */
    fun steps(agent: SubAgent): List<Block> = agent.transcript.turns.flatMap { it.blocks }.filter { it is Block.Tool || it is Block.Text }

    fun calls(agent: SubAgent): Int = steps(agent).count { it.call != null }

    /** Its row's second line: how far it got, or that it waits. */
    fun status(call: Call, agent: SubAgent): String {
        val n = calls(agent)
        val calls = "$n tool call${if (n == 1) "" else "s"}"
        return when (mark(call, agent)) {
            Mark.STARTING -> "Waiting to start"
            Mark.RUNNING -> "Running · $calls"
            Mark.DONE -> "Done · $calls"
            Mark.FAILED -> "Failed · $calls"
        }
    }

    /**
     * What it reported back: the call's output, else the last thing it wrote. While it runs, only what it said so far as it
     * waits on its own work.
     */
    fun report(call: Call, agent: SubAgent): String? {
        val output = call.output?.trim()?.ifEmpty { null }
        if (call.status == CallStatus.Running) return output
        return output ?: steps(agent).filterIsInstance<Block.Text>().lastOrNull()?.message?.text?.trim()
    }

    /** What it was asked to do: the prompt it started on, which its task only names. */
    fun brief(agent: SubAgent): String? = agent.transcript.turns.firstOrNull()?.prompt?.text?.trim()?.ifEmpty { null }

    /** Its newest tool call. */
    fun latest(agent: SubAgent): Call? = agent.transcript.turns.asReversed().firstNotNullOfOrNull { turn -> turn.blocks.lastOrNull { it.call != null }?.call }

    /** How long `call` has run, in ms: until now while it runs. */
    fun ranMs(call: Call, now: Long): Long = if (call.status == CallStatus.Running) now - call.at else call.durationMs ?: 0

    /** "32.9k", "640". */
    fun short(n: Int): String = if (n < 1000) "$n" else String.format(Locale.ROOT, "%.1fk", n / 1000.0)
}

/** The sub-agent the call `id` spawned, wherever in `t` it sits. */
fun subAgent(t: Transcript, id: String): Pair<Call, SubAgent>? {
    for (call in t.turns.asSequence().flatMap { it.blocks }.mapNotNull { it.call }) {
        val agent = call.agent ?: continue
        if (call.id == id) return call to agent
        subAgent(agent.transcript, id)?.let { return it }
    }
    return null
}

/** The main agent's call the sub-agent `id` was spawned under, however deep: where the chat shows it. */
fun spawnedUnder(t: Transcript, id: String): String? = t.turns.asSequence().flatMap { it.blocks }.mapNotNull { it.call }
    .firstOrNull { call -> call.id == id || call.agent?.let { subAgent(it.transcript, id) } != null }?.id

/** Sub-agents and commands left running past their turn, as the tray over the composer lists them. */
object Background {
    /**
     * Whether the tray offers Stop: a chat's own agent stops the sub-agents it left in the background, where a terminal agent's
     * Esc doesn't reach them. While a turn runs the composer's Stop ends it and them, and commands run on either way.
     */
    fun stops(chatOnly: Boolean, interrupt: Boolean, busy: Boolean, tasks: List<Call>): Boolean = chatOnly && interrupt && !busy && tasks.any { it.agent != null }

    fun name(call: Call): String = call.agent?.let(Agent::name) ?: toolLine(call).toString()

    /** A sub-agent's newest step, "Starting…" before it took one, or what a command last printed; then how long it has run. */
    fun line(call: Call, now: Long): String {
        val agent = call.agent
        val doing = if (agent == null) lastLine(call.output) else Agent.latest(agent)?.let { toolLine(it).toString() } ?: "Starting…"
        return listOfNotNull(doing, TimeText.elapsed(Agent.ranMs(call, now) / 1000)).joinToString(" · ")
    }
}

fun lastLine(output: String?): String? = output?.lines()?.lastOrNull { it.isNotBlank() }?.trim()
