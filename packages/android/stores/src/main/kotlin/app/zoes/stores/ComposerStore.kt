package app.zoes.stores

import app.zoes.chat.Wizard
import app.zoes.chat.slash
import app.zoes.chat.splitImages
import app.zoes.client.DaemonConnection
import app.zoes.client.DaemonError
import app.zoes.wire.AgentCommands
import app.zoes.wire.AgentModel
import app.zoes.wire.AgentModels
import app.zoes.wire.AgentProviders
import app.zoes.wire.Caps
import app.zoes.wire.ClientMessage
import app.zoes.wire.Command
import app.zoes.wire.FilesFound
import app.zoes.wire.HelloOk
import app.zoes.wire.ProviderInfo
import app.zoes.wire.ServerMessage
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What one chat's composer offers, and how what it asked of the machine went. */
data class ComposerState(
    /** Null until the machine says what its agents can do. */
    val info: ProviderInfo? = null,
    val models: List<AgentModel> = emptyList(),
    val commands: List<Command> = emptyList(),
    /** What the last `@` search found. */
    val files: List<String> = emptyList(),
    /** Why the last send, change or answer went nowhere. */
    val notice: String? = null,
    /** The ask an answer is on its way to, until pocketd says it's resolved or the answer fails. */
    val answering: String? = null,
)

/** The composer's side of one chat: its lists, settings, answers and images. Used from `scope`'s thread only. */
class ComposerStore(
    private val agentId: String,
    private val connection: DaemonConnection,
    private val scope: CoroutineScope,
    private val hostId: String = "",
    private val drafts: Drafts = Drafts.None,
) {
    private val _state = MutableStateFlow(ComposerState())
    private var searching: Job? = null

    val state: StateFlow<ComposerState> = _state.asStateFlow()

    val images = Attachments(connection, scope)

    /** What was typed and not sent, for when the chat is opened again. */
    var draft = drafts[hostId, agentId]
        set(value) {
            if (value == field) return
            field = value
            drafts[hostId, agentId] = value
        }

    /** The answers so far to the ask last opened, by its id. */
    var wizard: Pair<String, Wizard>? = null

    /** Takes back a prompt that didn't go out: its images here, its text to the caller. */
    fun takeBack(prompt: String): String {
        val (text, paths) = splitImages(prompt)
        images.attachLanded(paths)
        return text
    }

    /** A session was started with `prompt`. If this chat's `/new` asked for it, the draft it kept goes. */
    fun startedNew(prompt: String?) {
        if (slash(draft) == "new" to prompt.orEmpty()) draft = ""
    }

    /** The chat is on screen with its machine there. */
    fun open(provider: String, hello: HelloOk) {
        _state.update { it.copy(notice = null, answering = null) }
        ask<AgentProviders>(ClientMessage.ListProviders) { list -> _state.update { it.copy(info = list.providers.firstOrNull { p -> p.id == provider }) } }
        if (hello.has(Caps.MODELS) && state.value.models.isEmpty()) {
            ask<AgentModels>(ClientMessage.ListModels(provider)) { list -> _state.update { it.copy(models = list.models) } }
        }
    }

    fun listCommands() = ask<AgentCommands>(ClientMessage.ListCommands(agentId)) { list -> _state.update { it.copy(commands = list.commands) } }

    fun search(tree: String, query: String) {
        searching?.cancel()
        searching = scope.launch {
            delay(120.milliseconds)
            val found = reply(ClientMessage.SearchFiles(tree, query, limit = 200)) as? FilesFound ?: return@launch
            _state.update { it.copy(files = found.paths) }
        }
    }

    fun say(notice: String?) = _state.update { it.copy(notice = notice) }

    fun set(model: String? = null, effort: String? = null, access: String? = null, options: Map<String, String>? = null) =
        tell(ClientMessage.Settings(agentId, model, effort, access, options))

    fun compact() = tell(ClientMessage.Compact(agentId))

    /** The ask stays open until pocketd says it's resolved, so an answer that fails can go again. */
    fun answer(requestId: String, decision: String, option: String? = null, message: String? = null, answers: Map<String, String>? = null) {
        if (state.value.answering == requestId) return
        _state.update { it.copy(answering = requestId, notice = null) }
        scope.launch {
            try {
                connection.request(ClientMessage.Resolve(requestId, decision, option, message, answers), PATIENCE)
            } catch (e: DaemonError) {
                _state.update { it.copy(notice = e.message, answering = it.answering.takeIf { id -> id != requestId }) }
            }
        }
    }

    /** The draft went, with its images. */
    fun sent() {
        images.clear()
        say(null)
    }

    private suspend fun reply(message: ClientMessage): ServerMessage? = try {
        connection.request(message, PATIENCE)
    } catch (_: DaemonError) {
        null
    }

    /** A failed read keeps the old list. */
    private inline fun <reified T : ServerMessage> ask(message: ClientMessage, crossinline take: (T) -> Unit) {
        scope.launch { (reply(message) as? T)?.let(take) }
    }

    private fun tell(message: ClientMessage) {
        say(null)
        scope.launch {
            try {
                connection.request(message)
            } catch (e: DaemonError) {
                say(e.message)
            }
        }
    }

    private companion object {
        /** How long a list or an answer may take on a slow link. */
        val PATIENCE = 1.minutes
    }
}
