package app.zoes.android.chat

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import app.zoes.android.design.rememberClock

/** Redraws `content` alone each second, with the time in ms. */
@Composable
internal fun Ticking(content: @Composable (now: Long) -> Unit) {
    val now by rememberClock(fps = 1)
    content(now)
}
