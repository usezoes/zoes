package app.zoes.domain

import app.zoes.wire.PermissionOption
import app.zoes.wire.PermissionRequest
import app.zoes.wire.ToolDetail
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

private fun state(text: String, tone: SessionLine.Tone) = SessionLine.Part.State(text, tone)

private fun request(detail: ToolDetail, options: List<PermissionOption>? = null) =
    PermissionRequest("r", "a", "Bash", detail, options)

class SessionTextTest {
    @Test
    fun `a row's second line says in a few words what a session wants, or what it is doing`() {
        val s = Sample.agents[0].copy(activity = null)
        val two = request(ToolDetail.Other("AskUserQuestion", Json.parseToJsonElement("""{"questions":[{},{}]}""")))
        assertEquals(
            state("Wants to run a command", SessionLine.Tone.AMBER),
            SessionText.state(s, Status.NEEDS_YOU, listOf(Sample.permission)),
        )
        assertEquals(state("2 questions", SessionLine.Tone.AMBER), SessionText.state(s, Status.NEEDS_YOU, listOf(two)))
        assertEquals(state("Needs you", SessionLine.Tone.AMBER), SessionText.state(s, Status.NEEDS_YOU, emptyList()))
        assertEquals(state("Done", SessionLine.Tone.GREEN), SessionText.state(s, Status.DONE, emptyList()))
        assertEquals(state("Stopped with an error", SessionLine.Tone.RED), SessionText.state(s, Status.FAILED, emptyList()))
        assertNull(SessionText.state(s, Status.IDLE, emptyList()))
        val busy = s.copy(activity = "Reading index.html")
        assertEquals(SessionLine.Part.Text("Reading index.html"), SessionText.state(busy, Status.WORKING, emptyList()))
        assertNull(SessionText.state(s.copy(activity = ""), Status.WORKING, emptyList()))
    }

    @Test
    fun `an ask answered in place shows what it would act on`() {
        assertEquals("rm -rf build", SessionText.subject(Sample.permission))
        assertEquals("Which colour?", SessionText.subject(Sample.question))
    }

    @Test
    fun `an ask reads in full, a tool with no question by its name`() {
        assertEquals("Wants to run rm -rf build", SessionText.ask(Sample.permission))
        assertEquals("Wants to use Deploy", SessionText.ask(request(ToolDetail.Other("Deploy"))))
        assertEquals("Wants to use Bash", SessionText.ask(request(ToolDetail.Other(""))))
        assertEquals("Needs approval", SessionText.want(request(ToolDetail.Unknown("new"))))
    }
}
