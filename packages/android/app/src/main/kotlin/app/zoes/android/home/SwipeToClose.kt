package app.zoes.android.home

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.zoes.android.R
import app.zoes.android.design.Motion
import app.zoes.android.design.ZIcon
import app.zoes.android.design.Zoes
import app.zoes.android.design.pressable
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

private val REVEAL = 72.dp

/** A row that slides left off its Close button. Letting go past half of it leaves it open. */
@Composable
fun SwipeToClose(enabled: Boolean, onClose: () -> Unit, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val reveal = with(LocalDensity.current) { REVEAL.toPx() }
    val scope = rememberCoroutineScope()
    val x = remember { Animatable(0f) }
    fun settle(open: Boolean, velocity: Float = 0f) {
        scope.launch { x.animateTo(if (open) -reveal else 0f, Motion.smooth(0.35), velocity) }
    }
    val drag = rememberDraggableState { delta ->
        // Past the button it only gives a little.
        val give = if (x.value + delta < -reveal) 0.3f else 1f
        scope.launch { x.snapTo((x.value + delta * give).coerceAtMost(0f)) }
    }
    Box(modifier.fillMaxWidth()) {
        Box(
            Modifier.align(Alignment.CenterEnd).padding(end = 14.dp).graphicsLayer {
                alpha = (-x.value / reveal).coerceIn(0f, 1f)
                scaleX = 0.5f + 0.5f * alpha
                scaleY = scaleX
            }.pressable(enabled && x.targetValue != 0f) {
                settle(open = false)
                onClose()
            }.size(44.dp).background(Zoes.colors.redBar, CircleShape),
            contentAlignment = Alignment.Center,
        ) { ZIcon(R.drawable.ic_x, tint = Color.White, size = 20.dp) }
        Box(
            Modifier.offset { IntOffset(x.value.roundToInt(), 0) }.draggable(
                drag, Orientation.Horizontal, enabled = enabled,
                onDragStopped = { velocity -> settle(open = if (velocity == 0f) x.value < -reveal / 2 else velocity < 0 && x.value < -reveal / 4, velocity) },
            ).semantics {
                if (enabled) customActions = listOf(CustomAccessibilityAction("Close session") {
                    onClose()
                    true
                })
            },
        ) { content() }
    }
}
