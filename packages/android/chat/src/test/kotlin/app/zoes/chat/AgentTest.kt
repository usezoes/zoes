package app.zoes.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AgentTest {
    private fun tool(id: String, kind: ToolKind = ToolKind.Shell("ls"), status: CallStatus = CallStatus.Ok) = Block.Tool(Call(id, "Bash", kind, status))
    private fun text(s: String) = Block.Text(Message(s, 0, s))
    private fun agent(vararg blocks: Block, prompt: String? = null, name: String = "Audit deps") =
        SubAgent(name, Transcript(listOf(Turn("t", prompt?.let { Message("p", 0, it) }, blocks.toList()))))
    private fun call(a: SubAgent, status: CallStatus = CallStatus.Ok, output: String? = null, id: String = "c") = Call(id, "Task", ToolKind.Agent(a), status, output)

    @Test
    fun `a sub-agent's name is its task's first line, cut past 56 chars`() {
        fun name(s: String) = Agent.name(SubAgent(s))
        assertEquals("Check the fold", name("\n  Check the fold\nthen more"))
        assertEquals("x".repeat(56), name("x".repeat(56)))
        assertEquals("x".repeat(55) + "…", name("x".repeat(57)))
        assertEquals("Subagent", name(" "))
    }

    @Test
    fun `a sub-agent's line says how far it got in tool calls, or that it waits`() {
        val busy = agent(tool("a"), text("Reading next"), tool("b", status = CallStatus.Running))
        assertEquals("Waiting to start", Agent.status(call(agent(), CallStatus.Running), agent()))
        assertEquals("Running · 2 tool calls", Agent.status(call(busy, CallStatus.Running), busy))
        assertEquals("Done · 1 tool call", agent(tool("a")).let { Agent.status(call(it), it) })
        assertEquals("Failed · 0 tool calls", Agent.status(call(agent(), CallStatus.Failed), agent()))
    }

    @Test
    fun `a sub-agent reports its output, else its last words once done`() {
        val a = agent(text("first"), tool("a"), text("left-pad is unused"))
        assertNull(Agent.report(call(a, CallStatus.Running, "  "), a))
        assertEquals("Started the build.", Agent.report(call(a, CallStatus.Running, " Started the build.\n"), a))
        assertEquals("left-pad is unused", Agent.report(call(a), a))
        assertEquals("Found 2", Agent.report(call(a, output = " Found 2 \n"), a))
    }

    @Test
    fun `a sub-agent's brief is the prompt it started on`() {
        assertEquals(listOf(null, "Review the diff.", null), listOf(null, "\n Review the diff.\n", " ").map { Agent.brief(agent(prompt = it)) })
    }

    @Test
    fun `a sub-agent is found however deep, under the main agent's call that led to it`() {
        val inner = agent(name = "Inner")
        val outer = agent(Block.Tool(call(inner, id = "in")))
        val t = Transcript(listOf(Turn("u", null, listOf(tool("x"), Block.Tool(call(outer, id = "out"))))))
        assertEquals(inner, subAgent(t, "in")?.second)
        assertEquals(listOf("out", "out", null), listOf("in", "out", "gone").map { spawnedUnder(t, it) })
    }

    @Test
    fun `a task left running says what it does now or last printed, and for how long`() {
        fun line(c: Call) = Background.line(c, 65_000)
        val reading = agent(tool("s", ToolKind.Search("fold")), tool("r", ToolKind.Read("docs/spec.md")))
        assertEquals("Read docs/spec.md · 1m 5s", line(call(reading, CallStatus.Running)))
        assertEquals("Starting… · 1m 5s", line(call(agent(), CallStatus.Running)))
        val server = Call("s", "Bash", ToolKind.Shell("bun run dev\n"), CallStatus.Running, "VITE ready\n  localhost:5173  \n\n")
        assertEquals("bun run dev" to "localhost:5173 · 1m 5s", Background.name(server) to line(server))
        assertEquals("1m 5s", line(server.copy(output = null)))
    }

    @Test
    fun `the tray offers a stop only when it would reach a sub-agent and end no turn`() {
        val agent = call(agent())
        val server = Call("s", "Bash", ToolKind.Shell("bun run dev"), CallStatus.Running)
        fun stops(chatOnly: Boolean = true, interrupt: Boolean = true, busy: Boolean = false, vararg tasks: Call) = Background.stops(chatOnly, interrupt, busy, tasks.toList())
        assertEquals(true, stops(tasks = arrayOf(agent, server)))
        assertEquals(false, stops(chatOnly = false, tasks = arrayOf(agent)))
        assertEquals(false, stops(interrupt = false, tasks = arrayOf(agent)))
        assertEquals(false, stops(busy = true, tasks = arrayOf(agent)))
        assertEquals(false, stops(tasks = arrayOf(server)))
    }

    @Test
    fun `tokens read in thousands past one`() {
        assertEquals(listOf("640", "32.9k"), listOf(640, 32_912).map(Agent::short))
    }
}
