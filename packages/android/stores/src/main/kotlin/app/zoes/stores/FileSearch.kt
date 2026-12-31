package app.zoes.stores

import app.zoes.client.DaemonError
import app.zoes.domain.FuzzyIndex
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SearchState(
    val query: String = "",
    val results: List<String> = emptyList(),
    val searching: Boolean = false,
    val failure: String? = null,
)

/**
 * The go-to-file sheet's search: what was found narrows at once as the query grows, and the machine is asked once the
 * typing pauses; only the answer to the latest query lands.
 */
class FileSearch(
    private val scope: CoroutineScope,
    private val delay: Duration = 120.milliseconds,
    private val fetch: suspend (String) -> List<String>,
) {
    private val _state = MutableStateFlow(SearchState())
    val state: StateFlow<SearchState> = _state.asStateFlow()
    private var asking: Job? = null

    /** Asks for the empty query's list (changed files first) at once. */
    fun start() = ask(Duration.ZERO)

    fun query(query: String) {
        if (query == _state.value.query) return
        _state.update {
            val narrowed = if (query.isEmpty()) it.results else FuzzyIndex(it.results).search(query, limit = it.results.size)
            it.copy(query = query, results = narrowed)
        }
        ask(delay)
    }

    private fun ask(wait: Duration) {
        asking?.cancel()
        val query = _state.value.query
        _state.update { it.copy(searching = true) }
        asking = scope.launch {
            delay(wait)
            try {
                val found = fetch(query)
                _state.update { it.copy(results = found, searching = false, failure = null) }
            } catch (e: DaemonError) {
                _state.update { it.copy(searching = false, failure = e.message) }
            }
        }
    }
}
