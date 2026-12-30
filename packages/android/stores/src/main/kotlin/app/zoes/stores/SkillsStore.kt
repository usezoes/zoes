package app.zoes.stores

import app.zoes.client.ConnectionEvent
import app.zoes.client.DaemonConnection
import app.zoes.client.DaemonError
import app.zoes.wire.ClientMessage
import app.zoes.wire.Command
import app.zoes.wire.SkillsList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What a new session's `/` lists, by its provider and project. Used from `scope`'s thread only. */
class SkillsStore(private val connection: DaemonConnection, private val scope: CoroutineScope) {
    private val _lists = MutableStateFlow(emptyMap<Pair<String, String>, List<Command>>())
    val lists: StateFlow<Map<Pair<String, String>, List<Command>>> = _lists.asStateFlow()

    /** The machine may answer twice, so both answers are taken off the events. */
    fun list(provider: String, project: String) {
        scope.launch {
            try {
                connection.send(ClientMessage.ListSkills(provider, project))
            } catch (_: DaemonError) {
                // Offline: the menu keeps what it had.
            }
        }
    }

    fun on(event: ConnectionEvent) {
        val list = (event as? ConnectionEvent.Message)?.message as? SkillsList ?: return
        _lists.update { it + ((list.provider to list.project) to list.commands) }
    }
}
