package app.zoes.domain

import app.zoes.wire.AgentSummary
import app.zoes.wire.PermissionRequest
import app.zoes.wire.ToolDetail
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private fun groups(
    agents: List<AgentSummary> = Sample.agents,
    requests: List<PermissionRequest> = emptyList(),
    query: String = "",
    project: String? = null,
    byProject: Boolean = false,
    scope: HomeScope = project?.let(HomeScope::Project) ?: HomeScope.All,
    starting: List<StartingRow> = emptyList(),
) = homeGroups(agents, requests, query, scope, Sample.NOW, byProject, starting)

private fun ids(groups: List<HomeGroup>) = groups.map { group -> group.kind to group.rows.map { it.id } }

private fun row(groups: List<HomeGroup>, id: String) = groups.flatMap { it.rows }.first { it.id == id }

private val HomeRow.detail get() = line.parts.joinToString(" · ") { it.text }

class HomeSectionsTest {
    @Test
    fun `home lists what waits for the user, what works, and the rest by last move`() {
        assertEquals(
            listOf(
                HomeGroup.Kind.UP_NEXT to listOf("a-needs-old", "a-needs", "a-failed", "a-done"),
                HomeGroup.Kind.WORKING to listOf("a-working", "a-compacting", "a-goal"),
                HomeGroup.Kind.RECENT to listOf("a-detached", "a-chat", "a-idle"),
            ),
            ids(groups()),
        )
        assertEquals(listOf("Up next", "Working", "Recent"), groups().map { it.kind.title })
    }

    @Test
    fun `each session in a project's scope shows in one group, and an empty scope in none`() {
        val cards = listOf(
            Sidebar.Card("idle", "", Status.IDLE, 0, 1),
            Sidebar.Card("run", "", Status.WORKING, 0, 2),
            Sidebar.Card("done", "", Status.DONE, 0, 3),
            Sidebar.Card("elsewhere", "", Status.NEEDS_YOU, 0, 4),
        )
        assertEquals(
            SessionGroups(listOf("done"), listOf("run"), listOf("idle")),
            SessionGroups(listOf("elsewhere", "done"), cards, setOf("idle", "run", "done")),
        )
        assertEquals(SessionGroups(emptyList(), emptyList(), emptyList()), SessionGroups(listOf("elsewhere"), cards, emptySet()))
    }

    @Test
    fun `empty groups are hidden`() {
        assertEquals(listOf(HomeGroup.Kind.WORKING), groups(listOf(Sample.agents[4])).map { it.kind })
        assertTrue(groups(emptyList()).isEmpty())
    }

    @Test
    fun `one project keeps only its sessions`() {
        assertEquals(
            listOf(HomeGroup.Kind.RECENT to listOf("a-detached", "a-idle")),
            ids(groups(project = "website")),
        )
        assertTrue(groups(project = "nothing").isEmpty())
    }

    @Test
    fun `a session on its way counts as working, in its project's scope, until a search`() {
        val start = StartingRow("l1", "Fix it", "Asking your machine…", failed = false, project = "zoes")
        fun shown(groups: List<HomeGroup>) = groups.filter { it.starting.isNotEmpty() }.map { it.title to it.count - it.rows.size }
        assertEquals(listOf("Working" to 1), shown(groups(emptyList(), starting = listOf(start))))
        assertEquals(listOf("Working" to 1), shown(groups(project = "zoes", starting = listOf(start))))
        assertEquals(emptyList<Any>(), shown(groups(project = "website", starting = listOf(start))))
        assertEquals(emptyList<Any>(), shown(groups(scope = HomeScope.Threads, starting = listOf(start))))
        assertEquals(emptyList<Any>(), shown(groups(query = "fix", starting = listOf(start))))
        assertEquals(listOf("zoes" to 1), shown(groups(byProject = true, starting = listOf(start))))
        assertEquals(listOf("Threads" to 1), shown(groups(emptyList(), byProject = true, starting = listOf(start.copy(project = null)))))
    }

    @Test
    fun `a search finds sessions by title, project, branch and agent`() {
        assertEquals(listOf(HomeGroup.Kind.WORKING to listOf("a-working")), ids(groups(query = "commit GRAPH")))
        assertEquals(listOf(HomeGroup.Kind.RECENT to listOf("a-detached", "a-idle")), ids(groups(query = "website")))
        assertEquals(listOf("a-failed", "a-goal"), groups(query = "fix/login").flatMap { it.rows }.map { it.id })
        assertEquals(listOf("a-idle"), groups(query = "codex").flatMap { it.rows }.map { it.id })
        assertEquals(listOf("a-idle"), groups(query = "website codex").flatMap { it.rows }.map { it.id })
        assertTrue(groups(query = "website graph").isEmpty())
        assertEquals(10, groups(query = "  ").sumOf { it.rows.size })
    }

