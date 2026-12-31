package app.zoes.stores

import app.zoes.client.Credentials
import app.zoes.client.FakeDaemon
import app.zoes.client.text
import app.zoes.diff.ChangeSection
import app.zoes.diff.CommitKind
import app.zoes.wire.DiffAt
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GitStoreTest {
    private val daemon = FakeDaemon()
    private val thread = Dispatchers.Default.limitedParallelism(1)
    private val scope = CoroutineScope(thread)
    private val host = HostModel(Credentials(daemon.host, "tok", "d1", "studio", "android-test"), scope, OkHttpClient())
    private val changes get() = changes("/t")

    private fun changes(tree: String) = host.git.changes(tree)

    private val JsonObject.trees get() = getValue("trees").jsonArray.map { it.jsonPrimitive.content }

    @After
    fun tearDown() {
        scope.cancel()
        daemon.close()
    }

    private fun timed(block: suspend CoroutineScope.() -> Unit) = runBlocking { withTimeout(10.seconds, block) }

    private suspend fun shown(): FakeDaemon.Peer {
        withContext(thread) { host.start() }
        val peer = daemon.acceptHello()
        host.state.first { it.online }
        withContext(thread) { host.git.show("/t") }
        assertEquals(listOf("/t"), peer.next("git.watch").also { peer.ack(it) }.trees)
        return peer
    }

    private suspend fun FakeDaemon.Peer.next(type: String): JsonObject {
        while (true) next().let { if (it.text("type") == type) return it }
    }

    private fun FakeDaemon.Peer.ack(asked: JsonObject) = send("""{"type":"ack","id":${asked["id"]}}""")

    private fun FakeDaemon.Peer.status(asked: JsonObject, rev: String, vararg files: Pair<String, Boolean>, next: Int? = null) {
        val list = files.joinToString(",") { (path, staged) -> """{"path":"$path","status":"M","staged":$staged,"unstaged":${!staged}}""" }
        val cursor = next?.let { ""","nextCursor":$it""" }.orEmpty()
        send("""{"type":"git.status","id":${asked["id"]},"tree":"/t","rev":"$rev","ahead":0,"behind":0,"totals":{"files":${files.size},"added":0,"removed":0,"staged":${files.count { it.second }}},"files":[$list],"commits":[]$cursor}""")
    }

    @Test
    fun `a tree on screen is watched, and read again when the machine says it moved`() = timed {
        val peer = shown()
        peer.status(peer.next("git.status"), "r1", "a" to false)
        changes.first { it.head?.rev == "r1" }
        peer.send("""{"type":"git.changed","tree":"/t","rev":"r2"}""")
        peer.status(peer.next("git.status"), "r2", "a" to false, "b" to false)
        assertEquals(2, changes.first { it.head?.rev == "r2" }.files.size)
        withContext(thread) { host.git.hide("/t") }
        assertTrue(peer.next("git.watch").trees.isEmpty())
    }

    @Test
    fun `a thread's folder, which is no tree, doesn't keep the others from being watched`() = timed {
        val peer = shown()
        withContext(thread) { host.git.show("/thread") }
        repeat(3) {
            val asked = peer.next()
            if ("/thread" !in asked.toString()) return@repeat
            peer.send("""{"type":"error","id":${asked["id"]},"message":"Not a project, worktree or Local: /thread","code":"not_a_tree"}""")
        }
        changes("/thread").first { it.error != null }
        withContext(thread) { host.git.show("/u") }
        assertEquals(listOf("/t", "/u"), peer.next("git.watch").trees)
    }

    @Test
    fun `a stage shows at once and a refused one is taken back, saying why`() = timed {
        val peer = shown()
        peer.status(peer.next("git.status"), "r1", "a" to false)
        changes.first { it.head != null }
        val staging = async(thread) { host.git.stage("/t", listOf("a"), staged = true) }
        val asked = peer.next("git.stage")
        assertTrue(changes.value.files.single().staged)
        peer.send("""{"type":"error","id":${asked["id"]},"message":"index.lock exists"}""")
        peer.status(peer.next("git.status"), "r1", "a" to false)
        staging.await()
        assertFalse(changes.value.files.single().staged)
        assertEquals("index.lock exists", changes.value.error)
    }

    @Test
    fun `why a commit was refused stays after what it staged is read again`() = timed {
        val peer = shown()
        peer.status(peer.next("git.status"), "r1", "a" to false)
        changes.first { it.head != null }
        val failed = async(thread) { host.git.commit("/t", "Edit", CommitKind.COMMIT, all = true) }
        peer.send("""{"type":"error","id":${peer.next("git.commit.create")["id"]},"message":"Please tell me who you are"}""")
        peer.status(peer.next("git.status"), "r1", "a" to false)
        failed.await()
        peer.send("""{"type":"git.changed","tree":"/t","rev":"r2"}""")
        peer.status(peer.next("git.status"), "r2", "a" to true)
        assertEquals("Please tell me who you are", changes.first { it.head?.rev == "r2" }.error)
    }

    @Test
    fun `staging all reads the pages not here yet first`() = timed {
        val peer = shown()
        peer.status(peer.next("git.status"), "r1", "a" to false, next = 1)
        changes.first { it.head != null }
        val staging = async(thread) { host.git.stageAll("/t", ChangeSection.CHANGES) }
        peer.status(peer.next("git.status"), "r1", "a" to false, next = 1)
        peer.status(peer.next("git.status"), "r1", "b" to false)
        val asked = peer.next("git.stage")
        assertEquals(listOf("a", "b"), asked.getValue("paths").jsonArray.map { it.jsonPrimitive.content })
        peer.ack(asked)
        peer.status(peer.next("git.status"), "r2", "a" to true, "b" to true)
        staging.await()
        assertEquals(null, changes.value.bulk)
    }

    @Test
    fun `commit and push pushes only once the commit went through`() = timed {
        val peer = shown()
        peer.status(peer.next("git.status"), "r1", "a" to true)
        val failed = async(thread) { host.git.commit("/t", "Edit", CommitKind.PUSH, all = false) }
        peer.send("""{"type":"error","id":${peer.next("git.commit.create")["id"]},"message":"hook failed"}""")
        peer.status(peer.next("git.status"), "r1", "a" to true)
        assertFalse(failed.await())
        assertEquals(0, changes.value.committed)
        val pushed = async(thread) { host.git.commit("/t", "Edit", CommitKind.PUSH, all = false) }
        val commit = peer.next()
        assertEquals("nothing was pushed in between", "git.commit.create", commit.text("type"))
        peer.send("""{"type":"git.committed","id":${commit["id"]},"sha":"abc"}""")
        peer.status(peer.next("git.status"), "r2")
        peer.ack(peer.next("git.push"))
        peer.status(peer.next("git.status"), "r2")
        assertTrue(pushed.await())
        assertEquals(1, changes.value.committed)
    }

    @Test
    fun `a diff is read once for a rev, and a commit's for good`() = timed {
        val peer = shown()
        peer.status(peer.next("git.status"), "r1", "a" to false)
        changes.first { it.head != null }
        for (at in listOf(DiffAt.Working, DiffAt.Commit("abc"))) {
            val diff = async(thread) { host.git.diff("/t", "a", at) }
            peer.send("""{"type":"git.diff","id":${peer.next("git.diff")["id"]},"tree":"/t","path":"a","language":"text","added":1,"removed":0,"lines":[{"k":"a","n":1,"t":"x"}]}""")
            diff.await()
        }
        withContext(thread) { assertEquals("x", host.git.heldDiff("/t", "a", DiffAt.Working)?.lines?.single()?.text) }
        peer.send("""{"type":"git.changed","tree":"/t","rev":"r2"}""")
        peer.status(peer.next("git.status"), "r2", "a" to false)
        changes.first { it.head?.rev == "r2" }
        withContext(thread) {
            assertEquals(null, host.git.heldDiff("/t", "a", DiffAt.Working))
            assertEquals("x", host.git.heldDiff("/t", "a", DiffAt.Commit("abc"))?.lines?.single()?.text)
        }
    }

    @Test
    fun `stage all says so when the changes moved while they were read`() = timed {
        val peer = shown()
        peer.status(peer.next("git.status"), "r1", "a" to false, next = 1)
        changes.first { it.head?.rev == "r1" }
        val all = async(thread) { host.git.stageAll("/t", ChangeSection.CHANGES) }
        peer.status(peer.next("git.status"), "r1", "a" to false, next = 1)
        peer.status(peer.next("git.status"), "r2", "b" to false)
        all.await()
        assertEquals("The changes moved while they were read. Try again.", changes.value.error)
    }

    @Test
    fun `a failed push names the machine`() = timed {
        withContext(thread) { host.git.push("/t") }
        assertEquals("Not connected to studio", changes.value.error)
    }

    @Test
    fun `history switched to every branch drops the late page of the one before`() = timed {
        val peer = shown()
        fun answer(asked: JsonObject, sha: String) = peer.send("""{"type":"git.log","id":${asked["id"]},"tree":"/t","tips":{},"commits":[{"sha":"$sha","parents":[],"subject":"s","author":"a","at":1}],"more":false}""")
        val first = launch(thread) { host.git.loadHistory("/t") }
        val one = peer.next("git.log")
        launch(thread) { host.git.loadHistory("/t", all = true) }
        val every = peer.next("git.log")
        answer(one, "one")
        first.join()
        val waiting = host.git.history("/t").value
        assertTrue(waiting.commits.isEmpty() && waiting.loading)
        answer(every, "every")
        assertEquals(listOf("every"), host.git.history("/t").first { !it.loading }.commits.map { it.sha })
    }

    @Test
    fun `comparing again reads its diffs again, as the branch compared with may have moved`() = timed {
        val peer = shown()
        suspend fun compare() {
            val read = async(thread) { host.git.loadCompare("/t", "main") }
            peer.send("""{"type":"git.compare","id":${peer.next("git.compare")["id"]},"tree":"/t","against":"main","totals":{"files":1,"added":1,"removed":0},"files":[{"path":"a","status":"M"}]}""")
            read.await()
        }
        compare()
        val diff = async(thread) { host.git.diff("/t", "a", DiffAt.Base("main")) }
        peer.send("""{"type":"git.diff","id":${peer.next("git.diff")["id"]},"tree":"/t","path":"a","language":"text","added":1,"removed":0,"lines":[{"k":"a","n":1,"t":"x"}]}""")
        diff.await()
        assertTrue(withContext(thread) { host.git.heldDiff("/t", "a", DiffAt.Base("main")) } != null)
        compare()
        assertEquals(null, withContext(thread) { host.git.heldDiff("/t", "a", DiffAt.Base("main")) })
    }
}
