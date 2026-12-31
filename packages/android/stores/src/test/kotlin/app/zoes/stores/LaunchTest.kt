package app.zoes.stores

import app.zoes.chat.prompt
import app.zoes.stores.LaunchRow.Mark
import app.zoes.wire.Checkout
import app.zoes.wire.LaunchProgress
import app.zoes.wire.LaunchSpec
import app.zoes.wire.NewWorktree
import app.zoes.wire.Project
import app.zoes.wire.ServerError
import org.junit.Assert.assertEquals
import org.junit.Test

class LaunchTest {
    private fun launch(checkout: Checkout = Checkout(new = NewWorktree("otter"))) =
        Launch(LaunchPlan(LaunchSpec("/p", checkout, "claude", "edits", plan = false)), requestId = "r")

    private fun Launch.reached(vararg steps: String) = steps.fold(this) { it, step -> it.reached(LaunchProgress("r", step)) }

    private fun marks(launch: Launch) = LaunchRow.of(launch).map { it.mark }

    @Test
    fun `a launch lists its steps done, the one running, and those the machine has still to do`() {
        assertEquals(List(2) { Mark.DONE } + Mark.RUNNING + List(4) { Mark.LATER }, marks(launch().reached("prepare", "verify", "fetch")))
        assertEquals("Asking your machine", LaunchRow.of(launch()).first().label)
    }

    @Test
    fun `home lists a launch by its prompt and step until its agent is there`() {
        val asked = launch()
        val named = asked.copy(plan = asked.plan.copy(spec = asked.plan.spec.copy(prompt = "Fix it\nplease")))
        val rows = startingRows(
            mapOf(
                "a" to asked, "b" to named.reached("prepare", "worktree"), "c" to asked.reached("prepare", "agent"), "d" to asked.copy(waiting = true),
                "e" to asked.reached("prepare").copy(error = ServerError("No such project")), "f" to asked.copy(agentId = "a1"),
            ),
            listOf(Project("/p", "shop", emptyList())),
        )
        assertEquals(listOf("a", "b", "c", "d", "e"), rows.map { it.id })
        assertEquals(listOf("New session", "Fix it"), rows.take(2).map { it.title })
        assertEquals("New session", asked.copy(plan = asked.plan.copy(spec = asked.plan.spec.copy(prompt = prompt("", listOf("/tmp/a.png"))))).title)
        assertEquals(listOf("Asking your machine…", "Creating git worktree…", "Starting Claude…", "Waiting for your machine…", "No such project"), rows.map { it.doing })
        assertEquals(listOf("e"), rows.filter { it.failed }.map { it.id })
        assertEquals(setOf<String?>("shop"), rows.map { it.project }.toSet())
    }

    @Test
    fun `a step reported again only updates its note`() {
        val launch = launch().reached("prepare", "fetch").reached(LaunchProgress("r", "fetch", "Couldn't fetch"))
        assertEquals(listOf(null, "Couldn't fetch"), launch.steps.map { it.note })
    }

    @Test
    fun `a failed launch gives its reason on the step that failed, or on the first row when none ran`() {
        val failed = LaunchRow.of(launch().reached("prepare", "verify").copy(error = ServerError("Couldn't create the worktree", detail = "fatal: already checked out")))
        assertEquals(LaunchRow("Checking branch name", Mark.FAILED, "fatal: already checked out"), failed[1])
        assertEquals(LaunchRow("Asking your machine", Mark.FAILED, "Mac unreachable"), LaunchRow.of(launch().copy(error = ServerError("Mac unreachable", detail = ""))).first())
    }

    @Test
    fun `a dropped link shows it waiting for the machine`() {
        val rows = LaunchRow.of(launch().reached("prepare", "verify").copy(waiting = true))
        assertEquals(LaunchRow("Waiting for your machine…", Mark.RUNNING), rows[2])
        assertEquals(listOf(Mark.DONE, Mark.DONE), rows.take(2).map { it.mark })
    }

    @Test
    fun `an existing place takes only the agent's steps, as does trying again in the worktree it made`() {
        assertEquals(listOf("Preparing", "Starting agent"), LaunchRow.of(launch(Checkout(worktree = "/p")).reached("prepare")).map { it.label })
        val made = launch().copy(madeTree = "/p.worktrees/otter")
        assertEquals(7, LaunchRow.of(made.reached("prepare")).size)
        assertEquals(listOf("Preparing", "Starting agent"), LaunchRow.of(made.again("r2").reached("prepare")).map { it.label })
    }

    @Test
    fun `its bar names the worktree it makes, or the project's Local`() {
        val project = Project("/p", "Ferry", emptyList())
        assertEquals("otter", launch().placeIn(project))
        assertEquals("Ferry · Local", launch(Checkout(local = "l1")).placeIn(project))
    }

    @Test
    fun `a launch the machine never answered is tried again under the same id, a refused one under a new id`() {
        val refused = launch().copy(error = ServerError("No claude here"))
        assertEquals("r2", refused.again("r2").requestId)
        val again = refused.copy(unanswered = true).again("r2")
        assertEquals("r", again.requestId)
        assertEquals("r3", again.copy(error = ServerError("No claude here")).again("r3").requestId)
    }
}
