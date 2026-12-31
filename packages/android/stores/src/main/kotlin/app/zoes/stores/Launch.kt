package app.zoes.stores

import app.zoes.chat.splitImages
import app.zoes.domain.AgentName
import app.zoes.domain.StartingRow
import app.zoes.wire.LaunchProgress
import app.zoes.wire.Project
import app.zoes.wire.ServerError

/** A session on its way: what was asked for, and how far the machine got. */
data class Launch(
    val plan: LaunchPlan,
    /** The id its requests go out with; a new one only after the machine answered the last with an error. */
    val requestId: String,
    val steps: List<Step> = emptyList(),
    val error: ServerError? = null,
    /** No answer came in time, so the machine may still be at it: asked under the same id, it joins that instead of starting another. */
    val unanswered: Boolean = false,
    /** The link dropped mid-launch; it goes on once the machine is back. */
    val waiting: Boolean = false,
    /** The Local and worktree made before a later step failed, so trying again starts there. */
    val madeLocal: Boolean = false,
    val madeTree: String? = null,
    /** It was tried again in the worktree it made, so the machine runs only the agent's steps. */
    val agentOnly: Boolean = false,
    val agentId: String? = null,
    /** The choices it was made from, to go back to. */
    val draft: NewSessionDraft? = null,
    /** What was typed for its chat while it started, kept once its screen is left. */
    val followUp: String = "",
) {
    val title: String get() = splitImages(plan.spec.prompt.orEmpty()).first.lineSequence().first().trim().ifEmpty { "New session" }

    /** What stopped it, or what it is at. */
    val doing: String get() = when {
        error != null -> error.message
        waiting -> "Waiting for your machine…"
        steps.isEmpty() -> "Asking your machine…"
        steps.last().name == "agent" -> "Starting ${AgentName.label(plan.spec.provider)}…"
        else -> LaunchRow.label(steps.last().name) + "…"
    }

    data class Step(val name: String, val note: String? = null)

    /** `agent.create` and `worktree.create` both report the step they are on; one they repeat only updates its note. */
    fun reached(progress: LaunchProgress): Launch {
        val step = Step(progress.step, progress.note)
        return copy(steps = if (steps.lastOrNull()?.name == step.name) steps.dropLast(1) + step else steps + step)
    }

    fun again(newId: String): Launch =
        copy(requestId = if (unanswered) requestId else newId, steps = emptyList(), error = null, unanswered = false, waiting = false, agentOnly = madeTree != null)

    /** The branch or worktree it starts in, for the bar over it. */
    fun placeIn(project: Project?): String {
        plan.worktree?.let { w -> return w.branch ?: w.pr?.let { "PR #$it" } ?: w.name }
        val checkout = plan.spec.checkout
        checkout.new?.let { return it.name.orEmpty() }
        return listOfNotNull(project?.name, "Local").joinToString(" · ")
    }
}

/** Home's rows of the sessions on their way, oldest first. */
fun startingRows(launches: Map<String, Launch>, projects: List<Project>): List<StartingRow> = launches.filterValues { it.agentId == null }.map { (key, it) ->
    StartingRow(key, it.title, it.doing, failed = it.error != null, project = projects.firstOrNull { p -> p.path == it.plan.spec.project }?.name)
}

/** A line of a launch's steps: what it says, a note the machine sent with it, and where it stands. */
data class LaunchRow(val label: String, val mark: Mark, val note: String? = null) {
    enum class Mark { DONE, RUNNING, FAILED, LATER }

    companion object {
        /** Done ones, the running one, and those still to come in the machine's order. */
        fun of(launch: Launch): List<LaunchRow> {
            val failed = launch.error != null
            val reason = launch.error?.let { it.detail?.ifEmpty { null } ?: it.message }
            val rows = launch.steps.mapIndexed { i, step ->
                val last = i == launch.steps.lastIndex
                val mark = if (!last || launch.waiting && !failed) Mark.DONE else if (failed) Mark.FAILED else Mark.RUNNING
                LaunchRow(label(step.name), mark, if (mark == Mark.FAILED) reason else step.note)
            }
            val now = when {
                launch.waiting -> LaunchRow("Waiting for your machine…", Mark.RUNNING)
                rows.isEmpty() -> LaunchRow("Asking your machine", if (failed) Mark.FAILED else Mark.RUNNING, reason)
                else -> null
            }
            val order = order(launch)
            val at = order.indexOf(launch.steps.lastOrNull()?.name)
            val left = if (at < 0) emptyList() else order.drop(at + 1)
            return rows + listOfNotNull(now) + left.map { LaunchRow(label(it), Mark.LATER) }
        }

        private val everyStep = listOf("prepare", "verify", "fetch", "worktree", "copy", "setup", "agent")

        private fun order(launch: Launch): List<String> {
            val makesTree = launch.plan.worktree != null || launch.plan.spec.checkout.new != null
            return if (makesTree && !launch.agentOnly) everyStep else listOf("prepare", "agent")
        }

        internal fun label(step: String): String = when (step) {
            "prepare" -> "Preparing"
            "verify" -> "Checking branch name"
            "fetch" -> "Fetching latest changes"
            "worktree" -> "Creating git worktree"
            "copy" -> "Copying configuration"
            "setup" -> "Setting up"
            "agent" -> "Starting agent"
            else -> step.replaceFirstChar { it.uppercaseChar() }
        }
    }
}
