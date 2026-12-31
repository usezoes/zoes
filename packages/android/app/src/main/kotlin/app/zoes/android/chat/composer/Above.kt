package app.zoes.android.chat.composer

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import app.zoes.android.design.Motion
import app.zoes.android.design.Space
import app.zoes.android.design.reduceMotion

/** Stands over what it is placed in, at most `room` tall, and takes none of its space. */
fun Modifier.above(room: Dp): Modifier = layout { measurable, constraints ->
    val gap = Space.s.roundToPx()
    val over = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0, maxHeight = (room.roundToPx() - gap).coerceAtLeast(0)))
    layout(0, 0) { over.place(0, -over.height - gap) }
}

/** What opens over the composer from its corner; a tap over the composer shuts it. */
@Composable
fun <T : Any> Popup(item: T?, room: Dp, onDismiss: () -> Unit, content: @Composable (T) -> Unit) {
    var shown by remember { mutableStateOf(item) }
    if (item != null) shown = item
    val visible = remember { MutableTransitionState(false) }
    visible.targetState = item != null
    if (item != null) {
        val window = LocalWindowInfo.current.containerSize
        Box(Modifier.catches(window).pointerInput(Unit) { detectTapGestures { onDismiss() } })
    }
    val still = reduceMotion()
    val corner = TransformOrigin(0f, 1f)
    AnimatedVisibility(
        visible, Modifier.above(room),
        enter = if (still) fadeIn(Motion.easeOut(150)) else fadeIn(Motion.spring(0.25, 0.15)) + scaleIn(Motion.spring(0.25, 0.15), initialScale = 0.92f, transformOrigin = corner),
        exit = if (still) fadeOut(Motion.easeOut(150)) else fadeOut(Motion.spring(0.25, 0.15)) + scaleOut(Motion.spring(0.25, 0.15), targetScale = 0.92f, transformOrigin = corner),
    ) { shown?.let { content(it) } }
}

/** Covers the window over the composer, whatever its margins. */
private fun Modifier.catches(window: IntSize): Modifier = layout { measurable, _ ->
    val area = measurable.measure(Constraints.fixed(window.width * 2, window.height))
    layout(0, 0) { area.place(-window.width, -window.height) }
}
