package app.zoes.android.design

import androidx.compose.ui.platform.UriHandler

/** A link no app on the phone opens throws; the tap then does nothing. */
fun UriHandler.tryOpen(url: String) {
    try {
        openUri(url)
    } catch (_: IllegalArgumentException) {
    }
}
