package app.zoes.client

import app.zoes.wire.ClientFrame
import app.zoes.wire.ClientMessage
import app.zoes.wire.CloseCode
import app.zoes.wire.ErrorCode
import app.zoes.wire.MALFORMED_MESSAGE
import app.zoes.wire.PairOk
import app.zoes.wire.ServerError
import app.zoes.wire.ServerFrame
import kotlin.coroutines.resume
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener

/** Why a pairing code didn't pair. */
sealed interface PairingFailure {
    /** The code timed out or was replaced by a newer one on the machine. */
    data object Expired : PairingFailure
    data object Used : PairingFailure

    data object Invalid : PairingFailure

    /** Too many wrong codes: the machine stops pairing for a minute. */
    data object Locked : PairingFailure

    /** Too many tries from this phone's address. */
    data object RateLimited : PairingFailure

    data object Unreachable : PairingFailure
    data object UpdateMachine : PairingFailure
    data object UpdateApp : PairingFailure

    /** Anything else the machine said. */
    data class Failed(val message: String) : PairingFailure

    companion object {
        fun of(error: ServerError): PairingFailure = when (error.code) {
            ErrorCode.PAIR_EXPIRED -> Expired
            ErrorCode.PAIR_USED -> Used
            ErrorCode.PAIR_INVALID -> Invalid
            ErrorCode.PAIR_LOCKED -> Locked
            ErrorCode.RATE_LIMITED -> RateLimited
            ErrorCode.SERVER_TOO_OLD -> UpdateMachine
            ErrorCode.CLIENT_TOO_OLD -> UpdateApp
            else -> if (error.message == MALFORMED_MESSAGE) UpdateMachine else Failed(error.message)
        }
    }
}

sealed interface PairingResult {
    data class Paired(val ok: PairOk) : PairingResult
    data class Refused(val why: PairingFailure) : PairingResult
}

/**
 * Trades a pairing code for a device token on a socket of its own: `pair` → `pair.ok`, then pocketd closes it and the
 * phone says hello with the token on a `DaemonConnection`.
 */
object Pairer {
    private const val FRAME_ID = "pair"

    suspend fun pair(
        host: String,
        code: String,
        phoneName: String,
        http: OkHttpClient = OkHttpClient(),
        timeout: Duration = 10.seconds,
    ): PairingResult {
        val url = DaemonEndpoint.url(host) ?: return PairingResult.Refused(PairingFailure.Unreachable)
        val frame = ClientFrame(FRAME_ID, ClientMessage.Pair(code, phoneName)).encoded()
        return withTimeoutOrNull(timeout) { attempt(http, url, frame) } ?: PairingResult.Refused(PairingFailure.Unreachable)
    }

    /** One socket's life, finished once by whichever comes first: the reply, a close or a failure. */
    private suspend fun attempt(http: OkHttpClient, url: String, frame: String): PairingResult = suspendCancellableCoroutine { waiting ->
        fun finish(result: PairingResult) {
            if (waiting.isActive) waiting.resume(result)
        }
        val socket = http.newWebSocket(
            Request.Builder().url(url).build(),
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    webSocket.send(frame)
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    val reply = runCatching { ServerFrame.decode(text) }.getOrNull()?.takeIf { it.id == FRAME_ID } ?: return
                    when (val message = reply.message) {
                        is PairOk -> finish(PairingResult.Paired(message))
                        is ServerError -> finish(PairingResult.Refused(PairingFailure.of(message)))
                        else -> return
                    }
                    webSocket.close(1000, null)
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    webSocket.close(1000, null)
                    val why = when {
                        code != CloseCode.VERSION_MISMATCH -> PairingFailure.Failed("The machine closed the connection.")
                        reason == ErrorCode.SERVER_TOO_OLD -> PairingFailure.UpdateMachine
                        else -> PairingFailure.UpdateApp
                    }
                    finish(PairingResult.Refused(why))
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    finish(PairingResult.Refused(PairingFailure.Unreachable))
                }
            },
        )
        waiting.invokeOnCancellation { socket.cancel() }
    }
}
