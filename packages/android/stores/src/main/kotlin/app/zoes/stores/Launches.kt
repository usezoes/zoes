package app.zoes.stores

import app.zoes.client.ConnectionEvent
import app.zoes.client.DaemonConnection
import app.zoes.client.DaemonError
import app.zoes.wire.AgentCreated
import app.zoes.wire.Checkout
import app.zoes.wire.ClientMessage
import app.zoes.wire.LaunchProgress
import app.zoes.wire.Project
import app.zoes.wire.ServerError
import app.zoes.wire.WorktreeCreated
import java.util.UUID
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Making a worktree and running its setup can take minutes. */
private val CREATE_TIMEOUT = 10.minutes

/** The sessions on their way on one machine, by the id each was started under. Used from `scope`'s thread only. */
class Launches(
    private val connection: DaemonConnection,
    private val scope: CoroutineScope,
    private val projects: () -> List<Project>,
    /** Takes what was typed for a session's chat before it had one. */
    private val onFollowUp: (agentId: String, text: String) -> Unit,
) {
    private val _all = MutableStateFlow<Map<String, Launch>>(emptyMap())
    val all: StateFlow<Map<String, Launch>> = _all.asStateFlow()

    fun on(event: ConnectionEvent) {
        val message = (event as? ConnectionEvent.Message)?.message
        if (message is LaunchProgress) all.value.forEach { (key, it) -> if (it.requestId == message.requestId) set(key) { reached(message) } }
        if (event is ConnectionEvent.Connected) all.value.filterValues { it.waiting }.keys.forEach(::run)
    }

    fun start(plan: LaunchPlan, draft: NewSessionDraft? = null): String {
        val key = newId()
        _all.update { it + (key to Launch(plan, requestId = key, draft = draft)) }
        run(key)
        return key
    }

    fun retry(key: String) {
        set(key) { again(newId()) }
        run(key)
    }

    /** The launch's screen was left with `text` typed for its chat. */
    fun leave(key: String, text: String) {
        set(key) { copy(followUp = text) }
        handOver(key)
    }

    private fun handOver(key: String) {
        val launch = all.value[key] ?: return
        if (launch.agentId != null && launch.followUp.isNotEmpty()) onFollowUp(launch.agentId, launch.followUp)
    }

    fun forget(key: String) = _all.update { it - key }

    /**
     * Runs what is left of a launch: its Local, then its worktree, then the agent in it. A dropped link leaves it
     * waiting, and it goes on under the same request id, which the machine joins or answers as it did the first.
     */
    private fun run(key: String) {
        scope.launch {
            try {
                set(key) { copy(waiting = false) }
                val launch = all.value[key] ?: return@launch
                var spec = launch.plan.spec
                launch.plan.local?.takeIf { !launch.madeLocal }?.let {
                    connection.request(it)
                    set(key) { copy(madeLocal = true) }
                }
                launch.plan.worktree?.let { wanted ->
                    val made = launch.madeTree ?: landed(wanted)
                        ?: (connection.request(wanted.copy(requestId = launch.requestId), CREATE_TIMEOUT) as WorktreeCreated).path
                    set(key) { copy(madeTree = made) }
                    spec = spec.copy(checkout = Checkout(worktree = made))
                }
                val created = connection.request(ClientMessage.Create(launch.requestId, spec), CREATE_TIMEOUT) as AgentCreated
                set(key) { copy(agentId = created.agentId) }
                handOver(key)
            } catch (e: DaemonError.Server) {
                set(key) { copy(error = e.error) }
            } catch (e: DaemonError.TimedOut) {
                set(key) { copy(error = ServerError(e.message.orEmpty()), unanswered = true) }
            } catch (_: DaemonError) {
                set(key) { copy(waiting = true) }
            }
        }
    }

    /** The worktree a new branch's create made though its reply was lost with the link: its folder has the name. */
    private fun landed(wanted: ClientMessage.CreateWorktree): String? {
        if (wanted.branch != null || wanted.pr != null) return null
        val project = projects().firstOrNull { it.path == wanted.project } ?: return null
        return project.worktrees.firstOrNull { !it.isMain && it.path.substringAfterLast('/') == wanted.name }?.path
    }

    private fun set(key: String, change: Launch.() -> Launch) = _all.update { all -> all[key]?.let { all + (key to it.change()) } ?: all }

    private fun newId() = UUID.randomUUID().toString()
}
