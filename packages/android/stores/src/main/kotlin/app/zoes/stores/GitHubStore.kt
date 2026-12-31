package app.zoes.stores

import app.zoes.client.ConnectionEvent
import app.zoes.client.DaemonConnection
import app.zoes.client.DaemonError
import app.zoes.wire.Caps
import app.zoes.wire.ClientMessage
import app.zoes.wire.Gate
import app.zoes.wire.GhChanged
import app.zoes.wire.GhPr
import app.zoes.wire.GhPrCreated
import app.zoes.wire.GhPrs
import app.zoes.wire.GhState
import app.zoes.wire.GhStatus
import app.zoes.wire.PrItem
import app.zoes.wire.PullRequest
import app.zoes.wire.ThreadComment
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private const val MERGING = "Merging…"

/** A short note after acting on a PR, with the resolve it can take back. */
data class PullRequestNotice(val id: Int, val text: String, val undo: Undo? = null) {
    /** `resolved`: what Undo sets the thread to. */
    data class Undo(val thread: String, val resolved: Boolean)
}

/** One tree's pull request as the PR screen shows it. */
data class TreePullRequest(
    /** Whether gh has answered for this tree since it was opened. */
    val loaded: Boolean = false,
    /** Why gh has no answer for the tree: missing, signedOut, noRemote or failed. */
    val problem: String? = null,
    /** Null once loaded means the branch has no PR. */
    val pr: PullRequest? = null,
    /** gh couldn't be asked, so `pr` is what it last said. */
    val stale: Boolean = false,
    /** When the machine last answered for the tree, in ms. */
    val at: Long? = null,
    /** Replies that didn't post, by thread, kept to retry or edit. */
    val unposted: Map<String, String> = emptyMap(),
    /** Replies typed and not sent, by thread. */
    val drafts: Map<String, String> = emptyMap(),
    /** What the tree's agent was sent to fix. */
    val sent: SentFixes? = null,
    /** What the PR screen's button says while gh works: "Merging…". */
    val busy: String? = null,
    val error: String? = null,
    /** Why the last merge attempt failed, shown by the merge button until the next attempt or until the PR's state changes. */
    val mergeError: String? = null,
    val notice: PullRequestNotice? = null,
) {
    /** A merge is under way: its button says so and nothing else may be pressed. */
    val merging get() = busy == MERGING

    /** What the agent still works on of what it was sent. */
    val fixing get() = pr?.let { sent?.left(it) }

    fun take(answer: GhPr, now: Long): TreePullRequest {
        val answered = copy(loaded = true, at = now, error = null)
        // A blip never turns a PR the phone holds into "no PR".
        if (answer.problem == GhState.FAILED && answer.pr == null && pr != null) return answered.copy(problem = null, stale = true)
        val moved = pr?.state != answer.pr?.state || pr?.gate != answer.pr?.gate || pr?.head != answer.pr?.head
        return answered.copy(problem = answer.problem, stale = answer.stale ?: false, pr = answer.pr, mergeError = mergeError.takeUnless { moved })
    }
}

/** A project's PRs, and why gh isn't keeping them fresh. `items` is null until the machine answers. */
data class ProjectPulls(val items: List<PrItem>? = null, val problem: String? = null, val error: String? = null)

/** How a PR merges, as `gh pr merge` names it, with the desktop's labels (github.rs `Method::label`). */
enum class MergeMethod(val wire: String, val label: String) {
    SQUASH("squash", "Squash and merge"),
    MERGE("merge", "Create a merge commit"),
    REBASE("rebase", "Rebase and merge"),
}

/** PRs, checks and review threads of one machine's trees. Used from `scope`'s thread only. */
class GitHubStore(private val connection: DaemonConnection, private val scope: CoroutineScope) {
    private val _status = MutableStateFlow<GhStatus?>(null)
    val status: StateFlow<GhStatus?> = _status.asStateFlow()
    private val trees = mutableMapOf<String, MutableStateFlow<TreePullRequest>>()
    private val lists = mutableMapOf<String, MutableStateFlow<ProjectPulls>>()
    private var notices = 0

    /** How long a notice with Undo stays, as the desktop's. */
    internal var noticeFor: Duration = 4.seconds

    fun pullRequest(tree: String): StateFlow<TreePullRequest> = tree(tree)

    fun list(project: String): StateFlow<ProjectPulls> = pulls(project)

    private fun tree(tree: String) = trees.getOrPut(tree) { MutableStateFlow(TreePullRequest()) }

    private fun pulls(project: String) = lists.getOrPut(project) { MutableStateFlow(ProjectPulls()) }

