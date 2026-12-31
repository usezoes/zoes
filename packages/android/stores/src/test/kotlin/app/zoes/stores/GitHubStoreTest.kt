package app.zoes.stores

import app.zoes.client.Credentials
import app.zoes.client.FakeDaemon
import app.zoes.client.text
import app.zoes.wire.Gate
import app.zoes.wire.GhPr
import app.zoes.wire.GhState
import app.zoes.wire.PullRequest
import app.zoes.wire.ThreadComment
import app.zoes.wire.WireJson
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GitHubStoreTest {
    private val daemon = FakeDaemon()
    private val thread = Dispatchers.Default.limitedParallelism(1)
    private val scope = CoroutineScope(thread)
    private val host = HostModel(Credentials(daemon.host, "tok", "d1", "studio", "android-test"), scope, OkHttpClient())
    private val github get() = host.github
    private val pr get() = github.pullRequest("/t")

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

    /** `block` on the store's thread, once what it launched has run to its first wait. */
    private suspend fun <T> act(block: () -> T): T = withContext(thread) { block() }.also { withContext(thread) {} }

    private suspend fun FakeDaemon.Peer.next(type: String): JsonObject {
        while (true) next().let { if (it.text("type") == type) return it }
    }

    private fun FakeDaemon.Peer.answer(asked: JsonObject, held: PullRequest? = samplePr()) {
        val body = held?.let { ""","pr":${WireJson.encodeToString(PullRequest.serializer(), it)}""" }.orEmpty()
        send("""{"type":"gh.pr","id":${asked["id"]},"tree":"/t"$body}""")
    }

    private fun FakeDaemon.Peer.ack(asked: JsonObject) = send("""{"type":"ack","id":${asked["id"]}}""")

    private fun FakeDaemon.Peer.refuse(asked: JsonObject, message: String, detail: String? = null) =
        send("""{"type":"error","id":${asked["id"]},"message":"$message"${detail?.let { ""","detail":"$it"""" }.orEmpty()}}""")

    private suspend fun CoroutineScope.shown(held: PullRequest = samplePr()): FakeDaemon.Peer {
        val peer = online()
        val read = async(thread) { github.refresh("/t") }
        peer.answer(peer.next("gh.pr"), held)
        read.await()
        return peer
    }

    @Test
    fun `a gh failure keeps the PR the phone holds, marked stale, instead of saying there is none`() {
        val held = TreePullRequest().take(GhPr("/t", pr = samplePr()), 1)
        val blip = held.take(GhPr("/t", problem = GhState.FAILED), 2)
        assertNotNull(blip.pr)
        assertTrue(blip.stale)
        assertNull(blip.problem)
        assertFalse(blip.take(GhPr("/t", pr = samplePr()), 3).stale)
    }

    @Test
    fun `a stale answer marks the PR stale, and a failure before any PR is the tree's problem`() {
        assertTrue(TreePullRequest().take(GhPr("/t", pr = samplePr(), stale = true), 1).stale)
        val failed = TreePullRequest().take(GhPr("/t", problem = GhState.FAILED), 1)
        assertEquals(GhState.FAILED, failed.problem)
        assertNull(failed.pr)
        assertTrue(failed.loaded)
    }

    @Test
    fun `only a missing or signed-out gh is gh's own problem, which Check again asks about first`() {
        assertTrue(GitHubStore.ghUnready(GhState.MISSING) && GitHubStore.ghUnready(GhState.SIGNED_OUT))
        assertFalse(GitHubStore.ghUnready(GhState.NO_REMOTE) || GitHubStore.ghUnready(GhState.FAILED) || GitHubStore.ghUnready(null))
    }

    @Test
    fun `a merge failure stays through an answer that shows the same state, and goes once the PR's state is different`() {
        val failed = TreePullRequest().take(GhPr("/t", pr = samplePr()), 1).copy(mergeError = "main moved")
        assertEquals("main moved", failed.take(GhPr("/t", pr = samplePr(title = "Renamed")), 2).mergeError)
        assertNull(failed.take(GhPr("/t", pr = samplePr(gate = Gate.READY)), 2).mergeError)
    }

    @Test
    fun `gh changed reads again only a tree the phone has open`() = timed {
        val peer = shown()
        peer.send("""{"type":"gh.changed","tree":"/never/opened"}""")
        peer.send("""{"type":"gh.changed","tree":"/t"}""")
        val asked = peer.next("gh.pr")
        assertEquals("/t", asked.text("tree"))
        peer.answer(asked, samplePr(title = "Renamed"))
        assertEquals("Renamed", pr.first { it.pr?.title == "Renamed" }.pr?.title)
    }

    @Test
    fun `a reply shows at once, and a refused one leaves the thread but stays as not posted`() = timed {
        val peer = shown()
        val sent = act {
            github.draft("/t", "1", "Capped at 5.")
            github.reply("/t", "1", "  Capped at 5.  ", at = 1)
        }
        assertEquals(2, pr.value.pr?.threads?.first()?.comments?.size)
        val asked = peer.next("gh.thread.reply")
        assertEquals("Capped at 5.", asked.text("body"))
        peer.refuse(asked, "gh failed")
        sent.join()
        assertEquals(1, pr.value.pr?.threads?.first()?.comments?.size)
        assertEquals(mapOf("1" to "Capped at 5."), pr.value.unposted)
        assertEquals(emptyMap<String, String>(), pr.value.drafts)
        assertNull(pr.value.error)
        act { github.unpost("/t", "1", edit = true) }
        assertEquals(mapOf("1" to "Capped at 5."), pr.value.drafts)
        assertTrue(pr.value.unposted.isEmpty())
    }

    @Test
    fun `a resolve shows at once with Undo, and a refused one flips back saying all gh said`() = timed {
        val peer = shown()
        val sent = act { github.resolve("/t", "1", true) }
        assertTrue(pr.value.pr!!.threads.first().resolved)
        assertEquals(PullRequestNotice.Undo("1", false), pr.value.notice?.undo)
        peer.refuse(peer.next("gh.thread.resolve"), "gh failed", detail = "HTTP 502")
        sent.join()
        assertFalse(pr.value.pr!!.threads.first().resolved)
        assertEquals("Couldn't update the conversation: HTTP 502", pr.value.error)
    }

    @Test
    fun `undo resolves back without offering another undo`() = timed {
        val peer = shown()
        act { github.resolve("/t", "3", false) }
        assertEquals("Reopened the conversation", pr.value.notice?.text)
        peer.ack(peer.next("gh.thread.resolve"))
        act { github.undo("/t") }
        assertNull(pr.value.notice)
        assertEquals("true", peer.next("gh.thread.resolve").text("resolved"))
    }

    @Test
    fun `a notice goes after a while`() = timed {
        val peer = shown()
        act {
            github.noticeFor = 20.milliseconds
            github.resolve("/t", "1", true)
        }
        peer.ack(peer.next("gh.thread.resolve"))
        assertNull(pr.first { it.notice == null }.notice)
    }

    @Test
    fun `a merge shows it is under way, and a refused one says why by the merge button, not in an alert`() = timed {
        val peer = shown(samplePr(gate = Gate.READY))
        val sent = act { github.merge("/t", MergeMethod.SQUASH) }
        assertTrue(pr.value.merging)
        val asked = peer.next("gh.pr.merge")
        assertEquals("squash", asked.text("method"))
        peer.refuse(asked, "main moved")
        sent.join()
        assertEquals("OPEN", pr.value.pr?.state)
        assertNull(pr.value.busy)
        assertEquals("main moved", pr.value.mergeError)
        assertNull(pr.value.error)
        val again = act { github.merge("/t", MergeMethod.SQUASH) }
        assertNull(pr.value.mergeError)
        peer.ack(peer.next("gh.pr.merge"))
        again.join()
        assertEquals("MERGED", pr.value.pr?.state)
        assertEquals("Merged PR #12 into main", pr.value.notice?.text)
    }

    @Test
    fun `opening a PR says so and reads it, and a refused one says why`() = timed {
        val peer = online()
        val refused = async(thread) { github.create("/t", "Title", "", draft = false, base = "main") }
        peer.refuse(peer.next("gh.pr.create"), "To github.com:acme/app.git", detail = "rejected: non-fast-forward")
        assertEquals("rejected: non-fast-forward", refused.await())
        val made = async(thread) { github.create("/t", "Title", "Body", draft = true, base = "main") }
        val asked = peer.next("gh.pr.create")
        assertEquals("Creating draft PR…", pr.value.busy)
        peer.send("""{"type":"gh.pr.created","id":${asked["id"]},"number":119,"url":"u"}""")
        peer.answer(peer.next("gh.pr"))
        assertNull(made.await())
        assertEquals("Opened draft PR #119 into main", pr.value.notice?.text)
        assertNull(pr.value.busy)
    }

    @Test
    fun `a project's list keeps why gh isn't keeping it fresh`() = timed {
        val peer = online()
        val first = async(thread) { github.refreshList("/p") }
        var asked = peer.next("gh.prs")
        peer.send("""{"type":"gh.prs","id":${asked["id"]},"items":[],"problem":"signedOut"}""")
        first.await()
        assertEquals(ProjectPulls(emptyList(), GhState.SIGNED_OUT), github.list("/p").value)
        val again = async(thread) { github.recheckList("/p") }
        asked = peer.next("gh.status")
        peer.send("""{"type":"gh.status","id":${asked["id"]},"state":"ready","login":"me"}""")
        asked = peer.next("gh.prs")
        peer.send("""{"type":"gh.prs","id":${asked["id"]},"items":[]}""")
        again.await()
        assertNull(github.list("/p").value.problem)
    }

    @Test
    fun `acting on a PR edits it as gh will report it next`() {
        val held = samplePr()
        assertEquals("MERGED" to Gate.DONE, held.merged().let { it.state to it.gate })
        val ready = held.copy(draft = true, gate = Gate.DRAFT).ready()
        assertEquals(false to Gate.CHECKING, ready.draft to ready.gate)
        val comment = ThreadComment("me", "ok", 5)
        val replied = held.replying("1", comment)
        assertEquals(comment, replied.threads.first().comments.last())
        assertEquals(held, replied.withoutReply("1", comment))
        assertTrue(held.resolving("2", true).threads[1].resolved)
        assertEquals(held, held.resolving("nope", true))
    }

    @Test
    fun `merge methods read as the desktop's menu`() {
        assertEquals(listOf("Squash and merge", "Create a merge commit", "Rebase and merge"), MergeMethod.entries.map { it.label })
        assertEquals(listOf("squash", "merge", "rebase"), MergeMethod.entries.map { it.wire })
    }
}
