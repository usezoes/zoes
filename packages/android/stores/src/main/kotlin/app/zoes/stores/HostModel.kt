package app.zoes.stores

import app.zoes.client.ConnectionEvent
import app.zoes.client.Credentials
import app.zoes.client.DaemonConnection
import app.zoes.client.DaemonError
import app.zoes.wire.AgentModel
import app.zoes.wire.AgentModels
import app.zoes.wire.AgentProviders
import app.zoes.wire.BranchList
import app.zoes.wire.ClientMessage
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient

private const val RETRY_SHOWN_MS = 700L

/** How many chats stay held once their screens are left. */
internal const val CHATS_KEPT = 6

/** One paired machine: its connection, what it last said, and the chats the phone has open on it. Used from `scope`'s thread only. */
class HostModel(val credentials: Credentials, private val scope: CoroutineScope, http: OkHttpClient, private val drafts: Drafts = Drafts.None) {
    private val connection = DaemonConnection(
        DaemonConnection.Config(credentials.host, credentials.deviceToken, credentials.clientId, credentials.machineName),
        scope,
        http,
    )
    private val _state = MutableStateFlow(HostState(offlineSince = System.currentTimeMillis()))
    private var retry: Job? = null
    private var retryStarted = 0L
    private val chats = mutableMapOf<String, ChatStore>()

    /** Chats whose screens were left, the oldest first. */
    private val released = mutableListOf<String>()
    private val composers = mutableMapOf<String, ComposerStore>()
    private val watched = mutableListOf<String>()

    /** The sessions on their way. */
    val launches = Launches(connection, scope, projects = { state.value.projects }, onFollowUp = { agentId, text -> composer(agentId).draft = text })

    val git = GitStore(connection, scope)

    val github = GitHubStore(connection, scope)
    val files = FilesStore(connection, scope)
    val skills = SkillsStore(connection, scope)

    /** The images of the session being set up. */
    val picked = Attachments(connection, scope)

    val id get() = credentials.deviceId
    val state: StateFlow<HostState> = _state.asStateFlow()

    fun start() {
        scope.launch {
            connection.events.collect { event ->
                _state.update { it.on(event) }
                if (event is ConnectionEvent.Closed && state.value.retrying) retryFailed()
                chats.values.forEach { it.on(event) }
                launches.on(event)
                git.on(event)
                github.on(event)
                files.on(event)
                skills.on(event)
            }
        }
        connection.start()
    }

    fun stop() = connection.stop()

    fun reconnectNow() = connection.reconnectNow()

    /** A dial the user asked for, shown as one until it lands or fails. */
    fun retry() {
        if (state.value.retrying || state.value.online || state.value.link is Link.Ended) return
        _state.update { it.copy(retrying = true) }
        retryStarted = System.currentTimeMillis()
        connection.reconnectNow()
    }

    /** A machine that refuses at once would drop the retry before it's seen, as if the tap did nothing. */
    private fun retryFailed() {
        retry?.cancel()
        retry = scope.launch {
            delay(retryStarted + RETRY_SHOWN_MS - System.currentTimeMillis())
            _state.update { it.copy(retrying = false) }
        }
    }

    /** Stops showing the dial the user asked for; the link goes on dialing by itself. */
    fun cancelRetry() {
        retry?.cancel()
        _state.update { it.copy(retrying = false) }
    }

    fun chat(agentId: String): ChatStore = chats.getOrPut(agentId) {
        val agent = state.value.agent(agentId)
        ChatStore(agentId, connection, scope, resets = agent?.resets ?: 0, working = agent?.let(::onTurn) ?: false).also { if (state.value.online) it.load() }
    }

    /** Keeps the chats in `open`, those on the stack, and the last few left, so one opened again shows what it held at once. */
    fun keepChats(open: Set<String>) {
        released.removeAll { it in open }
        released += chats.keys - open - released.toSet()
        released.dropLast(CHATS_KEPT).filterNot { chats.getValue(it).unsent }.forEach {
            chats -= it
            released -= it
        }
    }

    fun composer(agentId: String): ComposerStore = composers.getOrPut(agentId) { ComposerStore(agentId, connection, scope, id, drafts) }

    /** `agentId`'s chat came on screen, which tells the machine what the user has seen. */
    fun watch(agentId: String) {
        watched += agentId
        view(front = true)
    }

    /** It left the screen, or with `front` false the app left the front. One chat pushed over another comes before the other goes. */
    fun unwatch(agentId: String, front: Boolean) {
        watched -= agentId
        view(front)
    }

    private fun view(front: Boolean) {
        val agentIds = watched.toList()
        scope.launch {
            try {
                connection.send(ClientMessage.View(agentIds, front))
            } catch (_: DaemonError) {
                // Offline: the next hello starts from nothing on screen, and the open chat says so again.
            }
        }
    }

    /** @throws DaemonError */
    suspend fun resolve(requestId: String, decision: String, option: String? = null) {
        connection.request(ClientMessage.Resolve(requestId, decision, option))
    }

    /** @throws DaemonError */
    suspend fun close(agentId: String) {
        connection.request(ClientMessage.Close(agentId))
    }

    /** @throws DaemonError */
    suspend fun refresh() {
        val list = connection.request(ClientMessage.ListAgents)
        _state.update { it.on(ConnectionEvent.Message(list)) }
    }

    /** @throws DaemonError */
    suspend fun providers(): AgentProviders = connection.request(ClientMessage.ListProviders) as AgentProviders

    /** @throws DaemonError */
    suspend fun models(provider: String): List<AgentModel> = (connection.request(ClientMessage.ListModels(provider), 1.minutes) as AgentModels).models

    /** @throws DaemonError */
    suspend fun branches(tree: String): BranchList = connection.request(ClientMessage.ListBranches(tree)) as BranchList
}
