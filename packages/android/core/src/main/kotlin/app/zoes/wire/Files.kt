package app.zoes.wire

import kotlinx.serialization.Serializable

@Serializable
data class FsEntry(
    val name: String,
    val dir: Boolean,
    val link: Boolean? = null,
    val size: Long,
    /** Unix milliseconds. */
    val mtime: Long,
    val ignored: Boolean? = null,
    /** A changed file's status letter, or the shared letter of a folder's changes. */
    val git: String? = null,
)

/** A folder's entries, folders first, then by name. */
@Serializable
data class FsList(val tree: String, val dir: String, val entries: List<FsEntry>) : ServerMessage

object FileKind {
    const val TEXT = "text"
    const val IMAGE = "image"
    const val BINARY = "binary"
    const val TOO_LARGE = "tooLarge"
    const val UNREADABLE = "unreadable"
}

@Serializable
data class FsRead(
    val tree: String,
    val path: String,
    /** A [FileKind]. */
    val kind: String,
    val size: Long,
    val mtime: Long,
    val text: String? = null,
    val truncated: Boolean? = null,
    val language: String? = null,
    val mime: String? = null,
    /** An image's bytes, up to 20 MB, in base64. */
    val data: String? = null,
) : ServerMessage {
    /** Whether the file's own content came: not for a binary, too large or unreadable one. */
    val hasContent: Boolean get() = text != null || data != null
}
