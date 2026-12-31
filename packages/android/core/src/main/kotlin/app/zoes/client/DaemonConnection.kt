package app.zoes.client

import app.zoes.wire.Caps
import app.zoes.wire.ClientFrame
import app.zoes.wire.ClientMessage
import app.zoes.wire.HelloOk
import app.zoes.wire.MALFORMED_MESSAGE
import app.zoes.wire.ServerError
import app.zoes.wire.ServerFrame
import app.zoes.wire.ServerMessage
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.toJavaDuration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener

/**
 * One WebSocket to one machine's pocketd. It says hello, correlates replies to requests by id, and redials with
 * backoff until the machine refuses this phone or `stop()` is called. Its state is touched one call at a time, on a serial dispatcher.
 */
class DaemonConnection(val config: Config, private val scope: CoroutineScope, http: OkHttpClient = OkHttpClient()) {
    data class Config(
        val host: String,
        val token: String?,
        val clientId: String,
        /** What errors call the machine until it says its name. */
        val machine: String = "your machine",
        val caps: List<String> = Caps.phone,
        val helloTimeout: Duration = 10.seconds,
        val requestTimeout: Duration = 20.seconds,
        val backoff: Backoff = Backoff(),
        /** How often an open link is pinged; a ping nothing answers counts the link as lost. pocketd pings every 20 s. */
        val pingEvery: Duration = 25.seconds,
    )

    private sealed interface State {
        data object Idle : State
        data object Connecting : State
        data class Online(val hello: HelloOk) : State
        data object Stopped : State
    }

    private val http = http.newBuilder().pingInterval(config.pingEvery.toJavaDuration()).build()
    private val serial = Dispatchers.Default.limitedParallelism(1)
    private val channel = Channel<ConnectionEvent>(Channel.UNLIMITED)
    private var state: State = State.Idle
    private var socket: WebSocket? = null

    /** Bumped on every dial, so callbacks from an older socket are ignored. */
    private var generation = 0
    private val backoff = config.backoff
    private var retry: Job? = null
    private var helloTimer: Job? = null
    private val pending = mutableMapOf<String, CompletableDeferred<ServerMessage>>()

    /** Requests that timed out or were cancelled; their late replies are dropped, not reported. */
    private val abandoned = mutableSetOf<String>()
    private var lastId = 0

    private var machine = config.machine

    /** The last error code before hello.ok, which says why the machine is about to close. */
    private var refusal: String? = null

    /** Ends after `Closed` with any outcome but `Retrying`. */
    val events: Flow<ConnectionEvent> = channel.receiveAsFlow()

    fun start() = onSerial { if (state is State.Idle) dial() }

    /** Dials now instead of waiting out the backoff: the app came to the front, or the user asked. */
    fun reconnectNow() = onSerial {
        val dialing = state is State.Connecting && retry == null
        if (state is State.Stopped || state is State.Online || dialing) return@onSerial
        backoff.reset()
        dial()
    }

    /** Closes for good; `events` ends after `Closed(Stopped)`. */
    fun stop() = onSerial { finish(CloseOutcome.Stopped) }

    /**
     * Sends a request and waits for its reply. Interim replies (launch progress) go to `events`; the request waits for
     * the one after them.
     * @throws DaemonError when offline, when no reply comes in time, when the link drops first, or when the machine refuses.
     */
    suspend fun request(message: ClientMessage, timeout: Duration = config.requestTimeout): ServerMessage {
        val reply = CompletableDeferred<ServerMessage>()
        val id = withContext(serial) { write(message).also { pending[it] = reply } }
        try {
            return withTimeout(timeout) { reply.await() }
        } catch (_: TimeoutCancellationException) {
            throw DaemonError.TimedOut(machine)
        } finally {
            if (!reply.isCompleted) withContext(NonCancellable + serial) { if (pending.remove(id) != null) abandoned += id }
        }
    }

    /**
     * Sends without waiting; any reply arrives on `events`. Returns the message's id.
     * @throws DaemonError.Offline
     */
    suspend fun send(message: ClientMessage): String = withContext(serial) { write(message) }

    private fun onSerial(block: () -> Unit) {
        scope.launch(serial) { block() }
    }

