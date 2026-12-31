package app.zoes.stores

import app.zoes.client.Credentials
import app.zoes.client.FakeDaemon
import app.zoes.client.text
import app.zoes.stores.NewSessionDraft.Place
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class LaunchesTest {
    private val daemon = FakeDaemon()
    private val thread = Dispatchers.Default.limitedParallelism(1)
    private val scope = CoroutineScope(thread)
    private val host = HostModel(Credentials(daemon.host, "tok", "d1", "studio", "android-test"), scope, OkHttpClient())
    private val draft = NewSessionDraft("/p")

    @After
    fun tearDown() {
        scope.cancel()
        daemon.close()
    }

    private fun timed(block: suspend CoroutineScope.() -> Unit) = runBlocking { withTimeout(10.seconds, block) }

    private suspend fun connected(): FakeDaemon.Peer {
        withContext(thread) { host.start() }
        return daemon.acceptHello().also { host.state.first { s -> s.online } }
    }

    private suspend fun start(draft: NewSessionDraft) = withContext(thread) { host.launches.start(draft.plan("fix it", emptySet(), "local-1", "Local 1", neverAsks = false)) }

    private suspend fun launched(key: String, holds: (Launch) -> Boolean) = host.launches.all.first { it[key]?.let(holds) == true }.getValue(key)

    private fun FakeDaemon.Peer.answer(asked: JsonObject, type: String, fields: String) = send("""{"type":"$type","id":${asked["id"]},$fields}""")

    private suspend fun FakeDaemon.Peer.next(type: String): JsonObject {
        while (true) next().let { if (it.text("type") == type) return it }
    }

    @Test
    fun `a new worktree goes in one create, whose steps show until the agent is up`() = timed {
        val peer = connected()
        val key = start(draft.copy(name = "otter"))
        val asked = peer.next("agent.create")
        val id = asked.text("requestId")
        peer.answer(asked, "agent.progress", """"requestId":"$id","step":"fetch"""")
        assertEquals("fetch", launched(key) { it.steps.isNotEmpty() }.steps.single().name)
        peer.answer(asked, "agent.created", """"requestId":"$id","agentId":"a9","terminalId":"t9"""")
        assertEquals("a9", launched(key) { it.agentId != null }.agentId)
    }

    @Test
    fun `a worktree from a base is made first, and the agent starts in it`() = timed {
        val peer = connected()
        start(draft.copy(name = "otter", base = "origin/dev"))
        val tree = peer.next("worktree.create")
        assertEquals("origin/dev", tree.text("base"))
        peer.answer(tree, "worktree.created", """"requestId":"${tree.text("requestId")}","path":"/w/otter","branch":"otter"""")
        val create = peer.next("agent.create")
        assertEquals("/w/otter", create.getValue("spec").jsonObject.getValue("checkout").jsonObject.text("worktree"))
    }

    @Test
    fun `trying again after the agent failed keeps the Local it made and asks under a new id`() = timed {
        val peer = connected()
        val key = start(draft.copy(place = Place.Local))
        val local = peer.next("local.create")
        assertEquals("local-1", local.text("localId"))
        peer.send("""{"type":"ack","id":${local["id"]}}""")
        val first = peer.next("agent.create")
        peer.answer(first, "error", """"message":"No claude here"""")
        assertEquals("No claude here", launched(key) { it.error != null }.error?.message)
        withContext(thread) { host.launches.retry(key) }
        val again = peer.next()
        assertEquals("agent.create", again.text("type"))
        assertNotEquals(first.text("requestId"), again.text("requestId"))
    }

    @Test
    fun `a dropped link leaves the launch waiting, and it goes on under the same id once the machine is back`() = timed {
        val peer = connected()
        val key = start(draft)
        val asked = peer.next("agent.create")
        peer.socket.close(1001, null)
        launched(key) { it.waiting }
        assertEquals(asked.text("requestId"), daemon.acceptHello().next("agent.create").text("requestId"))
        assertEquals(false, launched(key) { !it.waiting }.waiting)
    }

    @Test
    fun `what was typed for a session's chat before it was up is that chat's draft, though its screen was left`() = timed {
        val peer = connected()
        val key = start(draft)
        val asked = peer.next("agent.create")
        withContext(thread) { host.launches.leave(key, "and the docs") }
        peer.answer(asked, "agent.created", """"requestId":"${asked.text("requestId")}","agentId":"a9","terminalId":"t9"""")
        launched(key) { it.agentId != null }
        assertEquals("and the docs", withContext(thread) { host.composer("a9").draft })
    }
}
