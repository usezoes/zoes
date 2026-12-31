package app.zoes.stores

import app.zoes.client.ConnectionEvent
import app.zoes.client.DaemonConnection
import app.zoes.client.DaemonError
import app.zoes.wire.ClientMessage
import app.zoes.wire.FileKind
import app.zoes.wire.FilesFound
import app.zoes.wire.FsList
import app.zoes.wire.FsRead
import app.zoes.wire.GitChanged
import app.zoes.wire.Limits
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** How many previews stay cached; images can be 20 MB each. */
internal const val PREVIEWS_KEPT = 8

/** How much of images they may hold together, as sent in base64: a phone's heap is a few hundred MB. */
internal const val IMAGES_KEPT = 64_000_000

sealed interface PreviewPhase {
    data object Loading : PreviewPhase

    data class Loaded(val read: FsRead) : PreviewPhase

    data class Failed(val why: String) : PreviewPhase

    /** The path is a folder. */
    data object Folder : PreviewPhase
}

/** One file's preview. `notice` is why a reload over what shows failed. */
data class FilePreview(val phase: PreviewPhase = PreviewPhase.Loading, val notice: String? = null) {
    val read get() = (phase as? PreviewPhase.Loaded)?.read

    /** The last read failed, so a reconnect reads it again. */
    val lastReadFailed get() = phase is PreviewPhase.Failed || notice != null

    fun loaded(read: FsRead) = FilePreview(PreviewPhase.Loaded(read))

    /** A failed reload keeps what showed and says why over it. */
    fun failed(why: String) = if (phase is PreviewPhase.Loaded) copy(notice = why) else FilePreview(PreviewPhase.Failed(why))

    /** A preview that failed shows it loads again. */
    fun reading() = if (phase is PreviewPhase.Failed) copy(phase = PreviewPhase.Loading) else this
}

/** File trees, previews and go-to-file for one machine's trees. Used from `scope`'s thread only. */
class FilesStore(private val connection: DaemonConnection, private val scope: CoroutineScope) {
    private val trees = mutableMapOf<String, MutableStateFlow<TreeFiles>>()

    /** Least recently opened first, so the eldest is dropped. */
    private val previews = object : LinkedHashMap<Pair<String, String>, MutableStateFlow<FilePreview>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: Map.Entry<Pair<String, String>, MutableStateFlow<FilePreview>>) = size > PREVIEWS_KEPT
    }

    private val _filter = MutableStateFlow(FileFilter())

    /** What every tree hides. */
    val filter: StateFlow<FileFilter> = _filter.asStateFlow()

    fun filter(filter: FileFilter) {
        _filter.value = filter
        trees.values.forEach { tree -> tree.update { it.copy(filter = filter) } }
    }

    /** The tree's state, made on first ask without loading; `open` loads it. */
    fun tree(tree: String): StateFlow<TreeFiles> = files(tree)

    private fun files(tree: String) = trees.getOrPut(tree) { MutableStateFlow(TreeFiles(filter = _filter.value)) }

    /** Lists the root and every open folder again; the first open lists the root. */
    fun open(tree: String) = files(tree).value.files.shown.forEach { list(tree, it) }

    /** Opens a folder and those holding it, as a route to a folder asks. */
    fun reveal(tree: String, dir: String) = files(tree).update { it.copy(files = it.files.reveal(dir)) }

    /** Opens or folds a folder; an opened one shows what it held last time while it is listed again. */
    fun toggle(tree: String, dir: String) {
        val held = files(tree)
        held.update { it.copy(files = it.files.toggle(dir)) }
        if (dir in held.value.files.open) list(tree, dir)
    }

    /** Lists a folder, again when it failed. */
    fun list(tree: String, dir: String) {
        val held = files(tree)
        held.update { it.asked(dir) }
        scope.launch {
            try {
                val list = connection.request(ClientMessage.ListDir(tree, dir)) as FsList
                held.update { it.listed(list.dir, list.entries) }
            } catch (e: DaemonError) {
                held.update { it.failed(dir, describe(e), refused = e is DaemonError.Server) }
            }
        }
    }

    /** The file's preview, cached; `load` fetches it. */
    fun preview(tree: String, path: String): StateFlow<FilePreview> = previewed(tree, path)

    private fun previewed(tree: String, path: String) = previews.getOrPut(tree to path) { MutableStateFlow(FilePreview()) }

    /** Reads the file again; what shows changes only if the file did. */
    fun load(tree: String, path: String) {
        val held = previewed(tree, path)
        held.update { it.reading() }
        scope.launch {
            try {
                val read = connection.request(ClientMessage.ReadFile(tree, path)) as FsRead
                if (folder(tree, path, read)) held.value = FilePreview(PreviewPhase.Folder) else held.update { it.loaded(read) }
                trim()
            } catch (e: DaemonError) {
                held.update { it.failed(describe(e)) }
            }
        }
    }

    /** Drops the least recently opened images past [IMAGES_KEPT], never the last one opened. */
    private fun trim() {
        val images = previews.entries.mapNotNull { (key, it) -> it.value.read?.data?.let { data -> key to data.length } }
        var held = images.sumOf { it.second }
        for ((key, size) in images.dropLast(1)) {
            if (held <= IMAGES_KEPT) return
            previews.remove(key)
            held -= size
        }
    }

    /** fs.read can't tell a folder from a file it can't read; a folder lists. */
    private suspend fun folder(tree: String, path: String, read: FsRead): Boolean {
        if (read.kind != FileKind.UNREADABLE || read.mtime != 0L) return false
        return try {
            connection.request(ClientMessage.ListDir(tree, path))
            true
        } catch (_: DaemonError) {
            false
        }
    }

    /** Go-to-file over a tree, best first. @throws DaemonError */
    suspend fun search(tree: String, query: String, limit: Int = Limits.FS_SEARCH): List<String> =
        (connection.request(ClientMessage.SearchFiles(tree, query, limit)) as FilesFound).paths

    /** A debounced search for the go-to-file sheet, run in the sheet's `scope`. */
    fun makeSearch(tree: String, scope: CoroutineScope) = FileSearch(scope) { search(tree, it) }

    fun on(event: ConnectionEvent) {
        when (event) {
            is ConnectionEvent.Connected -> {
                trees.filterValues { it.value.hasFailures || it.value.waiting.isNotEmpty() }.keys.toList().forEach(::open)
                previews.entries.filter { it.value.value.lastReadFailed }.map { it.key }.forEach { (tree, path) -> load(tree, path) }
            }
            is ConnectionEvent.Message -> {
                // A watched tree changed on disk: its letters, listings and files may have. Images stay, as they are large.
                val changed = event.message as? GitChanged ?: return
                if (changed.tree in trees) open(changed.tree)
                previews.entries.filter { it.key.first == changed.tree && it.value.value.read?.kind != FileKind.IMAGE }
                    .map { it.key }
                    .forEach { (tree, path) -> load(tree, path) }
            }
            is ConnectionEvent.Closed -> Unit
        }
    }

    fun describe(error: DaemonError) = error.message.orEmpty()

    companion object {
        /** `draft` with `piece` added at its end: a mention after a space, a quote on lines of its own. */
        fun adding(draft: String, piece: String): String {
            if ('\n' in piece) {
                val gap = when {
                    draft.isEmpty() || draft.endsWith("\n\n") -> ""
                    draft.endsWith("\n") -> "\n"
                    else -> "\n\n"
                }
                return "$draft$gap$piece\n"
            }
            val gap = if (draft.isEmpty() || draft.last().isWhitespace()) "" else " "
            return "$draft$gap$piece "
        }
    }
}
