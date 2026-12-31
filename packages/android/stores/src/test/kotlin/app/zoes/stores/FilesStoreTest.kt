package app.zoes.stores

import app.zoes.client.Credentials
import app.zoes.client.FakeDaemon
import app.zoes.client.text
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class FilesStoreTest {
    private val daemon = FakeDaemon()
    private val thread = Dispatchers.Default.limitedParallelism(1)
    private val scope = CoroutineScope(thread)
    private val host = HostModel(Credentials(daemon.host, "tok", "d1", "studio", "android-test"), scope, OkHttpClient())
    private val files get() = host.files

    @After
    fun tearDown() {
        scope.cancel()
        daemon.close()
    }

    private fun timed(block: suspend CoroutineScope.() -> Unit) = runBlocking { withTimeout(10.seconds, block) }

    private suspend fun online(): FakeDaemon.Peer {
        withContext(thread) { host.start() }
        val peer = daemon.acceptHello()
        host.state.first { it.online }
        return peer
    }

    private suspend fun <T> act(block: () -> T): T = withContext(thread) { block() }.also { withContext(thread) {} }

    private suspend fun FakeDaemon.Peer.next(type: String): JsonObject {
        while (true) next().let { if (it.text("type") == type) return it }
    }

    private fun FakeDaemon.Peer.list(asked: JsonObject, vararg names: String) {
        val entries = names.joinToString(",") { """{"name":"$it","dir":false,"size":1,"mtime":1}""" }
        send("""{"type":"fs.list","id":${asked["id"]},"tree":${asked["tree"]},"dir":${asked["dir"]},"entries":[$entries]}""")
    }

    private fun FakeDaemon.Peer.read(asked: JsonObject, kind: String = "text", text: String = "x", mtime: Long = 1) =
        send("""{"type":"fs.read","id":${asked["id"]},"tree":${asked["tree"]},"path":${asked["path"]},"kind":"$kind","size":1,"mtime":$mtime,"text":"$text"}""")

    private fun FakeDaemon.Peer.refuse(asked: JsonObject) = send("""{"type":"error","id":${asked["id"]},"message":"That folder is gone"}""")

    @Test
    fun `opening a tree lists it, and the filter applies to every tree`() = timed {
        val peer = online()
        act { files.open("/t") }
        peer.list(peer.next("fs.list"), ".env", "a.rs")
        assertEquals(2, files.tree("/t").first { it.loaded }.rows.size)
        act { files.filter(FileFilter(hideDotfiles = true)) }
        assertEquals(listOf("a.rs"), files.tree("/t").value.rows.map { it.path })
        assertEquals(FileFilter(hideDotfiles = true), act { files.tree("/u") }.value.filter)
    }

    @Test
    fun `a tree git says changed is listed again, and its previews read again, all but images`() = timed {
        val peer = online()
        act {
            files.open("/t")
            files.load("/t", "a.rs")
            files.load("/t", "logo.png")
        }
        peer.list(peer.next("fs.list"), "a.rs")
        peer.read(peer.next("fs.read"))
        peer.read(peer.next("fs.read"), kind = "image")
        files.preview("/t", "logo.png").first { it.read != null }
        peer.send("""{"type":"git.changed","tree":"/t","rev":"r2"}""")
        peer.list(peer.next("fs.list"), "a.rs", "b.rs")
        val again = peer.next("fs.read")
        assertEquals("a.rs", again.text("path"))
        peer.read(again, text = "y", mtime = 2)
        assertEquals("y", files.preview("/t", "a.rs").first { it.read?.text == "y" }.read?.text)
        assertEquals(2, files.tree("/t").first { it.rows.size == 2 }.rows.size)
    }

    @Test
    fun `a failed reload keeps what showed with a notice over it, which the next read clears`() = timed {
        val peer = online()
        act { files.load("/t", "a.rs") }
        peer.read(peer.next("fs.read"))
        val shown = files.preview("/t", "a.rs").first { it.read != null }.read
        act { files.load("/t", "a.rs") }
        peer.refuse(peer.next("fs.read"))
        val failed = files.preview("/t", "a.rs").first { it.notice != null }
        assertEquals(shown, failed.read)
        assertEquals("That folder is gone", failed.notice)
        act { files.load("/t", "a.rs") }
        peer.read(peer.next("fs.read"))
        assertEquals(PreviewPhase.Loaded(shown!!), files.preview("/t", "a.rs").first { it.notice == null }.phase)
    }

    @Test
    fun `a path that reads as nothing and lists is a folder`() = timed {
        val peer = online()
        act { files.load("/t", "docs") }
        peer.read(peer.next("fs.read"), kind = "unreadable", mtime = 0)
        peer.list(peer.next("fs.list"), "a.md")
        assertEquals(PreviewPhase.Folder, files.preview("/t", "docs").first { it.phase != PreviewPhase.Loading }.phase)
    }

    @Test
    fun `only the most recently opened previews stay cached`() {
        val first = files.preview("/t", "0.rs")
        assertSame(first, files.preview("/t", "0.rs"))
        repeat(PREVIEWS_KEPT) { files.preview("/t", "${it + 1}.rs") }
        assertNotSame(first, files.preview("/t", "0.rs"))
    }

    @Test
    fun `a mention joins the draft after a space, and a quote takes lines of its own`() {
        assertEquals("@a.rs ", FilesStore.adding("", "@a.rs"))
        assertEquals("look at @a.rs ", FilesStore.adding("look at", "@a.rs"))
        assertEquals("why\n\na.rs:1\n```\nx\n```\n", FilesStore.adding("why", "a.rs:1\n```\nx\n```"))
        assertEquals("a.rs:1\n```\nx\n```\n@b.rs ", FilesStore.adding(FilesStore.adding("", "a.rs:1\n```\nx\n```"), "@b.rs"))
    }

    @Test
    fun `results narrow at once as the query grows, only the latest answer lands, and a failure says why over them`() = timed {
        val asked = mutableListOf<String>()
        val search = FileSearch(this, delay = 5.milliseconds) { query ->
            asked += query
            if (query == "abz") throw app.zoes.client.DaemonError.TimedOut("Studio")
            listOf("src/abc.rs", "src/ax.rs")
        }
        search.query("a")
        search.query("ab")
        search.state.first { !it.searching }
        assertEquals(listOf("ab"), asked)
        search.query("abc")
        assertEquals(listOf("src/abc.rs"), search.state.value.results)
        assertTrue(search.state.value.searching)
        search.state.first { !it.searching }
        search.query("abz")
        val failed = search.state.first { !it.searching }
        assertEquals("Studio didn't answer in time", failed.failure)
        assertEquals(emptyList<String>(), failed.results)
    }

    @Test
    fun `large images past the budget drop the one opened longest ago`() = timed {
        val peer = online()
        val kept = List(6) { "$it.png" }.map { path ->
            act { files.load("/t", path) }
            val asked = peer.next("fs.read")
            peer.send("""{"type":"fs.read","id":${asked["id"]},"tree":"/t","path":"$path","kind":"image","size":1,"mtime":1,"data":"${"A".repeat(IMAGES_KEPT / 5)}"}""")
            files.preview("/t", path).also { held -> held.first { it.read != null } }
        }
        withContext(thread) {
            assertNotSame(kept[0], files.preview("/t", "0.png"))
            assertSame(kept[1], files.preview("/t", "1.png"))
        }
    }
}
