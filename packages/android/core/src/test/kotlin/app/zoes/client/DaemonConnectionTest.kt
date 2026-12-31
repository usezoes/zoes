package app.zoes.client

import app.zoes.wire.AgentProviders
import app.zoes.wire.AgentUpdate
import app.zoes.wire.Caps
import app.zoes.wire.ClientMessage
import app.zoes.wire.ErrorCode
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.channels.produce
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class DaemonConnectionTest {
    private val daemon = FakeDaemon()
    private val scope = CoroutineScope(Dispatchers.Default)

    @After
    fun tearDown() {
        scope.cancel()
        daemon.close()
    }

    private fun connection(token: String? = "tok") = DaemonConnection(
        DaemonConnection.Config(daemon.host, token, "android-test", backoff = Backoff(first = 0.01, cap = 0.02)),
        scope,
    )

    private fun DaemonConnection.eventsIn(scope: CoroutineScope): ReceiveChannel<ConnectionEvent> =
        @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class) scope.produce { events.collect { send(it) } }

    private fun timed(block: suspend CoroutineScope.() -> Unit) = runBlocking { withTimeout(10.seconds, block) }

    private val agent = """{"id":"a1","terminalId":"t1","title":"fix tests","cwd":"/w","provider":"claude","status":"idle","attached":true,"epoch":1,"maxSeq":3,"createdAt":1,"updatedAt":2}"""

    @Test
    fun `it says hello with its token and caps, then reports the machine`() = timed {
        val c = connection()
        val events = c.eventsIn(scope)
        c.start()
        val peer = daemon.accept()
        val hello = peer.next()
        assertEquals("hello", hello.text("type"))
        assertEquals("tok", hello.text("token"))
        assertEquals("android-test", hello.text("clientId"))
        assertEquals(Caps.phone, hello.getValue("caps").jsonArray.map { it.jsonPrimitive.content })
        peer.send("""{"type":"hello.ok","id":${hello["id"]},"serverId":"s1","hostname":"studio","protocolVersion":3}""")
        assertEquals("studio", (events.receive() as ConnectionEvent.Connected).hello.hostname)
    }

    @Test
    fun `a request gets the reply that echoes its id, and a push goes to events`() = timed {
        val c = connection()
        val events = c.eventsIn(scope)
        c.start()
        val peer = daemon.acceptHello()
        events.receive()
        val reply = async { c.request(ClientMessage.ListProviders) }
        val asked = peer.next()
        assertEquals("agent.providers", asked.text("type"))
        peer.send("""{"type":"agent.update","agent":$agent}""")
        peer.send("""{"type":"agent.providers","id":${asked["id"]},"providers":[{"id":"claude","available":true}],"maxAccess":"full","phoneMaxAccess":"ask"}""")
        assertEquals("claude", (reply.await() as AgentProviders).providers.single().id)
        assertEquals("a1", ((events.receive() as ConnectionEvent.Message).message as AgentUpdate).agent.id)
    }

    @Test
    fun `a refused request throws what the machine said`() = timed {
        val c = connection()
        val events = c.eventsIn(scope)
        c.start()
        val peer = daemon.acceptHello()
        events.receive()
        val reply = async { runCatching { c.request(ClientMessage.Interrupt("a1")) } }
        val asked = peer.next()
        peer.send("""{"type":"error","id":${asked["id"]},"message":"Not allowed","code":"scope_denied"}""")
        val refused = reply.await().exceptionOrNull() as DaemonError.Server
        assertEquals(ErrorCode.SCOPE_DENIED, refused.error.code)
    }

    @Test
    fun `a request made while offline fails at once`() = timed {
        try {
            connection().request(ClientMessage.ListProviders)
            fail("the request went out")
        } catch (_: DaemonError.Offline) {
        }
    }

    @Test
    fun `a request nobody answers times out, and its late reply is dropped`() = timed {
        val c = connection()
        val events = c.eventsIn(scope)
        c.start()
        val peer = daemon.acceptHello()
        events.receive()
        val reply = async { runCatching { c.request(ClientMessage.ListProviders, timeout = 50.milliseconds) } }
        val asked = peer.next()
        assertTrue(reply.await().exceptionOrNull() is DaemonError.TimedOut)
        peer.send("""{"type":"agent.list","id":${asked["id"]},"agents":[]}""")
        peer.send("""{"type":"agent.update","agent":$agent}""")
        assertTrue((events.receive() as ConnectionEvent.Message).message is AgentUpdate)
    }

    @Test
    fun `a machine that no longer knows the phone ends the connection for good`() = timed {
        val c = connection()
        val all = async { c.events.toList() }
        c.start()
        val peer = daemon.accept()
        val hello = peer.next()
        peer.send("""{"type":"error","id":${hello["id"]},"message":"Pair again","code":"not_paired"}""")
        peer.socket.close(4401, "not_paired")
        assertEquals(listOf<ConnectionEvent>(ConnectionEvent.Closed(CloseOutcome.Revoked)), all.await())
    }

    @Test
    fun `an older machine closing with a version mismatch asks to update it`() = timed {
        val c = connection()
        val all = async { c.events.toList() }
        c.start()
        val peer = daemon.accept()
        peer.next()
        peer.socket.close(4426, "server_too_old")
        assertEquals(listOf<ConnectionEvent>(ConnectionEvent.Closed(CloseOutcome.UpdateMachine)), all.await())
    }

    @Test
    fun `a dropped link fails what was waiting, redials and says hello again`() = timed {
        val c = connection()
        val events = c.eventsIn(scope)
        c.start()
        val first = daemon.acceptHello()
        events.receive()
        val reply = async { runCatching { c.request(ClientMessage.ListProviders) } }
        first.next()
        first.socket.close(1001, "")
        assertTrue(reply.await().exceptionOrNull() is DaemonError.Closed)
        assertTrue((events.receive() as ConnectionEvent.Closed).outcome is CloseOutcome.Retrying)
        daemon.acceptHello()
        assertTrue(events.receive() is ConnectionEvent.Connected)
    }

    @Test
    fun `a machine that isn't there is dialed again and again`() = timed {
        daemon.close()
        val c = connection()
        val events = c.eventsIn(scope)
        c.start()
        repeat(3) { assertTrue((events.receive() as ConnectionEvent.Closed).outcome is CloseOutcome.Retrying) }
    }

    @Test
    fun `stopping ends the events and leaves nothing redialing`() = timed {
        val c = connection()
        val events = c.eventsIn(scope)
        c.start()
        daemon.acceptHello()
        // Stopping before the machine's hello is read would end the events with no Connected at all.
        assertTrue(events.receive() is ConnectionEvent.Connected)
        c.stop()
        assertEquals(ConnectionEvent.Closed(CloseOutcome.Stopped), events.receive())
        assertTrue(events.receiveCatching().isClosed)
    }
}
