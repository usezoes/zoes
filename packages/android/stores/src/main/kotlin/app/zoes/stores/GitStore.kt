package app.zoes.stores

import app.zoes.client.ConnectionEvent
import app.zoes.client.DaemonConnection
import app.zoes.client.DaemonError
import app.zoes.diff.ChangeSection
import app.zoes.diff.CommitKind
import app.zoes.diff.DiffDocument
import app.zoes.wire.ClientMessage
import app.zoes.wire.CommitDetail
import app.zoes.wire.DiffAt
import app.zoes.wire.ErrorCode
import app.zoes.wire.GitChanged
import app.zoes.wire.GitCompare
import app.zoes.wire.GitDiff
import app.zoes.wire.GitLog
import app.zoes.wire.GitStatus
import app.zoes.wire.Limits
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Status, diffs, history and commits of the trees one machine shows. Used from `scope`'s thread only. */
class GitStore(private val connection: DaemonConnection, private val scope: CoroutineScope) {
    private data class DiffKey(val tree: String, val path: String, val at: DiffAt, val rev: String, val ignoreWhitespace: Boolean, val context: Int?)

    private val changes = mutableMapOf<String, MutableStateFlow<TreeChanges>>()
    private val histories = mutableMapOf<String, MutableStateFlow<TreeHistory>>()
    private val compares = mutableMapOf<Pair<String, String>, MutableStateFlow<TreeCompare>>()
    private val commits = mutableMapOf<String, CommitDetail>()

    /** The last few diffs opened, so stepping between files doesn't read them again. */
    private val diffs = object : LinkedHashMap<DiffKey, DiffDocument>() {
        override fun removeEldestEntry(eldest: Map.Entry<DiffKey, DiffDocument>) = size > 24
    }

    /** How many screens show each tree; the machine watches those. */
    private val shown = mutableMapOf<String, Int>()
    private var watched = emptySet<String>()

    /** Trees in no project, as a thread's folder is. The machine refuses a whole watch for one of them. */
    private val outside = mutableSetOf<String>()
    private val watching = Mutex()

    fun changes(tree: String): StateFlow<TreeChanges> = tree(tree)

    fun history(tree: String): StateFlow<TreeHistory> = log(tree)

    /** What `tree` committed since it left `against`. */
    fun compare(tree: String, against: String): StateFlow<TreeCompare> = comparison(tree, against)

    /** Runs `block` for as long as the machine is held, so a write outlives the screen that asked for it. */
    fun launch(block: suspend GitStore.() -> Unit) {
        scope.launch { block() }
    }

    fun dismissError(tree: String) = tree(tree).update { it.copy(error = null) }

    fun dismissHistoryError(tree: String) = log(tree).update { it.copy(error = null) }

    private fun tree(tree: String) = changes.getOrPut(tree) { MutableStateFlow(TreeChanges()) }

    private fun log(tree: String) = histories.getOrPut(tree) { MutableStateFlow(TreeHistory()) }

    private fun comparison(tree: String, against: String) = compares.getOrPut(tree to against) { MutableStateFlow(TreeCompare()) }

    fun on(event: ConnectionEvent) {
        when (event) {
            is ConnectionEvent.Connected -> {
                watched = emptySet()
                outside.clear()
                watch()
                shown.keys.forEach { scope.launch { refresh(it) } }
            }
            is ConnectionEvent.Closed -> changes.values.forEach { it.update { t -> t.copy(busy = null) } }
            is ConnectionEvent.Message -> {
                val moved = event.message as? GitChanged ?: return
                val tree = changes[moved.tree] ?: return
                if (tree.value.head?.rev == moved.rev) return
                tree.update { it.copy(stale = true) }
                if (moved.tree in shown) scope.launch { refresh(moved.tree) }
            }
        }
    }

    /** A screen showing `tree` appeared: its status loads, and the machine starts watching it. */
    fun show(tree: String) {
        shown[tree] = (shown[tree] ?: 0) + 1
        watch()
        // Nobody watched it since it was last on screen, so what is held may be old.
        if (shown[tree] == 1) scope.launch { refresh(tree) }
    }

    fun hide(tree: String) {
        val screens = shown[tree] ?: return
        if (screens > 1) shown[tree] = screens - 1 else shown -= tree
        watch()
    }

    /** Tells the machine which trees to watch, one message at a time, so it ends on the newest set. */
    private fun watch() {
        scope.launch {
            watching.withLock {
                val now = shown.keys - outside
                if (now == watched) return@launch
                try {
                    connection.request(ClientMessage.Watch(now.sorted()))
                    watched = now
                } catch (_: DaemonError) {
                    // The next hello watches them again.
                }
            }
        }
    }

