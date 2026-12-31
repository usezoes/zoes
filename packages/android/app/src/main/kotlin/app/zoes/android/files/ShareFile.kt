package app.zoes.android.files

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.util.Base64
import androidx.core.content.FileProvider
import app.zoes.domain.FileText
import app.zoes.wire.FsRead
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** More than this overflows what one app may hand another in an intent, so it goes as a file. */
private const val INLINE_TEXT = 100_000

/** Hands a read file to the system's share sheet: short text as itself, anything else as a copy of the file, in a folder of its own: an app holding the last one keeps its own bytes. */
suspend fun Context.share(read: FsRead) {
    val name = FileText.baseName(read.path)
    val send = Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_SUBJECT, name)
    val text = read.text
    if (text != null && text.length <= INLINE_TEXT) {
        send.setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    } else {
        val file = withContext(Dispatchers.IO) {
            val folder = File(cacheDir, "shared/${UUID.randomUUID()}").apply { mkdirs() }
            File(folder, name).apply { writeBytes(text?.encodeToByteArray() ?: Base64.decode(read.data.orEmpty(), Base64.DEFAULT)) }
        }
        val uri = FileProvider.getUriForFile(this, "$packageName.shared", file)
        send.setType(read.mime ?: "application/octet-stream").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = ClipData.newRawUri(name, uri)
    }
    startActivity(Intent.createChooser(send, null))
}