    fun on(event: ConnectionEvent) {
        when (event) {
            is ConnectionEvent.Connected -> {
                if (!event.hello.has(Caps.GH)) return
                scope.launch { checkStatus() }
                trees.keys.toList().forEach { scope.launch { refresh(it) } }
            }
            is ConnectionEvent.Message -> when (val message = event.message) {
                is GhChanged -> if (message.tree in trees) scope.launch { refresh(message.tree) }
                is GhStatus -> _status.value = message
                else -> Unit
            }
            is ConnectionEvent.Closed -> Unit
        }
    }

    /** Asks the machine for the tree's PR; it answers from its cache while that is fresh. */
    suspend fun refresh(tree: String) {
        val held = tree(tree)
        try {
            val answer = connection.request(ClientMessage.ReadPr(tree)) as GhPr
            held.update { it.take(answer, System.currentTimeMillis()) }
        } catch (e: DaemonError) {
            held.update { if (it.loaded) it else it.copy(error = describe(e)) }
        }
    }

    /** Retry and Check again: a missing or signed-out gh is checked first, as a ready one clears that at once. */
    suspend fun recheck(tree: String) {
        if (ghUnready(tree(tree).value.problem)) checkStatus(tree)
        refresh(tree)
    }

    suspend fun checkStatus(tree: String? = null) {
        try {
            _status.value = connection.request(ClientMessage.CheckGh(tree)) as GhStatus
        } catch (_: DaemonError) {
            // What gh last said stands until the machine can be asked.
        }
    }

    suspend fun refreshList(project: String) {
        val held = pulls(project)
        try {
            val list = connection.request(ClientMessage.ListPrs(project)) as GhPrs
            held.value = ProjectPulls(list.items, list.problem)
        } catch (e: DaemonError) {
            held.update { it.copy(error = describe(e)) }
        }
    }

    /** The list's Check again: gh.status first, as a ready gh clears the problem at once. */
    suspend fun recheckList(project: String) {
        if (pulls(project).value.problem != null) checkStatus()
        refreshList(project)
    }

    /**
     * Pushes the tree's branch and opens its PR; the screen shows it at once. Null once opened, else why it wasn't.
     * Goes on when the caller stops waiting.
     */
    suspend fun create(tree: String, title: String, body: String, draft: Boolean, base: String?): String? = scope.async {
        val held = tree(tree)
        held.update { it.copy(busy = if (draft) "Creating draft PR…" else "Creating PR…") }
        try {
            val message = ClientMessage.CreatePr(tree, title, body, draft, base)
            val made = connection.request(message, 180.seconds) as GhPrCreated
            val into = base?.let { " into $it" }.orEmpty()
            say(tree, (if (draft) "Opened draft PR #" else "Opened PR #") + made.number + into)
            refresh(tree)
            null
        } catch (e: DaemonError) {
            describe(e)
        } finally {
            held.update { it.copy(busy = null) }
        }
    }.await()

    fun merge(tree: String, method: MergeMethod): Job = scope.launch {
        val held = tree(tree)
        val pr = held.value.pr ?: return@launch
        if (held.value.busy != null) return@launch
        held.update { it.copy(mergeError = null) }
        act(held, MERGING, failure = { why -> held.update { it.copy(mergeError = why) } }) {
            connection.request(ClientMessage.MergePr(tree, pr.number, method.wire), 90.seconds)
            held.update { it.copy(pr = pr.merged()) }
            say(tree, "Merged PR #${pr.number} into ${pr.base}")
        }
    }

    fun markReady(tree: String): Job = scope.launch {
        val held = tree(tree)
        val pr = held.value.pr ?: return@launch
        act(held, "Marking ready…", failure = { why -> held.update { it.copy(error = why) } }) {
            connection.request(ClientMessage.ReadyPr(tree, pr.number), 90.seconds)
            held.update { it.copy(pr = pr.ready()) }
        }
    }

    /** Shows the reply at once as yours; a failure takes it back out and keeps it under its thread as not posted. */
    fun reply(tree: String, thread: String, body: String, at: Long = System.currentTimeMillis() / 1000): Job = scope.launch {
        val held = tree(tree)
        val text = body.trim()
        val pr = held.value.pr
        if (text.isEmpty() || pr == null) return@launch
        val comment = ThreadComment(_status.value?.login ?: "You", text, at)
        held.update { it.copy(pr = pr.replying(thread, comment), unposted = it.unposted - thread, drafts = it.drafts - thread) }
        try {
            connection.request(ClientMessage.ReplyThread(tree, thread, text), 60.seconds)
        } catch (_: DaemonError) {
            held.update { it.copy(pr = it.pr?.withoutReply(thread, comment), unposted = it.unposted + (thread to text)) }
        }
    }

