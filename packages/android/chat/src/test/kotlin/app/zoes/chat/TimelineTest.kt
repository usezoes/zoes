package app.zoes.chat

import app.zoes.wire.DiffLine
import app.zoes.wire.FileDiff
import app.zoes.wire.TaskItem
import app.zoes.wire.TimelineBody
import app.zoes.wire.ToolCall
import app.zoes.wire.ToolDetail
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

private fun onlyTool(t: Transcript): Call {
    assertEquals(1, t.turns[0].blocks.size)
    return t.turns[0].blocks[0].call!!
}

private fun subAgent(c: Call): Transcript = c.agent!!.transcript

private fun bash(id: String, command: String, status: String, output: String? = null, durationMs: Long? = null) =
    tool(id, "Bash", ToolDetail.Shell(command), status, output, durationMs)

class TimelineTest {
    @Test
    fun `a user item starts a turn and a result ends it`() {
        val t = fold(items(user("hi"), assistant("hello"), result(durationMs = 5), user("again")))
        assertEquals(2, t.turns.size)
        val first = t.turns[0]
        assertEquals("i1", first.id)
        assertEquals(Message("i1", 1000, "hi"), first.prompt)
        assertEquals(listOf(Block.Text(Message("i2", 2000, "hello"))), first.blocks)
        assertEquals(End.Done(5), first.end)
        assertEquals("again", t.turns[1].prompt?.text)
        assertNull(t.turns[1].end)
    }

    @Test
    fun `items before the first prompt form a turn without one`() {
        val t = fold(items(assistant("picking up"), result(), compact("auto"), user("next")))
        assertEquals(3, t.turns.size)
        assertEquals("i1", t.turns[0].id)
        assertNull(t.turns[0].prompt)
        assertNotNull(t.turns[0].end)
        assertEquals("i3", t.turns[1].id)
        assertNull(t.turns[1].prompt)
        assertEquals(listOf(Block.Compacted("i3", true)), t.turns[1].blocks)
        assertNotNull(t.turns[2].prompt)
    }

    @Test
    fun `a tool update replaces the running call with the same use id`() {
        val t = fold(
            items(
                user("go"),
                bash("tu1", "ls", ToolCall.RUNNING),
                assistant("meanwhile"),
                bash("tu1", "ls", ToolCall.OK, "a\nb", 7),
            ),
        )
        assertEquals(2, t.turns[0].blocks.size)
        assertEquals(Call("tu1", "Bash", ToolKind.Shell("ls"), CallStatus.Ok, "a\nb", 7, 4000), t.turns[0].blocks[0].call)
    }

    @Test
    fun `a tool end after a new prompt updates the call in its own turn`() {
        val t = fold(items(user("one"), bash("tu1", "make", ToolCall.RUNNING), user("two"), bash("tu1", "make", ToolCall.ERROR)))
        assertEquals(CallStatus.Failed, t.turns[0].blocks[0].call?.status)
        assertEquals(emptyList<Block>(), t.turns[1].blocks)
    }

    @Test
    fun `tools without a use id never replace each other`() {
        val t = fold(items(bash("", "a", ToolCall.OK), bash("", "b", ToolCall.OK)))
        assertEquals(2, t.turns[0].blocks.size)
    }

    @Test
    fun `a failed result ends the turn with its error`() {
        val t = fold(items(user("deploy"), result(ok = false, durationMs = 9000, error = "API Error: 529 Overloaded")))
        assertEquals(End.Failed("API Error: 529 Overloaded", 9000), t.turns[0].end)
    }

    @Test
    fun `a result with no prompt ends a turn of its own`() {
        val t = fold(items(user("stop"), result(), result(ok = false, error = "interrupted")))
        assertEquals(2, t.turns.size)
        assertNull(t.turns[1].prompt)
        assertEquals(End.Failed("interrupted", 0), t.turns[1].end)
    }

    @Test
    fun `items out of seq order fold by seq`() {
        val t = fold(items(assistant("reply").copy(seq = 2), user("ask").copy(seq = 1)))
        assertEquals(1, t.turns.size)
        assertEquals("ask", t.turns[0].prompt?.text)
        assertEquals(1, t.turns[0].blocks.size)
    }

    @Test
    fun `blank text and thinking are left out`() {
        val t = fold(items(user("hi"), draft(TimelineBody.Thinking("  ")), assistant("\n")))
        assertEquals(emptyList<Block>(), t.turns[0].blocks)
    }

