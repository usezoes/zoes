package app.zoes.android.git

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.snap
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zoes.android.design.Motion
import app.zoes.android.design.reduceMotion
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch

/** A button a row shows when swiped from one edge. */
class SwipeAction(val title: String, val tint: Color, val run: () -> Unit)

/** The one row of a list that shows its swipe buttons, so opening another or scrolling shuts it. `edge` is 1 for the leading one, -1 the trailing. */
class SwipeOpen {
    var row by mutableStateOf<Pair<String, Int>?>(null)
}

private val BUTTON = 96.dp

/** Past this a swipe runs the action without a tap. */
private val FULL = 200.dp

/** A row swiped from the leading edge for `leading`, from the trailing edge for `trailing`; a full swipe runs it. */
@Composable
fun SwipeRow(id: String, open: SwipeOpen, leading: SwipeAction?, trailing: SwipeAction?, content: @Composable () -> Unit) {
    val button = with(LocalDensity.current) { BUTTON.toPx() }
    val full = with(LocalDensity.current) { FULL.toPx() }
    val still = reduceMotion()
    val spring = if (still) snap<Float>() else Motion.spring(0.3, 0.1)
    val scope = rememberCoroutineScope()
    val edge = open.row?.takeIf { it.first == id }?.second ?: 0
    val x = remember(id) { Animatable(edge * button) }
    fun settle(to: Float) {
        scope.launch { x.animateTo(to, spring) }
    }
    LaunchedEffect(edge) { x.animateTo(edge * button, spring) }
    val min = if (trailing == null) 0f else -Float.MAX_VALUE
    val max = if (leading == null) 0f else Float.MAX_VALUE
    val drag = rememberDraggableState { delta -> scope.launch(start = CoroutineStart.UNDISPATCHED) { x.snapTo((x.value + delta).coerceIn(min, max)) } }
    fun ended() {
        val at = x.value
        val past = when {
            at >= full && leading != null -> leading
            at <= -full && trailing != null -> trailing
            else -> null
        }
        val next = when {
            past != null -> 0
            at > button / 2 -> 1
            at < -button / 2 -> -1
            else -> 0
        }
        if (next != 0) open.row = id to next else if (open.row?.first == id) open.row = null
        settle(next * button)
        past?.run?.invoke()
    }
    Box(Modifier.fillMaxWidth().clipToBounds()) {
        if (x.value > 0 && leading != null) Reveal(leading, x.value, Alignment.CenterStart, Modifier.matchParentSize()) {
            open.row = null
            leading.run()
        }
        if (x.value < 0 && trailing != null) Reveal(trailing, -x.value, Alignment.CenterEnd, Modifier.matchParentSize()) {
            open.row = null
            trailing.run()
        }
        Box(
            Modifier.offset { IntOffset(x.value.roundToInt(), 0) }.draggable(
                drag, Orientation.Horizontal, enabled = leading != null || trailing != null,
                onDragStarted = { if (open.row?.first != id) open.row = null },
                onDragStopped = { ended() },
            ).semantics {
                customActions = listOfNotNull(leading, trailing).map { action ->
                    CustomAccessibilityAction(action.title) {
                        action.run()
                        true
                    }
                }
            },
        ) {
            content()
            if (edge != 0) Box(Modifier.matchParentSize().clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null) { open.row = null })
        }
    }
}

@Composable
private fun Reveal(action: SwipeAction, width: Float, side: Alignment, modifier: Modifier, onClick: () -> Unit) {
    Box(modifier, contentAlignment = side) {
        Box(
            Modifier.width(with(LocalDensity.current) { width.toDp() }).fillMaxHeight().background(action.tint).clickable(onClick = onClick).padding(horizontal = 16.dp),
            contentAlignment = side,
        ) { Text(action.title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Color.White, maxLines = 1, softWrap = false) }
    }
}
