package app.zoes.stores

import app.zoes.wire.ClientMessage
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.Base64

/** An image on its way to the machine, or there at `path`. */
class Attachment(val id: String, val name: String, val data: ByteArray, val path: String? = null, val failure: String? = null) {
    fun landed(path: String) = Attachment(id, name, data, path)

    fun failed(why: String?) = Attachment(id, name, data, failure = why.orEmpty())
}

val List<Attachment>.uploading: Boolean get() = any { it.path == null && it.failure == null }

val List<Attachment>.failed: Boolean get() = any { it.failure != null }
val List<Attachment>.paths: List<String> get() = mapNotNull { it.path }

/** The types the desktop's composer takes. */
private val TYPES = setOf("png", "jpg", "jpeg", "gif", "webp", "heic")
private const val MAX_BYTES = 20 * 1024 * 1024
private const val CHUNK = 512 * 1024

/** Why an image can't go; null when it can. */
fun refusal(name: String, size: Int): String? = when {
    size == 0 -> "Couldn't read that image"
    name.substringAfterLast('.', "").lowercase() !in TYPES -> "Only images can be attached"
    size > MAX_BYTES -> "That image is over 20 MB"
    else -> null
}

/** An image's bytes, cut off once they pass what [refusal] lets through, so a huge file never fills the memory. */
fun readImage(from: InputStream): ByteArray {
    val read = ByteArrayOutputStream()
    val piece = ByteArray(64 * 1024)
    while (read.size() <= MAX_BYTES) {
        val count = from.read(piece)
        if (count < 0) break
        read.write(piece, 0, count)
    }
    return read.toByteArray()
}

/** `data` as pocketd takes it: a piece a message, the last one marked. */
fun pieces(uploadId: String, name: String, data: ByteArray): Sequence<ClientMessage.PutAttachment> {
    val count = (data.size + CHUNK - 1) / CHUNK
    return (0 until count).asSequence().map { i ->
        val piece = data.copyOfRange(i * CHUNK, minOf((i + 1) * CHUNK, data.size))
        ClientMessage.PutAttachment(uploadId, name, i, Base64.getEncoder().encodeToString(piece), last = i == count - 1)
    }
}