    @Test
    fun `webfetch and websearch become fetch and search`() {
        val t = fold(
            items(
                other("f", "WebFetch", """{"url": "https://x.dev", "prompt": "why"}"""),
                other("s", "WebSearch", """{"query": "gpui list"}"""),
                tool("g", "Grep", ToolDetail.Search("fn group", "src"), ToolCall.OK),
                other("m", "mcp__linear__create", """{"team": "Desktop"}"""),
            ),
        )
        assertEquals(
            listOf(
                ToolKind.Fetch("https://x.dev"),
                ToolKind.Search("gpui list"),
                ToolKind.Search("fn group in src"),
                ToolKind.Other("{\n  \"team\": \"Desktop\"\n}", ""),
            ),
            t.turns[0].blocks.map { it.call!!.kind },
        )
    }

    @Test
    fun `another tool's input is printed with its keys sorted`() {
        val t = fold(items(other("m", "mcp__x", """{"b": [1, true, null], "a": {"d": "x\ny", "c": {}}, "e": []}""")))
        val printed = "{\n  \"a\": {\n    \"c\": {},\n    \"d\": \"x\\ny\"\n  },\n  \"b\": [\n    1,\n    true,\n    null\n  ],\n  \"e\": []\n}"
        assertEquals(ToolKind.Other(printed, ""), onlyTool(t).kind)
    }

    @Test
    fun `html render becomes a page with its document and the file it was kept in, under either server name`() {
        for ((claude, codex) in listOf("mcp__zoes__html_render" to "zoes.html_render", "mcp__anywhere__html_render" to "anywhere.html_render")) {
            val t = fold(
                items(
                    other("p", claude, """{"title": "Q3", "html": "<h1>Q3</h1>"}""", output = """{"path": "/s/pages/ab.html", "title": "Q3"}"""),
                    other("c", codex, """{"title": "R", "path": "r.html"}""", ToolCall.RUNNING),
                ),
            )
            assertEquals(ToolKind.Page("Q3", "<h1>Q3</h1>", "/s/pages/ab.html"), t.turns[0].blocks[0].call?.kind)
            assertEquals("no path until it has rendered", ToolKind.Page("R", "", ""), t.turns[0].blocks[1].call?.kind)
        }
    }

    @Test
    fun `another tool keeps what pocketd says it is about`() {
        val detail = ToolDetail.Other("TaskStop", kotlinx.serialization.json.Json.parseToJsonElement("""{"task_id": "a1"}"""), "Audit")
        val t = fold(items(tool("s", "TaskStop", detail, ToolCall.OK)))
        assertEquals(ToolKind.Other("{\n  \"task_id\": \"a1\"\n}", "Audit"), onlyTool(t).kind)
    }

    @Test
    fun `ask user question becomes a question tool`() {
        val input = """{"questions": [{"question": "Which parser?", "header": "Parser", "multiSelect": true, "options": [{"label": "comrak", "description": "GFM"}]}]}"""
        val t = fold(items(other("q", "AskUserQuestion", input, ToolCall.RUNNING)))
        val question = Question("Parser", "Which parser?", listOf(Choice("comrak", "GFM")), multi = true)
        assertEquals(ToolKind.Questions(listOf(question)), onlyTool(t).kind)
    }

    @Test
    fun `an input shaped otherwise asks no questions`() {
        for (input in listOf("""{"questions": [{"question": 1}]}""", """{"questions": [{"multiSelect": "yes"}]}""", """{"questions": "x"}""")) {
            assertEquals(input, ToolKind.Questions(emptyList()), onlyTool(fold(items(other("q", "AskUserQuestion", input)))).kind)
        }
    }

    @Test
    fun `a task call becomes a sub-agent with its model`() {
        val t = fold(items(tool("tu-t", "Task", ToolDetail.Task("Audit packages/app", "claude-haiku-5-5"), ToolCall.RUNNING)))
        val call = onlyTool(t)
        assertEquals(ToolKind.Agent(SubAgent("Audit packages/app", model = "claude-haiku-5-5")), call.kind)
        assertEquals(CallStatus.Running, call.status)
    }

    @Test
    fun `items with a parent fold into their sub-agent's transcript`() {
        val t = fold(
            items(
                user("audit"),
                task("tu-t", "Audit"),
                tool("tu-c", "Read", ToolDetail.Read("Cargo.toml"), ToolCall.OK).copy(parentToolUseId = "tu-t"),
                assistant("back in the parent"),
                assistant("unused crates").copy(parentToolUseId = "tu-t"),
            ),
        )
        val blocks = t.turns[0].blocks
        assertEquals(2, blocks.size)
        val sub = subAgent(blocks[0].call!!)
        assertEquals(1, sub.turns.size)
        assertNull(sub.turns[0].prompt)
        assertEquals(2, sub.turns[0].blocks.size)
        assertEquals("tu-c", sub.turns[0].blocks[0].call?.id)
        assertEquals(Block.Text(Message("i5", 5000, "unused crates")), sub.turns[0].blocks[1])
    }

