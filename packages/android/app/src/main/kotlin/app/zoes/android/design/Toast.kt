package app.zoes.android.design

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/** A short note at the bottom of the screen that something happened. */
class Toasts {
    class Note(val text: String)

    var note by mutableStateOf<Note?>(null)
        private set

    fun show(text: String) {
        note = Note(text)
    }

    fun clear(shown: Note) {
        if (note === shown) note = null
    }
}

val LocalToasts = staticCompositionLocalOf { Toasts() }

private const val TOAST_MS = 2400L

@Composable
fun ToastHost(modifier: Modifier = Modifier) {
    val toasts = LocalToasts.current
    val note = toasts.note
    LaunchedEffect(note) {
        if (note == null) return@LaunchedEffect
        delay(TOAST_MS)
        toasts.clear(note)
    }
    AnimatedContent(
        note, modifier.fillMaxWidth(),
        transitionSpec = {
            slideInVertically(Motion.snappy()) { it } + fadeIn(Motion.snappy()) togetherWith slideOutVertically(Motion.snappy()) { it } + fadeOut(Motion.snappy())
        },
        contentAlignment = Alignment.BottomCenter, label = "toast",
    ) { shown ->
        if (shown == null) return@AnimatedContent Box(Modifier.fillMaxWidth())
        val shape = RoundedCornerShape(Radius.popover)
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 8.dp).floating(shape).background(Zoes.colors.popover, shape)
                .border(1.dp, Zoes.colors.line, shape).heightIn(min = HitTarget).padding(horizontal = 16.dp, vertical = 12.dp)
                .semantics { liveRegion = LiveRegionMode.Polite },
        ) { Text(shown.text, style = Zoes.body, color = Zoes.colors.text, maxLines = 2) }
    }
}

@Composable
fun rememberToasts(): Toasts = remember { Toasts() }
