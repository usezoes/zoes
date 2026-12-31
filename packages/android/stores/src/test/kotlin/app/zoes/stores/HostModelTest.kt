package app.zoes.stores

import app.zoes.chat.Row
import app.zoes.client.Credentials
import app.zoes.client.FakeDaemon
import app.zoes.client.text
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** The models against a scripted machine: what the phone asks, and what it shows of the answers. */
class HostModelTest {
    private val daemon = FakeDaemon()
    private val thread = Dispatchers.Default.limitedParallelism(1)
    private val scope = CoroutineScope(thread)
    private val host = HostModel(Credentials(daemon.host, "tok", "d1", "studio", "android-test"), scope, OkHttpClient())

    @After
    fun tearDown() {
        scope.cancel()
        daemon.close()
    }

    private fun timed(block: suspend CoroutineScope.() -> Unit) = runBlocking { withTimeout(10.seconds, block) }

    private val agent = """{"id":"a1","terminalId":"t1","title":"fix tests","cwd":"/w","provider":"claude","status":"idle","attached":true,"epoch":1,"maxSeq":2,"createdAt":1,"updatedAt":2}"""

    private fun user(seq: Int, text: String) = """{"kind":"user","id":"i$seq","seq":$seq,"ts":$seq,"text":"$text"}"""

    private fun assistant(seq: Int, text: String) = """{"kind":"assistant","id":"i$seq","seq":$seq,"ts":$seq,"text":"$text"}"""

    private suspend fun connected(): FakeDaemon.Peer {
        withContext(thread) { host.start() }
        val peer = daemon.acceptHello()
        peer.send("""{"type":"agent.list","agents":[$agent]}""")
        host.state.first { it.loaded }
        return peer
    }

    @Test
    fun `after hello the machine's sessions and open asks are held`() = timed {
        val peer = connected()
        peer.send("""{"type":"permission.request","request":{"requestId":"r1","agentId":"a1","toolName":"Bash","detail":{"kind":"shell","command":"ls"}}}""")
        val state = host.state.first { it.requests.isNotEmpty() }
        assertEquals(Link.Online, state.link)
        assertEquals("fix tests", state.agent("a1")?.title)
        assertEquals("r1", state.requests.single().requestId)
    }

    @Test
    fun `opening a chat asks for its newest page and folds it into rows, and a streamed item joins them`() = timed {
        val peer = connected()
        val chat = withContext(thread) { host.chat("a1") }
        val asked = peer.next()
        assertEquals("agent.timeline", asked.text("type"))
        assertEquals("a1", asked.text("agentId"))
        peer.send("""{"type":"agent.timeline","id":${asked["id"]},"agentId":"a1","epoch":1,"items":[${user(1, "hi")},${assistant(2, "hello")}],"hasOlder":false,"maxSeq":2}""")
        val loaded = chat.state.first { it.loaded }
        assertEquals("hi", loaded.transcript.turns.single().prompt?.text)
        assertTrue(loaded.rows.first() is Row.Prompt)
        peer.send("""{"type":"agent.stream","agentId":"a1","epoch":1,"item":${user(3, "and then?")}}""")
        assertEquals(2, chat.state.first { it.transcript.turns.size == 2 }.rows.count { it is Row.Prompt })
    }

    @Test
    fun `a prompt shows as pending until the machine's timeline holds it`() = timed {
        val peer = connected()
        val chat = withContext(thread) { host.chat("a1") }
        val asked = peer.next()
        peer.send("""{"type":"agent.timeline","id":${asked["id"]},"agentId":"a1","epoch":1,"items":[],"hasOlder":false,"maxSeq":0}""")
        chat.state.first { it.loaded }
        withContext(thread) { assertTrue(chat.send("  run the tests ")) }
        val prompt = peer.next()
        assertEquals("agent.prompt", prompt.text("type"))
        assertEquals("run the tests", prompt.text("text"))
        assertEquals(listOf("run the tests"), chat.state.first { it.outgoing.isNotEmpty() }.outgoing.map { it.text })
        assertTrue(chat.state.value.rows.any { it is Row.Pending })
        peer.send("""{"type":"ack","id":${prompt["id"]}}""")
        peer.send("""{"type":"agent.stream","agentId":"a1","epoch":2,"item":${user(1, "run the tests")}}""")
        val settled = chat.state.first { it.outgoing.isEmpty() }
        assertEquals("run the tests", settled.transcript.turns.single().prompt?.text)
        assertTrue(settled.rows.none { it is Row.Pending })
    }

    @Test
    fun `a prompt the machine refuses stays, with why`() = timed {
        val peer = connected()
        val chat = withContext(thread) { host.chat("a1") }
        val asked = peer.next()
        peer.send("""{"type":"agent.timeline","id":${asked["id"]},"agentId":"a1","epoch":1,"items":[],"hasOlder":false,"maxSeq":0}""")
        chat.state.first { it.loaded }
        withContext(thread) { chat.send("deploy") }
        val prompt = peer.next()
        peer.send("""{"type":"error","id":${prompt["id"]},"message":"This device can't send prompts","code":"scope_denied"}""")
        val failed = chat.state.first { it.outgoing.any { out -> out.failure != null } }.outgoing.single()
        assertEquals("deploy", failed.text)
        assertEquals("This device can't send prompts", failed.failure)
    }

    @Test
    fun `a chat pushed over another is still on screen once the other is gone`() = timed {
        val peer = connected()
        withContext(thread) {
            host.watch("a1")
            host.watch("a2")
            host.unwatch("a1", front = true)
        }
        val views = List(3) { peer.next() }.map { (it["agentIds"] as JsonArray).map { id -> id.jsonPrimitive.content } }
        assertEquals(listOf(listOf("a1"), listOf("a1", "a2"), listOf("a2")), views)
    }

    @Test
    fun `an empty prompt is not sent`() = timed {
        connected()
        val chat = withContext(thread) { host.chat("a1") }
        withContext(thread) { assertEquals(false, chat.send("   ")) }
    }

    @Test
    fun `only open chats, the last few left and any with a prompt not sent yet are kept`() = timed {
        withContext(thread) {
            val open = host.chat("open")
            val unsent = host.chat("unsent").also { it.send("later") }
            val left = List(CHATS_KEPT + 1) { i -> host.chat("left$i").also { host.keepChats(setOf("open")) } }
            assertSame(open, host.chat("open"))
            assertSame(unsent, host.chat("unsent"))
            assertSame(left.last(), host.chat("left$CHATS_KEPT"))
            assertNotSame(left.first(), host.chat("left0"))
        }
    }

    @Test
    fun `a new session's skills are kept by provider and project, and a second answer replaces the first`() = timed {
        val peer = connected()
        withContext(thread) { host.skills.list("codex", "/w") }
        var asked = peer.next()
        while (asked.text("type") != "skills.list") asked = peer.next()
        assertEquals("codex" to "/w", asked.text("provider") to asked.text("project"))
        fun answer(name: String) = """{"type":"skills.list","id":${asked["id"]},"provider":"codex","project":"/w","commands":[{"name":"$name"}]}"""
        peer.send(answer("kept"))
        peer.send(answer("found"))
        val lists = host.skills.lists.first { it["codex" to "/w"]?.singleOrNull()?.name == "found" }
        assertEquals(setOf("codex" to "/w"), lists.keys)
    }
}
