package app.zoes.chat

import app.zoes.domain.TimeText

/** A sub-agent on the map; `parent` is the index of the one that spawned it, null when the main agent did. */
data class Spawned(val call: Call, val agent: SubAgent, val parent: Int?)

/**
 * The sub-agents of the latest turn that spawned any, and those of earlier turns still at work, each followed by the
 * ones it spawned.
 */
fun spawned(t: Transcript): List<Spawned> {
    val latest = t.turns.indexOfLast { turn -> turn.blocks.any { it.call?.agent != null } }
    val map = ArrayList<Spawned>()
    fun push(call: Call, parent: Int?) {
        val agent = call.agent ?: return
        val me = map.size
        map += Spawned(call, agent, parent)
        for (inner in agent.transcript.turns.flatMap { it.blocks }) inner.call?.let { push(it, me) }
    }
    t.turns.forEachIndexed { ix, turn ->
        for (call in turn.blocks.mapNotNull { it.call }) if (ix == latest || call.status == CallStatus.Running) push(call, null)
    }
    return map
}

/** A map row: the sub-agent `index`, under the one that spawned it. */
data class AgentNode(
    val index: Int,
    /** 1 for an agent the main agent spawned. */
    val depth: Int,
    val last: Boolean,
    /** For each level above its own, whether a later sibling there keeps that level's line going past it. */
    val through: List<Boolean>,
)

/** Who spawned whom, in words. */
object AgentMap {
    fun rows(parents: List<Int?>): List<AgentNode> {
        val children = parents.indices.groupBy { parents[it] }
        val rows = ArrayList<AgentNode>()
        fun walk(parent: Int?, through: List<Boolean>) {
            val kids = children[parent].orEmpty()
            for (i in kids) {
                val last = i == kids.last()
                rows += AgentNode(i, through.size + 1, last, through)
                walk(i, through + !last)
            }
        }
        walk(null, emptyList())
        return rows
    }

    /** What the main agent is on: the sub-agents its turn ends handing off to, its newest step, or done but for those still at work. */
    fun mainLine(t: Transcript, map: List<Spawned>): String {
        val turn = t.turns.lastOrNull()
        if (turn == null || !atWork(t)) return if (map.any { it.call.status == CallStatus.Running }) "Turn ended · agents still working" else "Done"
        if (turn.blocks.lastOrNull()?.let(::runningAgent) == true) {
            val n = turn.blocks.count(::runningAgent)
            return "Handed off to $n agent${if (n == 1) "" else "s"}"
        }
        return turn.blocks.lastOrNull { it.call != null }?.call?.let { toolLine(it).toString() } ?: "Working"
    }

    /** The pill's words while any agent works, or null. */
    fun running(map: List<Spawned>): String? {
        val running = map.count { it.call.status == CallStatus.Running }
        val agents = if (map.size == 1) "agent" else "agents"
        return when (running) {
            0 -> null
            map.size -> "$running $agents running"
            else -> "$running of ${map.size} $agents running"
        }
    }

    /** A sub-agent's second line: how long it ran and in how many tools, or that it waits. */
    fun meta(s: Spawned, now: Long): String {
        val ran = TimeText.elapsed(Agent.ranMs(s.call, now) / 1000)
        val n = Agent.calls(s.agent)
        return when (Agent.mark(s.call, s.agent)) {
            Mark.STARTING -> "waiting to start"
            Mark.FAILED -> "Failed after $ran"
            Mark.RUNNING, Mark.DONE -> if (n == 0) ran else "$n tool${if (n == 1) "" else "s"} · $ran"
        }
    }
}