    /** Reads the pages held again and swaps them in at once, so rows keep their place. */
    suspend fun refresh(tree: String) = read(tree) { pages(tree, upTo = it.files.size) }

    /** Reads every page not held yet, so a section-wide action sees every file; false when that couldn't be done. */
    private suspend fun complete(tree: String): Boolean {
        val held = tree(tree)
        if (!held.value.complete) read(tree) { pages(tree, upTo = Int.MAX_VALUE) }
        if (!held.value.complete) held.update { it.copy(error = it.error ?: "The changes moved while they were read. Try again.") }
        return held.value.complete
    }

    private suspend fun read(tree: String, pages: suspend (TreeChanges) -> List<GitStatus>) {
        val held = tree(tree)
        val before = held.value
        held.update { it.copy(loading = true) }
        try {
            val read = pages(before)
            held.update { it.take(read, before.generation) }
        } catch (e: DaemonError) {
            if ((e as? DaemonError.Server)?.error?.code == ErrorCode.NOT_A_TREE && outside.add(tree)) watch()
            held.update { it.copy(error = e.message) }
        } finally {
            held.update { it.copy(loading = false) }
        }
    }

    /** The next page of files, as the list scrolls near its end. */
    suspend fun loadMore(tree: String) {
        val held = tree(tree)
        val before = held.value
        val cursor = before.nextCursor?.takeIf { !before.loading } ?: return
        held.update { it.copy(loading = true) }
        try {
            val page = page(tree, cursor)
            held.update { it.extend(page, cursor, before.generation) }
        } catch (e: DaemonError) {
            held.update { it.copy(error = e.message) }
        } finally {
            held.update { it.copy(loading = false) }
        }
    }

    /** Pages from the first until `upTo` files are read or the list ends; one from a newer read ends the run. */
    private suspend fun pages(tree: String, upTo: Int): List<GitStatus> {
        val limit = if (upTo > Limits.STATUS_PAGE) minOf(upTo, Limits.STATUS_PAGE_MAX) else null
        val pages = mutableListOf(page(tree, cursor = null, limit))
        while (pages.sumOf { it.files.size } < upTo) {
            val next = page(tree, pages.last().nextCursor ?: break, limit)
            if (next.rev != pages.first().rev) break
            pages += next
        }
        return pages
    }

    private suspend fun page(tree: String, cursor: Int?, limit: Int? = null) = connection.request(ClientMessage.Status(tree, cursor, limit)) as GitStatus

    /**
     * A diff ready to draw; `context` is how many unchanged lines show around each change.
     * @throws DaemonError
     */
    suspend fun diff(tree: String, path: String, at: DiffAt, ignoreWhitespace: Boolean = false, context: Int? = null): DiffDocument {
        val key = key(tree, path, at, ignoreWhitespace, context)
        diffs[key]?.let { return it }
        val diff = connection.request(ClientMessage.Diff(tree, path, at, context, true.takeIf { ignoreWhitespace })) as GitDiff
        return withContext(Dispatchers.Default) { DiffDocument(diff) }.also { diffs[key] = it }
    }

    /** The diff if it was opened lately, so a screen draws it on its first frame. */
    fun heldDiff(tree: String, path: String, at: DiffAt, ignoreWhitespace: Boolean = false, context: Int? = null): DiffDocument? =
        diffs[key(tree, path, at, ignoreWhitespace, context)]

    /** A commit's diffs never change; the others do with the tree. */
    private fun key(tree: String, path: String, at: DiffAt, ignoreWhitespace: Boolean, context: Int?) =
        DiffKey(tree, path, at, if (at is DiffAt.Commit) "" else tree(tree).value.head?.rev.orEmpty(), ignoreWhitespace, context)

    /** The next page of history, continuing the graph's lanes. */
    suspend fun loadHistory(tree: String, all: Boolean = false) {
        val held = log(tree)
        held.update { if (it.all == all) it else TreeHistory(all = all, generation = it.generation + 1) }
        if (!held.value.more) return
        readLog(held) { from, settle ->
            // A page whose tips moved empties the list, and then no row is left to ask for the first one again.
            do {
                val skip = held.value.commits.size
                val log = connection.request(ClientMessage.Log(tree, true.takeIf { all }, skip.takeIf { it > 0 })) as GitLog
                settle { take(log, skip) }
            } while (held.value.let { it.generation == from && it.commits.isEmpty() && it.more })
        }
    }

    /** Reads the first page again, as after a commit. */
    suspend fun refreshHistory(tree: String) {
        val held = log(tree)
        readLog(held) { _, settle ->
            val log = connection.request(ClientMessage.Log(tree, true.takeIf { held.value.all })) as GitLog
            settle { takeFirst(log) }
        }
    }

