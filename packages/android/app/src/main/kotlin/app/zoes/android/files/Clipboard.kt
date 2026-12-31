package app.zoes.android.files

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context

fun Context.copy(text: String) {
    getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(null, text))
}
