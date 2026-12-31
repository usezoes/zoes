package app.zoes.chat

import org.junit.Assert.assertEquals
import org.junit.Test

class AgentMapTest {
    private fun shell(id: String, command: String = "ls") = Block.Tool(Call(id, "Bash", ToolKind.Shell(command), CallStatus.Ok))
    private fun agent(id: String, status: CallStatus, vararg spawns: Block) =
        Block.Tool(Call(id, "Agent", ToolKind.Agent(SubAgent(id, Transcript(listOf(Turn("$id-t", null, spawns.toList()))))), status, durationMs = 27_000, at = 1000))
    private fun turn(vararg blocks: Block, ended: Boolean = false) = Turn("t", null, blocks.toList(), end = if (ended) End.Done(1) else null)
    private fun ids(t: Transcript) = spawned(t).map { "${it.call.id}:${it.parent ?: "-"}" }

    @Test
    fun `each sub-agent follows the one that spawned it`() {
        val t = Transcript(listOf(turn(agent("a", CallStatus.Ok, shell("s"), agent("a1", CallStatus.Ok)), shell("x"), agent("b", CallStatus.Running))))
        assertEquals(listOf("a:-", "a1:0", "b:-"), ids(t))
    }

    @Test
    fun `the map holds the latest turn that spawned and earlier agents still at work`() {
        val t = Transcript(
            listOf(
                turn(agent("old", CallStatus.Ok), agent("bg", CallStatus.Running), ended = true),
                turn(agent("new", CallStatus.Failed), ended = true),
                turn(shell("s")),
            ),
        )
        assertEquals(listOf("bg:-", "new:-"), ids(t))
    }

    @Test
    fun `the map puts each agent under its spawner, its line ending at the last sibling`() {
        // 0 and 1 by the main agent, 2 and 3 by 0, 4 by 2.
        val rows = AgentMap.rows(listOf(null, null, 0, 0, 2))
        assertEquals(listOf(0, 2, 4, 3, 1), rows.map { it.index })
        assertEquals(listOf(1, 2, 3, 2, 1), rows.map { it.depth })
        assertEquals(listOf(false, false, true, true, true), rows.map { it.last })
        assertEquals(listOf(true, true), rows.first { it.index == 4 }.through)
        assertEquals(listOf(true), rows.first { it.index == 3 }.through)
    }

    @Test
    fun `the main agent hands off to the agents its turn ends with`() {
        fun line(t: Turn) = Transcript(listOf(t)).let { AgentMap.mainLine(it, spawned(it)) }
        assertEquals("Handed off to 2 agents", line(turn(shell("s"), agent("a", CallStatus.Running), agent("b", CallStatus.Running))))
        assertEquals("cargo test", line(turn(agent("a", CallStatus.Ok), shell("s", "cargo test"))))
        assertEquals("Turn ended · agents still working", line(turn(agent("a", CallStatus.Running), ended = true)))
        assertEquals("Done", line(turn(agent("a", CallStatus.Ok), ended = true)))
    }

    @Test
    fun `the pill counts the agents still working out of all`() {
        fun words(vararg s: CallStatus) = AgentMap.running(s.mapIndexed { i, status -> agent("$i", status).call.let { Spawned(it, it.agent!!, null) } })
        assertEquals("2 of 3 agents running", words(CallStatus.Running, CallStatus.Ok, CallStatus.Running))
        assertEquals("1 agent running", words(CallStatus.Running))
        assertEquals(null, words(CallStatus.Ok))
    }

    @Test
    fun `a map row says how long its agent ran and in how many tools`() {
        fun meta(b: Block.Tool) = AgentMap.meta(Spawned(b.call, b.call.agent!!, null), 16_000)
        assertEquals("waiting to start", meta(agent("a", CallStatus.Running)))
        assertEquals("1 tool · 15s", meta(agent("a", CallStatus.Running, shell("s"))))
        assertEquals("27s", meta(agent("a", CallStatus.Ok)))
        assertEquals("Failed after 27s", meta(agent("a", CallStatus.Failed, shell("s"))))
    }
}