    fun draft(tree: String, thread: String, text: String) {
        tree(tree).update { it.copy(drafts = if (text.isEmpty()) it.drafts - thread else it.drafts + (thread to text)) }
    }

    /** Takes a reply that didn't post off its thread: to edit, back into its draft, else dropped. */
    fun unpost(tree: String, thread: String, edit: Boolean) {
        tree(tree).update {
            val kept = it.unposted[thread]
            it.copy(drafts = if (edit && kept != null) it.drafts + (thread to kept) else it.drafts, unposted = it.unposted - thread)
        }
    }

    /** Records threads, checks or the conflict as sent to the tree's agent. */
    fun markSent(tree: String, threads: List<String> = emptyList(), checks: List<String> = emptyList(), conflict: Boolean = false) {
        tree(tree).update {
            val pr = it.pr ?: return
            it.copy(sent = SentFixes.adding(it.sent, pr, threads, checks, conflict))
        }
    }

    /** A failure from outside the store, shown as the PR screen's own are. */
    fun fail(tree: String, why: String?) = tree(tree).update { it.copy(error = why) }

    /** Resolves or reopens a thread at once, with Undo unless this is the undo; a failure flips it back. */
    fun resolve(tree: String, thread: String, resolved: Boolean, undoable: Boolean = true): Job = scope.launch {
        val held = tree(tree)
        val pr = held.value.pr ?: return@launch
        held.update { it.copy(pr = pr.resolving(thread, resolved), notice = null) }
        if (undoable) {
            val text = if (resolved) "Resolved the conversation" else "Reopened the conversation"
            say(tree, text, PullRequestNotice.Undo(thread, !resolved))
        }
        try {
            connection.request(ClientMessage.ResolveThread(tree, thread, resolved), 60.seconds)
        } catch (e: DaemonError) {
            held.update { it.copy(pr = it.pr?.resolving(thread, !resolved), error = "Couldn't update the conversation: ${describe(e)}") }
        }
    }

    fun undo(tree: String) {
        val undo = tree(tree).value.notice?.undo ?: return
        resolve(tree, undo.thread, undo.resolved, undoable = false)
    }

    /** All gh or git said, as the desktop shows it, else why the request never got there. */
    fun describe(error: DaemonError): String =
        (error as? DaemonError.Server)?.error?.detail ?: error.message.orEmpty()

    private suspend fun act(held: MutableStateFlow<TreePullRequest>, busy: String, failure: (String) -> Unit, body: suspend () -> Unit) {
        if (held.value.busy != null) return
        held.update { it.copy(busy = busy, error = null) }
        try {
            body()
        } catch (e: DaemonError) {
            failure(describe(e))
        } finally {
            held.update { it.copy(busy = null) }
        }
    }

    private fun say(tree: String, text: String, undo: PullRequestNotice.Undo? = null) {
        val id = ++notices
        val held = tree(tree)
        held.update { it.copy(notice = PullRequestNotice(id, text, undo)) }
        scope.launch {
            delay(noticeFor)
            held.update { if (it.notice?.id == id) it.copy(notice = null) else it }
        }
    }

    companion object {
        /** gh itself can't be asked, as opposed to the tree having no GitHub remote or GitHub not answering. */
        fun ghUnready(problem: String?) = problem == GhState.MISSING || problem == GhState.SIGNED_OUT
    }
}

fun PullRequest.merged(): PullRequest = copy(state = "MERGED", gate = Gate.DONE)

/** gh's next answer says what holds it back now; until then it is checked. */
fun PullRequest.ready(): PullRequest = copy(draft = false, gate = if (gate == Gate.DRAFT) Gate.CHECKING else gate)

fun PullRequest.replying(thread: String, comment: ThreadComment): PullRequest =
    copy(threads = threads.map { if (it.id == thread) it.copy(comments = it.comments + comment) else it })

fun PullRequest.withoutReply(thread: String, comment: ThreadComment): PullRequest = copy(
    threads = threads.map {
        val at = it.comments.lastIndexOf(comment)
        if (it.id == thread && at >= 0) it.copy(comments = it.comments.filterIndexed { i, _ -> i != at }) else it
    },
)

fun PullRequest.resolving(thread: String, resolved: Boolean): PullRequest =
    copy(threads = threads.map { if (it.id == thread) it.copy(resolved = resolved) else it })
