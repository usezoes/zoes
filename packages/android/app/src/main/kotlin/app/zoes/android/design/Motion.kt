package app.zoes.android.design

import android.provider.Settings
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import kotlin.math.PI
import kotlinx.coroutines.delay

/** SwiftUI's named curves, so a duration read off the iOS app means the same thing here. */
object Motion {
    val EaseOut: Easing = CubicBezierEasing(0f, 0f, 0.58f, 1f)
    val EaseInOut: Easing = CubicBezierEasing(0.42f, 0f, 0.58f, 1f)

    /** What rises into a chat: a prompt, the first rows of a session. */
    val Rise: Easing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)

    /** UIKit's push and sheet. */
    val Push: Easing = CubicBezierEasing(0.32f, 0.72f, 0f, 1f)
    const val PUSH_MS = 500

    fun <T> easeOut(ms: Int): TweenSpec<T> = tween(ms, easing = EaseOut)

    /** SwiftUI's `spring(duration:bounce:)`. */
    fun <T> spring(seconds: Double, bounce: Double = 0.0): SpringSpec<T> =
        spring(dampingRatio = (1 - bounce).toFloat(), stiffness = (2 * PI / seconds).let { it * it }.toFloat())

    fun <T> smooth(seconds: Double = 0.5): SpringSpec<T> = spring(seconds)

    fun <T> snappy(seconds: Double = 0.5): SpringSpec<T> = spring(seconds, bounce = 0.15)
}

/** The system's "Remove animations". Compose already skips one-shot animations then; loops and slides ask here. */
@Composable
fun reduceMotion(): Boolean {
    val resolver = LocalContext.current.contentResolver
    return remember { Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }
}

/** The wall clock in ms, `fps` times a second, so everything that loops moves together. Read it while drawing: composing on it recomposes every tick. */
@Composable
fun rememberClock(running: Boolean = true, fps: Int = 20): State<Long> {
    val time = remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(running, fps) {
        while (running) {
            time.longValue = System.currentTimeMillis()
            delay(1000L / fps)
        }
    }
    return time
}

/** Where a loop of `periodMs` is, 0..1. */
fun loop(nowMs: Long, periodMs: Long): Float = (nowMs % periodMs).toFloat() / periodMs
