package app.zoes.stores

import app.zoes.chat.Held
import app.zoes.chat.Queue
import app.zoes.chat.Queued
import app.zoes.chat.Row
import app.zoes.chat.Session
import app.zoes.chat.Transcript
import app.zoes.chat.onTurn
import app.zoes.chat.skipsQueue
import app.zoes.chat.spawnedUnder
import app.zoes.client.ConnectionEvent
import app.zoes.client.DaemonConnection
import app.zoes.client.DaemonError
import app.zoes.wire.AgentList
import app.zoes.wire.AgentStatus
import app.zoes.wire.AgentStream
import app.zoes.wire.AgentSummary
import app.zoes.wire.AgentTimeline
import app.zoes.wire.AgentUpdate
import app.zoes.wire.ClientMessage
import app.zoes.wire.Limits
import app.zoes.wire.TimelineItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** One chat as its screen draws it. */
data class ChatState(
    /** The first page came; until then an empty transcript says nothing. */
    val loaded: Boolean = false,
    val transcript: Transcript = Transcript(),
    val rows: List<Row> = emptyList(),
    /** Each row's stable id, alongside `rows`. */
    val ids: List<String> = emptyList(),
    val hasOlder: Boolean = false,
    /** `Row.Pending(i)` draws `outgoing[i]`. */
    val outgoing: List<Outgoing> = emptyList(),
    /** Why the timeline didn't load. */
    val problem: String? = null,
    /** The agent is on a turn, or about to be: a send goes into it. */
    val busy: Boolean = false,
    /** A stop is on its way. */
    val stopping: Boolean = false,
    /** Prompts held until the turn ends, and whether they wait for the user instead. */
    val queue: List<Queued> = emptyList(),
    val paused: Boolean = false,
    /** Prompts sent that began a turn, and those sent into one underway, but for the ones dropped since. */
    val sends: Int = 0,
    val steers: Int = 0,
)

