package app.zoes.stores

import app.zoes.chat.prompt
import app.zoes.client.Credentials
import app.zoes.client.FakeDaemon
import app.zoes.client.text
import app.zoes.wire.Decision
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

class ComposerStoreTest {
    private val daemon = FakeDaemon()
    private val thread = Dispatchers.Default.limitedParallelism(1)
    private val scope = CoroutineScope(thread)
    private val host = HostModel(Credentials(daemon.host, "tok", "d1", "studio", "android-test"), scope, OkHttpClient())
    private val composer get() = host.composer("a1")

    @After
    fun tearDown() {
        scope.cancel()
        daemon.close()
    }

    private fun timed(block: suspend (FakeDaemon.Peer) -> Unit) = runBlocking {
        withTimeout(10.seconds) {
            withContext(thread) { host.start() }
            val peer = daemon.acceptHello()
            host.state.first { it.online }
            block(peer)
        }
    }

    @Test
    fun `an answer goes once, and one that fails says why and can go again`() = timed { peer ->
        withContext(thread) {
            composer.answer("q1", Decision.DENY, message = "use b.txt")
            composer.answer("q1", Decision.ALLOW)
        }
        val asked = peer.next()
        assertEquals("deny", asked.text("decision"))
        assertEquals("use b.txt", asked.text("message"))
        peer.send("""{"type":"error","id":${asked["id"]},"message":"boom"}""")
        assertEquals("boom", composer.state.first { it.answering == null }.notice)
        withContext(thread) { composer.answer("q1", Decision.DENY, message = "again") }
        assertEquals("again", peer.next().text("message"))
    }

    @Test
    fun `a machine that only acks a list leaves the menu with what it had`() = timed { peer ->
        withContext(thread) { composer.listCommands() }
        peer.send("""{"type":"ack","id":${peer.next()["id"]}}""")
        withContext(thread) { composer.listCommands() }
        peer.send("""{"type":"agent.commands","id":${peer.next()["id"]},"agentId":"a1","commands":[{"name":"review"}]}""")
        assertEquals(listOf("review"), composer.state.first { it.commands.isNotEmpty() }.commands.map { it.name })
    }

    @Test
    fun `an image goes up in pieces and lands at its path`() = timed { peer ->
        withContext(thread) { composer.images.attach("shot.png", ByteArray(600 * 1024)) }
        assertEquals(true, composer.images.list.value.uploading)
        val first = peer.next()
        assertEquals("false", first.text("last"))
        peer.send("""{"type":"ack","id":${first["id"]}}""")
        val last = peer.next()
        assertEquals(listOf("1", "true"), listOf(last.text("index"), last.text("last")))
        assertEquals(first.text("uploadId"), last.text("uploadId"))
        peer.send("""{"type":"attach.done","id":${last["id"]},"uploadId":"u","path":"/h/shot.png"}""")
        assertEquals("/h/shot.png", composer.images.list.first { it.singleOrNull()?.path != null }.single().path)
    }

    @Test
    fun `an image taken off while it goes up stays off`() = timed { peer ->
        withContext(thread) { composer.images.attach("shot.png", ByteArray(10)) }
        val sent = peer.next()
        withContext(thread) { composer.images.detach(composer.images.list.value.single().id) }
        peer.send("""{"type":"attach.done","id":${sent["id"]},"uploadId":"u","path":"/h/shot.png"}""")
        withContext(thread) { composer.compact() }
        peer.next()
        assertEquals(emptyList<Attachment>(), composer.images.list.value)
    }

    @Test
    fun `images picked for one machine go up again on the next`() = timed { peer ->
        withContext(thread) { composer.images.attach("shot.png", ByteArray(10)) }
        peer.send("""{"type":"attach.done","id":${peer.next()["id"]},"uploadId":"u","path":"/h/shot.png"}""")
        composer.images.list.first { it.paths.isNotEmpty() }
        withContext(thread) { composer.images.move(host.picked) }
        assertEquals("shot.png", peer.next().text("name"))
        assertEquals(listOf(true, false), listOf(host.picked.list.value.uploading, composer.images.list.value.isNotEmpty()))
    }

    @Test
    fun `what isn't an image or is too large is refused before it goes`() {
        assertEquals("Only images can be attached", refusal("notes.txt", 10))
        assertEquals("That image is over 20 MB", refusal("a.PNG", 21 * 1024 * 1024))
        assertEquals(null, refusal("a.PNG", 10))
    }

    @Test
    fun `a prompt taken back gives its text, and its images once`() = timed {
        withContext(thread) {
            val sent = prompt("Fix it", listOf("/tmp/a.png"))
            assertEquals("Fix it", composer.takeBack(sent))
            composer.takeBack(sent)
        }
        assertEquals(listOf("a.png" to "/tmp/a.png"), composer.images.list.value.map { it.name to it.path })
    }
}
