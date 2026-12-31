package app.zoes.chat

import app.zoes.wire.DiffLine
import app.zoes.wire.FileDiff
import app.zoes.wire.PermissionRequest
import app.zoes.wire.ToolDetail
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AskTest {
    private fun request(tool: String, detail: ToolDetail) = PermissionRequest("r", "a", tool, detail)

    private fun asking(vararg questions: String) =
        request("AskUserQuestion", ToolDetail.Other("AskUserQuestion", Json.parseToJsonElement("""{"questions":[${questions.joinToString()}]}""")))

    @Test
    fun `a request is titled by what the agent said it does and shows the exact command`() {
        assertEquals(RequestText("Clean the build", "run this command", "rm -rf build"), requestText(request("Bash", ToolDetail.Shell("rm -rf build", "Clean the build"))))
        assertEquals("Run a command", requestText(request("Bash", ToolDetail.Shell("ls", " "))).title)
    }

    @Test
    fun `a request for another tool shows the input it would run with`() {
        val text = requestText(request("mcp__db__query", ToolDetail.Other("mcp__db__query", Json.parseToJsonElement("""{"sql":"drop table users"}"""))))
        assertEquals("Use mcp__db__query", text.title)
        assertTrue(text.subject.contains("drop table users"))
    }

    @Test
    fun `an edit names its file and carries its changes`() {
        val diff = FileDiff(listOf(DiffLine("add", "a")), additions = 1, deletions = 0)
        assertEquals(RequestText("Edit retry.ts", "edit this file", "src/wallet/retry.ts", diff), requestText(request("Edit", ToolDetail.Edit("src/wallet/retry.ts", diff))))
    }

    @Test
    fun `the card names what waits, by each question's header or its first line`() {
        assertEquals(AskCard("Run a command", "Claude needs your approval"), askCard(request("Bash", ToolDetail.Shell("ls")), "Claude"))
        assertEquals(AskCard("Claude has a question", "Ship it?"), askCard(asking("""{"question":"Ship it?\n\n- one"}"""), "Claude"))
        val two = asking("""{"header":"Store","question":"Which store?"}""", """{"header":"Old keys","question":"Keep them?"}""")
        assertEquals(AskCard("Claude has 2 questions", "Store · Old keys"), askCard(two, "Claude"))
    }

    @Test
    fun `a question titles with its first line and shows the rest below`() {
        assertEquals("Which?" to null, titleAndBody("Which?"))
        assertEquals("Ship this plan?" to "- one\n- two", titleAndBody("Ship this plan?\n\n- one\n- two\n"))
    }
}