    private suspend fun readLog(held: MutableStateFlow<TreeHistory>, read: suspend (from: Int, settle: (TreeHistory.() -> TreeHistory) -> Unit) -> Unit) {
        if (held.value.loading) return
        held.update { it.copy(loading = true) }
        val generation = held.value.generation
        fun settle(change: TreeHistory.() -> TreeHistory) = held.update { if (it.generation == generation) it.change() else it }
        try {
            read(generation, ::settle)
        } catch (e: DaemonError) {
            settle { copy(error = e.message) }
        } finally {
            settle { copy(loading = false) }
        }
    }

    /** Reads a compare's first page again, or with `more` its next one. A first-page read overtakes any under way. */
    suspend fun loadCompare(tree: String, against: String, more: Boolean = false) {
        val held = comparison(tree, against)
        if (more && held.value.loading) return
        val cursor = if (more) held.value.nextCursor ?: return else 0
        held.update { it.copy(loading = true, generation = if (more) it.generation else it.generation + 1) }
        val generation = held.value.generation
        fun settle(change: TreeCompare.() -> TreeCompare) = held.update { if (it.generation == generation) it.change().copy(loading = false) else it }
        try {
            val page = connection.request(ClientMessage.Compare(tree, against, cursor.takeIf { it > 0 })) as GitCompare
            // The ref may have moved, which no tree's rev shows.
            if (!more) diffs.keys.removeAll { it.tree == tree && it.at == DiffAt.Base(against) }
            settle { take(page, cursor, generation) }
        } catch (e: DaemonError) {
            settle { if ((e as? DaemonError.Server)?.error?.code == "unknown_ref") copy(missing = true) else copy(error = e.message) }
        } finally {
            settle { this }
        }
    }

    fun heldCommit(sha: String): CommitDetail? = commits[sha]

    /** @throws DaemonError */
    suspend fun commit(tree: String, sha: String): CommitDetail =
        commits[sha] ?: (connection.request(ClientMessage.ReadCommit(tree, sha)) as CommitDetail).also { commits[sha] = it }

    /** Flips the rows at once, then asks the machine; the read after it settles them. */
    suspend fun stage(tree: String, paths: Collection<String>, staged: Boolean) {
        tree(tree).update { it.flip(paths, staged) }
        write(tree) { connection.request(ClientMessage.Stage(tree, paths.toList(), staged)) }
    }

    /** Stages every file of Changes, or unstages every staged one, reading the pages not held yet first. */
    suspend fun stageAll(tree: String, section: ChangeSection) {
        val held = tree(tree)
        if (held.value.bulk != null) return
        held.update { it.copy(bulk = section) }
        try {
            if (complete(tree)) held.value.paths(section).takeIf { it.isNotEmpty() }?.let { stage(tree, it, staged = section == ChangeSection.CHANGES) }
        } finally {
            held.update { it.copy(bulk = null) }
        }
    }

    suspend fun discard(tree: String, paths: Collection<String>) = write(tree) { connection.request(ClientMessage.Discard(tree, paths.toList())) }

    /** Commits, then pushes when asked; true when everything asked for went through. */
    suspend fun commit(tree: String, message: String, kind: CommitKind, all: Boolean): Boolean {
        val amend = kind == CommitKind.AMEND
        val committed = write(tree, if (amend) "Amending…" else "Committing…") {
            connection.request(ClientMessage.Commit(tree, message, true.takeIf { amend }, true.takeIf { all }), 120.seconds)
        }
        if (committed) tree(tree).update { it.copy(committed = it.committed + 1) }
        return committed && (kind != CommitKind.PUSH || push(tree))
    }

    /** `lease` replaces what HEAD rewrote on the remote. */
    suspend fun push(tree: String, lease: Boolean = false): Boolean =
        write(tree, "Pushing…") { connection.request(ClientMessage.Push(tree, true.takeIf { lease }), 150.seconds) }

    suspend fun pull(tree: String): Boolean = write(tree, "Pulling…") { connection.request(ClientMessage.Pull(tree), 150.seconds) }

    private suspend fun write(tree: String, busy: String? = null, send: suspend () -> Unit): Boolean {
        val held = tree(tree)
        held.update { it.copy(busy = busy ?: it.busy, error = null) }
        val failure = try {
            send()
            null
        } catch (e: DaemonError) {
            e.message
        }
        refresh(tree)
        held.update { it.copy(busy = if (busy != null) null else it.busy, error = failure ?: it.error) }
        return failure == null
    }
}
