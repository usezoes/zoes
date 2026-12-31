package app.zoes.android.pairing

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.zoes.android.design.Motion
import app.zoes.android.design.reduceMotion

/** Overshoots and settles back. */
private val Entrance = CubicBezierEasing(0.34f, 1.56f, 0.64f, 1f)

/** Where a piece of art comes from, and how long it takes to land. */
class Arrival(val x: Dp = 0.dp, val y: Dp = 0.dp, val scale: Float = 1f, val ms: Int = 520) {
    companion object {
        val up = Arrival(y = 28.dp, scale = 0.97f)
        val drop = Arrival(y = (-36).dp, scale = 0.97f)
        val pop = Arrival(scale = 0.6f, ms = 420)

        fun fly(x: Dp, y: Dp) = Arrival(x, y, 0.86f, 560)
    }
}

/** Lands when its page is `live`, and is gone again when it isn't. With reduced motion it fades in place after `calmMs`. */
@Composable
fun Modifier.arrives(live: Boolean, from: Arrival, delayMs: Int = 0, calmMs: Int = 0): Modifier {
    val still = reduceMotion()
    val shown = remember { Animatable(0f) }
    LaunchedEffect(live) {
        if (!live) return@LaunchedEffect shown.snapTo(0f)
        shown.animateTo(1f, if (still) tween(200, calmMs, Motion.EaseOut) else tween(from.ms, delayMs, Entrance))
    }
    return graphicsLayer {
        val t = shown.value
        alpha = t.coerceIn(0f, 1f)
        // An offscreen layer would clip the shadow of what is still arriving.
        compositingStrategy = CompositingStrategy.ModulateAlpha
        if (still) return@graphicsLayer
        scaleX = from.scale + (1 - from.scale) * t
        scaleY = scaleX
        translationX = from.x.toPx() * (1 - t)
        translationY = from.y.toPx() * (1 - t)
    }
}

/** Floats slowly there and back. */
@Composable
fun Modifier.drifts(x: Dp, y: Dp, periodMs: Int): Modifier {
    if (reduceMotion()) return this
    val away by rememberInfiniteTransition("drift").animateFloat(
        0f, 1f, infiniteRepeatable(tween(periodMs / 2, easing = Motion.EaseInOut), RepeatMode.Reverse), label = "drift",
    )
    return graphicsLayer {
        translationX = x.toPx() * away
        translationY = y.toPx() * away
    }
}