    private fun write(message: ClientMessage): String {
        val socket = socket?.takeIf { state is State.Online } ?: throw DaemonError.Offline(machine)
        val id = "c${++lastId}"
        socket.send(ClientFrame(id, message).encoded())
        return id
    }

    private fun dial() {
        drop()
        val url = DaemonEndpoint.url(config.host) ?: return finish(CloseOutcome.UpdateApp)
        val dialed = ++generation
        state = State.Connecting
        refusal = null
        helloTimer = scope.launch(serial) {
            delay(config.helloTimeout)
            if (dialed == generation && state is State.Connecting) lost(null)
        }
        socket = http.newWebSocket(Request.Builder().url(url).build(), Listener(dialed))
    }

    private inner class Listener(private val dialed: Int) : WebSocketListener() {
        private fun current(block: () -> Unit) = onSerial { if (dialed == generation) block() }

        override fun onOpen(webSocket: WebSocket, response: Response) = current {
            webSocket.send(ClientFrame(HELLO_ID, ClientMessage.Hello(config.token, config.clientId, caps = config.caps)).encoded())
        }

        override fun onMessage(webSocket: WebSocket, text: String) = current { received(text) }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(1000, null)
            current {
                if (refusal == null && reason.isNotEmpty()) refusal = reason
                lost(code)
            }
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = current { lost(null) }
    }

    private fun received(text: String) {
        val frame = runCatching { ServerFrame.decode(text) }.getOrNull()
        if (frame == null) {
            if (state !is State.Online) finish(CloseOutcome.UpdateMachine)
            return
        }
        if (state !is State.Online) return preHello(frame.message)
        val message = frame.message
        val id = frame.id
        if (id != null) {
            val waiting = pending[id]
            if (waiting != null && !message.isInterim) {
                pending.remove(id)
                if (message is ServerError) waiting.completeExceptionally(DaemonError.Server(message)) else waiting.complete(message)
                return
            }
            if (id in abandoned) {
                if (!message.isInterim) abandoned -= id
                return
            }
            if (message is ServerError) {
                channel.trySend(ConnectionEvent.Message(message.copy(replyTo = id)))
                return
            }
        }
        channel.trySend(ConnectionEvent.Message(message))
    }

    /** Before hello.ok, only the hello's answer counts: a refusal, or an old machine that can't read the hello. */
    private fun preHello(message: ServerMessage) {
        when (message) {
            is HelloOk -> {
                if (message.serverTooOld) return finish(CloseOutcome.UpdateMachine)
                helloTimer?.cancel()
                machine = message.hostname
                state = State.Online(message)
                backoff.reset()
                channel.trySend(ConnectionEvent.Connected(message))
            }
            is ServerError -> {
                val code = message.code
                if (code != null) {
                    refusal = code
                    CloseOutcome.final(null, code)?.let(::finish)
                } else if (message.message == MALFORMED_MESSAGE) {
                    finish(CloseOutcome.UpdateMachine)
                }
            }
            else -> Unit
        }
    }

    private fun lost(closeCode: Int?) {
        if (state is State.Stopped) return
        CloseOutcome.final(closeCode, refusal)?.let { return finish(it) }
        drop()
        failPending()
        val seconds = backoff.next()
        channel.trySend(ConnectionEvent.Closed(CloseOutcome.Retrying(seconds)))
        state = State.Connecting
        retry = scope.launch(serial) {
            delay(seconds.seconds)
            retry = null
            dial()
        }
    }

    private fun finish(outcome: CloseOutcome) {
        if (state is State.Stopped) return
        state = State.Stopped
        drop(graceful = true)
        failPending()
        channel.trySend(ConnectionEvent.Closed(outcome))
        channel.close()
    }

    /** `graceful = false` skips the close frame: it may never go out on a half-open socket. */
    private fun drop(graceful: Boolean = false) {
        retry?.cancel()
        retry = null
        helloTimer?.cancel()
        helloTimer = null
        generation++
        val socket = socket ?: return
        this.socket = null
        if (graceful) socket.close(1000, null) else socket.cancel()
    }

    private fun failPending() {
        val waiting = pending.values.toList()
        pending.clear()
        abandoned.clear()
        waiting.forEach { it.completeExceptionally(DaemonError.Closed(machine)) }
    }

    private companion object {
        const val HELLO_ID = "hello"
    }
}
