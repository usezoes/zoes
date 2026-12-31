package app.zoes.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private val working = Sample.agents[4]
private val zoes = SessionLine.Part.Project("zoes")

private fun card(id: String, status: Status, updated: Long) = Sidebar.Card(id, "", status, 0, updated)

private fun parts(place: SessionPlace?, inProject: Boolean) = SessionPlaces.parts(place, Status.IDLE, null, inProject)

class WorkspacesTest {
    @Test
    fun `working lists the sessions working now, the last to move first`() {
        val cards = listOf(
            card("run-old", Status.WORKING, 10),
            card("wait", Status.NEEDS_YOU, 5),
            card("run-new", Status.WORKING, 20),
        )
        assertEquals(listOf("run-new", "run-old"), Workspaces.working(cards))
    }

    @Test
    fun `Recent lists what isn't in Up next or working, the last to move first`() {
        val cards = listOf(
            card("old", Status.IDLE, 1),
            card("new", Status.IDLE, 3),
            card("run", Status.WORKING, 4),
            card("ask", Status.NEEDS_YOU, 5),
        )
        assertEquals(listOf("new", "old"), Workspaces.recent(cards, skipping = setOf("ask")))
    }

    @Test
    fun `a search needs every word, in any of a session's fields, whatever the case or accent`() {
        val fields = listOf("Réglages to SwiftData", "Lumen", "settings-swiftdata", "Claude Code")
        assertTrue(Workspaces.matches("lumen reglages", fields))
        assertTrue(Workspaces.matches("  ", fields))
        assertFalse(Workspaces.matches("lumen codex", fields))
    }

    @Test
    fun `a row names its project and branch, and leaves the project out in that project's own list`() {
        val place = SessionPlaces.place(working)
        assertEquals(listOf(zoes, SessionLine.Part.Text("calm-otter")), parts(place, inProject = false))
        assertEquals(listOf(SessionLine.Part.Branch("calm-otter")), parts(place, inProject = true))
        val own = SessionPlaces.place(Sample.agents[1])
        assertEquals(listOf(zoes), parts(own, inProject = false))
        assertEquals(listOf(SessionLine.Part.Local("Local")), parts(own, inProject = true))
        assertEquals(listOf(SessionLine.Part.Thread), parts(null, inProject = false))
    }

    @Test
    fun `a detached worktree goes by its folder`() {
        assertEquals("dark-mode", SessionPlaces.place(Sample.agents[8])?.branch)
    }

    @Test
    fun `a session in no project or in a scratch folder is a thread`() {
        assertNull(SessionPlaces.place(working.copy(project = null)))
        assertNull(SessionPlaces.place(working.copy(project = "")))
        assertNull(SessionPlaces.place(working.copy(cwd = "/home/a/.zoes/sessions/calm-otter", project = "calm-otter")))
    }

    @Test
    fun `what a session asks for takes the whole line, and Done leaves room for where it ran`() {
        val place = SessionPlaces.place(working)
        val ask = SessionLine.Part.State("Wants to run a command", SessionLine.Tone.AMBER)
        val done = SessionLine.Part.State("Done", SessionLine.Tone.GREEN)
        assertEquals(listOf(ask), SessionPlaces.parts(place, Status.NEEDS_YOU, ask, inProject = false))
        assertEquals(listOf(done, zoes), SessionPlaces.parts(place, Status.DONE, done, inProject = false).take(2))
    }
}