    @Test
    fun `a sub-agent's own sub-agent nests two deep`() {
        val t = fold(items(task("a", "outer"), task("b", "inner").copy(parentToolUseId = "a"), assistant("deep").copy(parentToolUseId = "b")))
        val inner = subAgent(onlyTool(t)).turns[0].blocks[0].call!!
        assertEquals(listOf(Block.Text(Message("i3", 3000, "deep"))), subAgent(inner).turns[0].blocks)
    }

    @Test
    fun `a sub-agent keeps its own prompt and its calls refresh in place`() {
        val t = fold(
            items(
                user("survey"),
                task("a", "list"),
                task("b", "count"),
                user("Run ls in /w").copy(parentToolUseId = "a"),
                bash("c", "ls /w", ToolCall.RUNNING).copy(parentToolUseId = "a"),
                bash("c", "ls /w", ToolCall.OK).copy(parentToolUseId = "a"),
                assistant("README.md and src/").copy(parentToolUseId = "a"),
                assistant("1, 2, 3").copy(parentToolUseId = "b"),
                assistant("The repo holds a readme."),
            ),
        )
        assertEquals(1, t.turns.size)
        val blocks = t.turns[0].blocks
        assertEquals(3, blocks.size)
        assertEquals(Block.Text(Message("i9", 9000, "The repo holds a readme.")), blocks[2])
        val list = subAgent(blocks[0].call!!).turns[0]
        assertEquals("Run ls in /w", list.prompt?.text)
        assertEquals(2, list.blocks.size)
        assertEquals(ToolKind.Shell("ls /w"), list.blocks[0].call?.kind)
        assertEquals(CallStatus.Ok, list.blocks[0].call?.status)
        assertEquals(Block.Text(Message("i7", 7000, "README.md and src/")), list.blocks[1])
        assertEquals(listOf(Block.Text(Message("i8", 8000, "1, 2, 3"))), subAgent(blocks[1].call!!).turns[0].blocks)
    }

    @Test
    fun `items whose parent is no sub-agent are left out`() {
        val t = fold(
            items(
                tool("r", "Read", ToolDetail.Read("a"), ToolCall.OK),
                assistant("orphan").copy(parentToolUseId = "r"),
                assistant("lost").copy(parentToolUseId = "gone"),
            ),
        )
        assertEquals(1, t.turns.size)
        assertEquals(1, t.turns[0].blocks.size)
    }

    @Test
    fun `a tasks item becomes todos with mapped statuses`() {
        val t = fold(items(tasks(TaskItem("read", "completed"), TaskItem("group", "in_progress"), TaskItem("test", "pending"))))
        val todos = listOf(Todo("read", Todo.Status.Done), Todo("group", Todo.Status.Active), Todo("test", Todo.Status.Pending))
        assertEquals(listOf(Block.Todos("i1", todos)), t.turns[0].blocks)
    }

    @Test
    fun `a compact item becomes a compacted marker`() {
        val t = fold(items(user("go"), compact("manual")))
        assertEquals(listOf(Block.Compacted("i2", false)), t.turns[0].blocks)
    }

    @Test
    fun `a notice after an ended turn heads a turn the agent began itself`() {
        val t = fold(items(user("go"), result(durationMs = 5), draft(TimelineBody.Notice("Stop hook: tests fail")), assistant("Fixing them.")))
        assertEquals(2, t.turns.size)
        assertNull(t.turns[1].prompt)
        assertEquals(Block.Notice(Message("i3", 3000, "Stop hook: tests fail"), error = false), t.turns[1].blocks[0])
    }

    @Test
    fun `an error the agent went on after is a notice in its turn`() {
        val t = fold(items(user("go"), draft(TimelineBody.Notice(error = "API Error: 500"))))
        assertEquals(1, t.turns.size)
        assertNull(t.turns[0].end)
        assertEquals(listOf(Block.Notice(Message("i2", 2000, "API Error: 500"), error = true)), t.turns[0].blocks)
    }

    @Test
    fun `an edit keeps its diff`() {
        val diff = FileDiff(listOf(DiffLine(DiffLine.DEL, "a", 1), DiffLine(DiffLine.ADD, "b", 1)), 1, 1)
        val t = fold(items(tool("e", "Edit", ToolDetail.Edit("a.go", diff), ToolCall.OK)))
        assertEquals(ToolKind.Edit("a.go", diff), onlyTool(t).kind)
    }
}
