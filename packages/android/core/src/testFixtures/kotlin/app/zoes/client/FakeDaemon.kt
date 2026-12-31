package app.zoes.client

import kotlinx.coroutines.channels.Channel
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener

/** A WebSocket server on loopback that a test scripts frame by frame, standing in for pocketd. */
class FakeDaemon : AutoCloseable {
    class Peer(val socket: WebSocket) {
        val frames = Channel<JsonObject>(Channel.UNLIMITED)

        suspend fun next(): JsonObject = frames.receive()

        fun send(json: String) {
            socket.send(json)
        }
    }

    private val server = MockWebServer().apply { start() }
    private val peers = Channel<Peer>(Channel.UNLIMITED)

    val host get() = "127.0.0.1:${server.port}"

    /** Takes the next socket a client opens. */
    suspend fun accept(): Peer {
        server.enqueue(MockResponse.Builder().webSocketUpgrade(Listener()).build())
        return peers.receive()
    }

    /** Takes the next socket and answers its hello. */
    suspend fun acceptHello(): Peer {
        val peer = accept()
        val hello = peer.next()
        peer.send("""{"type":"hello.ok","id":${hello["id"]},"serverId":"s1","hostname":"studio","protocolVersion":3,"protocol":{"min":3,"max":3},"scopes":["observe","drive","approve","spawn"]}""")
        return peer
    }

    override fun close() = server.close()

    private inner class Listener : WebSocketListener() {
        private lateinit var peer: Peer

        override fun onOpen(webSocket: WebSocket, response: Response) {
            peer = Peer(webSocket)
            peers.trySend(peer)
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            peer.frames.trySend(Json.parseToJsonElement(text).jsonObject)
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(1000, null)
        }
    }
}

fun JsonObject.text(key: String) = getValue(key).jsonPrimitive.content
