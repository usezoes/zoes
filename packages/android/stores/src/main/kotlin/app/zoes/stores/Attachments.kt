package app.zoes.stores

import app.zoes.client.DaemonConnection
import app.zoes.client.DaemonError
import app.zoes.wire.AttachDone
import app.zoes.wire.ServerMessage
import java.util.UUID
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The images of a prompt not sent yet. Each uploads as it's picked, and the prompt names where they landed. Used from `scope`'s thread only. */
class Attachments(private val connection: DaemonConnection, private val scope: CoroutineScope) {
    private val _list = MutableStateFlow(emptyList<Attachment>())

    val list: StateFlow<List<Attachment>> = _list.asStateFlow()

    /** Why the image wasn't taken, null when it was. `data` is null for one that couldn't be read. */
    fun attach(name: String, data: ByteArray?): String? {
        val refused = refusal(name, data?.size ?: 0)
        if (data != null && refused == null) upload(Attachment(UUID.randomUUID().toString(), name, data))
        return refused
    }

    /** Shows the image at once, so a send waits for it, and uploads what `read` gives. `onRefused` says why it wasn't taken. */
    fun attach(name: String, onRefused: (String) -> Unit, read: suspend () -> ByteArray?) {
        val reading = Attachment(UUID.randomUUID().toString(), name, ByteArray(0))
        put(reading)
        scope.launch {
            val data = read()
            if (list.value.none { it.id == reading.id }) return@launch
            val refused = refusal(name, data?.size ?: 0)
            if (data != null && refused == null) return@launch upload(Attachment(reading.id, name, data))
            detach(reading.id)
            onRefused(refused.orEmpty())
        }
    }

    /** Puts back images already on the machine, of a prompt taken back. */
    fun attachLanded(paths: List<String>) = _list.update { list ->
        list + (paths - list.paths.toSet()).map { Attachment(UUID.randomUUID().toString(), it.substringAfterLast('/'), ByteArray(0), it) }
    }

    fun detach(id: String) = _list.update { it.filter { image -> image.id != id } }

    fun retry(id: String) {
        val failed = list.value.firstOrNull { it.id == id && it.failure != null } ?: return
        upload(Attachment(id, failed.name, failed.data))
    }

    fun clear() {
        _list.value = emptyList()
    }

    /** Hands its images to another machine, where none has landed yet. Says so when some can't go: this phone doesn't have their bytes. */
    fun move(to: Attachments): String? {
        if (to === this) return null
        val (here, there) = list.value.partition { it.data.isNotEmpty() }
        here.forEach { to.attach(it.name, it.data) }
        clear()
        return "Attach the images again: they're on the other machine only".takeIf { there.isNotEmpty() }
    }

    private fun upload(image: Attachment) {
        put(image)
        scope.launch {
            try {
                val uploadId = UUID.randomUUID().toString()
                var last: ServerMessage? = null
                for (piece in pieces(uploadId, image.name, image.data)) last = connection.request(piece, 1.minutes)
                put(if (last is AttachDone) image.landed(last.path) else image.failed("The machine didn't take that image"))
            } catch (e: DaemonError) {
                put(image.failed(e.message))
            }
        }
    }

    /** Adds `image`, or puts it in its own place; one detached meanwhile stays gone. */
    private fun put(image: Attachment) = _list.update { list ->
        when {
            list.any { it.id == image.id } -> list.map { if (it.id == image.id) image else it }
            image.path == null && image.failure == null -> list + image
            else -> list
        }
    }
}
