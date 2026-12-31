package app.zoes.android.design

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zoes.domain.EffortScale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/** The levels an agent can think at, on a track. With `unsetFirst`, the first leaves it to the agent and shows no fill. */
@Composable
fun EffortSlider(levels: List<String>, selection: Int, onPick: (Int) -> Unit, modifier: Modifier = Modifier, unsetFirst: Boolean = false, hint: String? = null) {
    val colors = Zoes.colors
    val haptics = rememberHaptics()
    val scope = rememberCoroutineScope()
    val count = levels.size
    val at = remember { Animatable(selection.toFloat()) }
    var held by remember { mutableStateOf(false) }
    val pick by rememberUpdatedState(onPick)
    val picked by rememberUpdatedState(selection)
    LaunchedEffect(selection) { if (!held) at.animateTo(selection.toFloat(), Motion.spring(0.3, bounce = 0.3)) }
    val grown by animateFloatAsState(if (held) 1.055f else 1f, Motion.spring(0.3, bounce = 0.3), label = "thumb")
    val shown = at.targetValue.roundToInt()

    fun choose(index: Int) {
        if (index == picked) return
        haptics.tap()
        pick(index)
    }

    Column(
        modifier.clearAndSetSemantics {
            contentDescription = "Effort"
            stateDescription = levels.getOrElse(selection) { "" }
            progressBarRangeInfo = ProgressBarRangeInfo(selection.toFloat(), 0f..(count - 1).coerceAtLeast(1).toFloat(), (count - 2).coerceAtLeast(0))
            setProgress { value ->
                choose(value.roundToInt().coerceIn(0, count - 1))
                true
            }
        },
    ) {
        Box(
            Modifier.fillMaxWidth().height(24.dp).pointerInput(count) {
                val inset = 12.dp.toPx()
                fun position(x: Float) = if (count < 2) 0f else ((x - inset) / (size.width - 2 * inset) * (count - 1)).coerceIn(0f, count - 1f)
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    held = true
                    var last = position(down.position.x)
                    scope.launch { at.snapTo(last) }
                    drag(down.id) { change ->
                        change.consume()
                        val next = position(change.position.x)
                        if (next.roundToInt() != last.roundToInt()) haptics.tap()
                        last = next
                        scope.launch { at.snapTo(next) }
                    }
                    held = false
                    val stop = last.roundToInt()
                    scope.launch { at.animateTo(stop.toFloat(), Motion.spring(0.3, bounce = 0.3)) }
                    if (stop != picked) pick(stop)
                }
            }.drawBehind {
                val inset = 12.dp.toPx()
                fun stop(i: Float) = if (count > 1) inset + i * (size.width - 2 * inset) / (count - 1) else inset
                val x = stop(at.value)
                val round = CornerRadius(size.height / 2)
                val filled = !(unsetFirst && at.value < 0.01f)
                drawRoundRect(colors.fill, cornerRadius = round)
                if (filled) {
                    val rgb = EffortScale.color(at.value.coerceAtLeast(0f), levels)
                    drawRoundRect(Brush.horizontalGradient(listOf(solid(rgb), solid(EffortScale.lighter(rgb))), endX = x + inset), size = Size(x + inset, size.height), cornerRadius = round)
                }
                for (i in 0 until count) {
                    val dot = stop(i.toFloat())
                    if (abs(dot - x) > 14.dp.toPx()) {
                        drawCircle(if (filled && dot < x) Color.White.copy(alpha = 0.55f) else colors.text.copy(alpha = 0.22f), 2.dp.toPx(), Offset(dot, size.height / 2))
                    }
                }
            },
        ) {
            Layout(content = {
                Box(
                    Modifier.size(28.dp).graphicsLayer {
                        scaleX = grown
                        scaleY = grown
                    }.shadow(4.dp, CircleShape).background(Brush.verticalGradient(listOf(Color.White, Color(0xFFEEF1F6))), CircleShape)
                        .border(0.5.dp, Color.Black.copy(alpha = 0.06f), CircleShape),
                )
            }) { measurables, constraints ->
                val thumb = measurables.single().measure(Constraints())
                val inset = 12.dp.toPx()
                layout(constraints.maxWidth, constraints.maxHeight) {
                    val x = if (count > 1) inset + at.value * (constraints.maxWidth - 2 * inset) / (count - 1) else inset
                    thumb.place((x - thumb.width / 2).roundToInt(), (constraints.maxHeight - thumb.height) / 2)
                }
            }
        }
        StopLabels(levels, shown, ::choose)
        if (hint != null) Text(hint, fontSize = 12.sp, lineHeight = 16.sp, color = colors.text3, maxLines = 1, modifier = Modifier.padding(top = 4.dp))
    }
}

private fun solid(rgb: Int) = Color(0xFF000000 or rgb.toLong())

/** Each level's name under its stop, the end ones kept inside the track. */
@Composable
private fun StopLabels(levels: List<String>, shown: Int, onPick: (Int) -> Unit) {
    val colors = Zoes.colors
    Layout(content = {
        levels.forEachIndexed { i, level ->
            Text(
                level, fontSize = 12.sp, lineHeight = 16.sp, maxLines = 1,
                fontWeight = if (i == shown) FontWeight.Medium else FontWeight.Normal, color = if (i == shown) colors.text else colors.text3,
                modifier = Modifier.fades { onPick(i) }.padding(vertical = 6.dp),
            )
        }
    }) { measurables, constraints ->
        val labels = measurables.map { it.measure(Constraints()) }
        val inset = 12.dp.toPx()
        val width = constraints.maxWidth
        layout(width, labels.maxOfOrNull { it.height } ?: 0) {
            labels.forEachIndexed { i, label ->
                val centre = if (labels.size > 1) inset + i * (width - 2 * inset) / (labels.size - 1) else inset
                label.place(IntOffset((centre - label.width / 2).roundToInt().coerceIn(0, (width - label.width).coerceAtLeast(0)), 0))
            }
        }
    }
}