/** One agent's timeline, folded into rows, and the prompts sent into it. Used from `scope`'s thread only. */
class ChatStore(
    val agentId: String,
    private val connection: DaemonConnection,
    private val scope: CoroutineScope,
    /** The agent's timeline clears so far; when it moves, held items are stale. */
    private var resets: Int = 0,
    /** The agent is on a turn, by its status. */
    private var working: Boolean = false,
) {
    private var held = Held()
    private val session = Session()
    private var outgoing = emptyList<Outgoing>()
    private var queue = Queue()
    private var nextKey = 0
    private var sends = 0
    private var steers = 0
    private var loading = false

    /** The newest page came since the link was last made. Until then `heldAtDrop` is the newest seq held before it dropped. */
    private var caughtUp = false
    private var heldAtDrop: Int? = null
    private var wasOnTurn = working
    private var idleSince = 0L

    /** The chat opens in the place of the screen its session started on, with the first prompt where that had it: at the top. */
    var opensOnPrompt = false

    /** That screen's composer had the keyboard, which the chat's takes over. */
    var opensTyping = false

    /** The main agent's call whose details the chat opens once it shows: the one a sub-agent was left from. */
    var revealing: String? = null

    /** `callId` is a sub-agent's, however deep. */
    fun reveal(callId: String) {
        revealing = spawnedUnder(state.value.transcript, callId)
    }

    /** Moves when the timeline is cleared, so a page asked for before then is dropped when it comes. */
    private var cleared = 0
    private var problem: String? = null
    private val _state = MutableStateFlow(ChatState())

    val state: StateFlow<ChatState> = _state.asStateFlow()

    /** Prompts not yet the machine's, which only this store has. */
    val unsent: Boolean get() = outgoing.isNotEmpty() || queue.waiting.isNotEmpty()

    fun on(event: ConnectionEvent) {
        when (event) {
            is ConnectionEvent.Connected -> load()
            is ConnectionEvent.Message -> when (val message = event.message) {
                is AgentStream -> if (message.agentId == agentId) take(held.stream(message.item), listOf(message.item))
                is AgentUpdate -> sync(message.agent)
                // What an update said while the phone was away comes only in the list after hello.
                is AgentList -> message.agents.forEach(::sync)
                else -> Unit
            }
            is ConnectionEvent.Closed -> {
                if (heldAtDrop == null) heldAtDrop = held.items.lastOrNull()?.seq
                caughtUp = false
            }
        }
    }

    private fun sync(agent: AgentSummary) {
        if (agent.id != agentId) return
        val now = agent.resets ?: 0
        val was = working
        working = onTurn(agent)
        if (now == resets) {
            if (working != was) publish()
            return
        }
        resets = now
        cleared++
        held = Held()
        heldAtDrop = null
        caughtUp = false
        loading = false
        problem = null
        publish()
        load()
    }

    /** Asks for the newest page; what's held stays on screen meanwhile. */
    fun load() {
        if (loading) return
        loading = true
        val asked = cleared
        scope.launch {
            try {
                val after = heldAtDrop ?: held.items.lastOrNull()?.seq
                val page = newestPage()
                if (asked != cleared) return@launch
                problem = null
                heldAtDrop = null
                caughtUp = true
                take(held.page(page, older = false, after = after), page.items)
            } catch (e: DaemonError) {
                if (asked != cleared) return@launch
                problem = e.message
                publish()
            } finally {
                if (asked == cleared) loading = false
            }
        }
    }

    private suspend fun newestPage(): AgentTimeline {
        val ask = ClientMessage.Timeline(agentId, limit = Limits.TIMELINE_PAGE)
        return try {
            connection.request(ask)
        } catch (e: DaemonError) {
            if (e is DaemonError.Closed || e is DaemonError.Offline) throw e
            connection.request(ask)
        } as AgentTimeline
    }

    /** Asks for the page before the oldest item held, when the top of the list is reached. */
    fun loadOlder() {
        val oldest = held.items.firstOrNull()?.seq
        if (loading || !held.hasOlder || oldest == null) return
        loading = true
        val asked = cleared
        scope.launch {
            try {
                val page = connection.request(ClientMessage.Timeline(agentId, beforeSeq = oldest, limit = Limits.TIMELINE_PAGE)) as AgentTimeline
                if (asked == cleared) take(held.page(page, older = true), emptyList())
            } catch (_: DaemonError) {
                // The top row asks again the next time it comes on screen.
            } finally {
                if (asked == cleared) loading = false
            }
        }
    }

    /**
     * Sends a prompt; it shows under the transcript at once. Into a turn underway it goes now, unless `later` holds it for the
     * turn's end; behind a stop it always waits. False for an empty one.
     */
    fun send(text: String, later: Boolean = false): Boolean {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return false
        if (busy() && (later || queue.stopping) && !skipsQueue(trimmed)) {
            queue = queue.add(Queued(nextKey++, trimmed))
            publish()
        } else {
            deliver(trimmed)
        }
        return true
    }

    private fun deliver(text: String) {
        val sent = Outgoing(nextKey++, text, System.currentTimeMillis(), afterSeq = if (caughtUp) held.items.lastOrNull()?.seq ?: -1 else null, steered = busy())
        outgoing += sent
        if (sent.steered) steers++ else sends++
        publish()
        scope.launch {
            val failure = try {
                connection.request(ClientMessage.Prompt(agentId, text))
                null
            } catch (e: DaemonError) {
                e.message ?: "It wasn't sent"
            }
            if (failure != null) queue = queue.copy(refused = true)
            // A command may echo nothing, so the machine taking it is all there is to wait for.
            if (failure == null && isCommand(text)) drop(sent.key)
            else outgoing = outgoing.map { if (it.key == sent.key) it.copy(acked = failure == null, failure = failure) else it }
            publish()
            if (failure != null) return@launch
            while (outgoing.any { it.key == sent.key }) {
                val left = graceLeft(sent, idleSince, onTurn(session.transcript, working), System.currentTimeMillis())
                if (left <= 0) break
                delay(left)
            }
            outgoing = outgoing.map { if (it.key == sent.key) it.copy(failure = "It wasn't delivered") else it }
            publish()
        }
    }

    /** Lets the queue go on past the stop or the failure it waits behind. */
    fun resume() {
        queue = queue.resume(session.transcript)
        publish()
    }

    /** Sends a held prompt into the turn now. */
    fun steer(key: Int) = unqueue(key)?.let(::deliver)

    /** Takes a held prompt out unsent, handing back its text. */
    fun unqueue(key: Int): String? {
        val text = queue.waiting.firstOrNull { it.key == key }?.text
        queue = queue.without(key)
        publish()
        return text
    }

    /** Takes a prompt that didn't go out, handing back its text. */
    fun retry(key: Int): String? {
        val text = outgoing.firstOrNull { it.key == key && it.failure != null }?.text ?: return null
        discard(key)
        return text
    }

    fun discard(key: Int) {
        drop(key)
        publish()
    }

    private fun drop(key: Int) {
        val gone = outgoing.firstOrNull { it.key == key } ?: return
        outgoing -= gone
        if (gone.steered) steers-- else sends--
    }

    fun interrupt() {
        queue = queue.copy(stopping = true)
        publish()
        scope.launch {
            try {
                connection.request(ClientMessage.Interrupt(agentId))
                delay(Queue.STOP_MS)
            } catch (_: DaemonError) {
                // The turn goes on, so the button offers the stop again.
            }
            if (!queue.stopping) return@launch
            queue = queue.stopped(session.transcript)
            publish()
        }
    }

    /** Stops the sub-agents that outlived their turn. */
    fun stopBackground() {
        scope.launch {
            try {
                connection.request(ClientMessage.Interrupt(agentId))
            } catch (_: DaemonError) {
                // They stay in the tray, where Stop all can be pressed again.
            }
        }
    }

    private fun busy() = outgoing.any { it.failure == null } || onTurn(session.transcript, working)

    private fun take(next: Held, arrived: List<TimelineItem>) {
        if (outgoing.isNotEmpty()) {
            // A page after a reconnect repeats items already held, and an echo settles a send once.
            val known = held.items.mapTo(HashSet()) { it.id }
            val before = outgoing.size
            outgoing = arrived.filter { it.id !in known }.fold(outgoing, ::settle)
            if (outgoing.size < before) queue = queue.copy(refused = false)
        }
        held = next
        publish()
    }

    private fun publish() {
        session.update(held.items, pending = outgoing.size, sending = outgoing.any { it.sending })
        val transcript = session.transcript
        val onTurn = onTurn(transcript, working)
        if (wasOnTurn && !onTurn) idleSince = System.currentTimeMillis()
        wasOnTurn = onTurn
        if (queue.stopping && !onTurn) {
            val beaten = outgoing.filter { it.steered && it.acked && it.failure == null }
            if (beaten.isNotEmpty() || !busy()) {
                beaten.forEach { drop(it.key) }
                queue = queue.stopped(transcript, beaten.map { Queued(it.key, it.text) })
                return publish()
            }
        }
        val next = if (held.loaded && !busy()) queue.next(transcript) else null
        if (next != null) {
            queue = queue.without(next.key)
            return deliver(next.text)
        }
        _state.value = ChatState(
            held.loaded, transcript, session.rows, session.ids, held.hasOlder, outgoing, problem, busy(), queue.stopping, queue.waiting, queue.paused(transcript),
            sends, steers,
        )
    }
}

/** An agent asking the user is still on its turn. */
internal fun onTurn(agent: AgentSummary): Boolean = agent.attached && (agent.status == AgentStatus.WORKING || agent.status == AgentStatus.NEEDS_YOU)
