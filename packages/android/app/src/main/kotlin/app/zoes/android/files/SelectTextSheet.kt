package app.zoes.android.files

import android.graphics.Typeface
import android.widget.ScrollView
import android.widget.TextView
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.viewinterop.AndroidView
import app.zoes.android.design.Detent
import app.zoes.android.design.Sheet
import app.zoes.android.design.SheetHeader
import app.zoes.android.design.Zoes

/** A file's whole text to select from: the platform's text view, as a selection can't span a lazy list. */
@Composable
fun SelectTextSheet(text: String, onDismiss: () -> Unit) {
    val ink = Zoes.colors.text.toArgb()
    Sheet(onDismiss, Detent.Large, grabber = false) { close ->
        SheetHeader("Select Text", close, cancel = "", action = "Done", onAction = close)
        AndroidView(
            factory = { context ->
                val pad = (16 * context.resources.displayMetrics.density).toInt()
                val words = TextView(context).apply {
                    setTextIsSelectable(true)
                    typeface = Typeface.MONOSPACE
                    textSize = 12f
                    setPadding(pad, pad, pad, pad)
                    setTextColor(ink)
                    this.text = text
                }
                ScrollView(context).apply {
                    isNestedScrollingEnabled = true
                    addView(words)
                }
            },
            modifier = Modifier.fillMaxSize().navigationBarsPadding(),
        )
    }
}