    @Test
    fun `a row says what it wants, where it runs and how long ago it moved`() {
        val all = groups(requests = listOf(Sample.permission))
        val needs = row(all, "a-needs")
        assertEquals("Approve the migration", needs.title)
        assertEquals("claude", needs.provider)
        assertEquals("Wants to run a command", needs.detail)
        assertEquals("3m", needs.time)
        assertEquals("Stopped with an error", row(all, "a-failed").detail)
        assertEquals("Done · zoes", row(all, "a-done").detail)
        assertEquals("zoes · calm-otter", row(all, "a-working").detail)
        assertTrue(row(all, "a-working").working)
        assertEquals("2h", row(all, "a-idle").time)
        assertTrue(row(all, "a-chat").line.pinned)
        assertEquals("fix/login", row(groups(project = "zoes"), "a-goal").detail)
    }

    @Test
    fun `an untitled session reads New session, and is found by it`() {
        val untitled = listOf(Sample.agents[4].copy(title = ""))
        assertEquals("New session", row(groups(untitled, query = "new sess"), "a-working").title)
    }

    @Test
    fun `a delegated question stays with the original project when filtered or searched`() {
        val root = Sample.agents[4]
        val child = Sample.agents[5].copy(parent = root.id, relationship = "subagent")
        val question = Sample.agents[0].copy(parent = child.id, relationship = "subagent", project = "website")
        val agents = listOf(root, child, question)
        val expected = listOf(HomeGroup.Kind.UP_NEXT to listOf(question.id), HomeGroup.Kind.WORKING to listOf(root.id))
        assertEquals(expected, ids(groups(agents)))
        assertEquals(expected, ids(groups(agents, project = "zoes")))
        assertEquals(expected, ids(groups(agents, query = "zoes")))
        assertEquals(listOf("zoes"), projectsOf(agents))
    }

    @Test
    fun `a thread keeps its delegated question after the chat that started the thread closes`() {
        val thread = Sample.agents[4].copy(parent = "closed", relationship = "subagent", project = null)
        val question = Sample.agents[0].copy(parent = thread.id, relationship = "subagent")
        val all = groups(listOf(thread, question))
        assertEquals(listOf(HomeGroup.Kind.UP_NEXT to listOf(question.id), HomeGroup.Kind.WORKING to listOf(thread.id)), ids(all))
        assertEquals("Thread", row(all, thread.id).detail)
        assertTrue(projectsOf(listOf(thread, question)).isEmpty())
    }

    @Test
    fun `the project filter names each project that has a session once, by name`() {
        assertEquals(listOf("website", "zoes"), projectsOf(Sample.agents))
    }

    @Test
    fun `grouped by project, each project holds its sessions in the order their status gives, and threads come last`() {
        val thread = Sample.agents[9].copy(id = "a-thread", project = null)
        val all = groups(Sample.agents + thread, byProject = true)
        assertEquals(listOf("website", "zoes", "Threads"), all.map { it.title })
        assertEquals(listOf("a-detached", "a-idle"), all[0].rows.map { it.id })
        assertEquals(listOf("a-needs-old", "a-needs", "a-failed", "a-done", "a-working", "a-compacting", "a-goal", "a-chat"), all[1].rows.map { it.id })
        assertEquals("calm-otter", row(all, "a-working").detail)
    }

    @Test
    fun `the scope picker counts what each choice would show`() {
        val choices = scopeChoices(Sample.agents)
        assertEquals(listOf("All projects", "website", "zoes", "Threads"), choices.map { it.name })
        assertEquals(listOf("4 up next · 10 sessions", "2 sessions", "4 up next · 8 sessions", "No sessions"), choices.map { it.detail })
    }

    @Test
    fun `a read is answered from the list, and a command is not`() {
        val read = Sample.permission.copy(detail = ToolDetail.Read("/etc/hosts"), options = null)
        assertEquals(read, row(groups(requests = listOf(read)), "a-needs").ask)
        assertNull(row(groups(requests = listOf(Sample.permission)), "a-needs").ask)
        assertNull(row(groups(requests = listOf(read.copy(options = Sample.permission.options))), "a-needs").ask)
        assertNull(row(groups(requests = listOf(read.copy(detail = ToolDetail.Read("/" + "a".repeat(200))))), "a-needs").ask)
    }
}
