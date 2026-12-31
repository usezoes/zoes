package app.zoes.android.shell

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.SeekableTransitionState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.rememberTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.animation.EnterExitState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.IntOffset
import app.zoes.android.design.Motion
import app.zoes.android.design.reduceMotion
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.launch

/** A screen where it stands on the stack: what tells a push from a pop. */
private data class Screen<T>(val item: T, val depth: Int)

/** How far the screen below gives way while one slides over it, and how much it dims. */
private const val PARALLAX = 3
private const val DIM = 0.12f

/**
 * Shows the top of the stack the way a phone moves between screens: a new one slides over from the right while the one
 * below gives way, and Back, the gesture under the finger, slides it off again.
 */
@Composable
fun StackHost(nav: Navigator, content: @Composable (Route) -> Unit) = StackHost(nav.stack, { nav.pop() }, Route::encoded, content = content)

@Composable
fun <T> StackHost(stack: List<T>, onBack: () -> Unit, key: (T) -> String, modifier: Modifier = Modifier, content: @Composable (T) -> Unit) {
    val still = reduceMotion()
    val top = Screen(stack.last(), stack.lastIndex)
    val seek = remember { SeekableTransitionState(top) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(top) {
        // A started session's screen already looks like the chat that takes its place.
        val swapped = top.depth == seek.currentState.depth
        if (still || swapped) seek.snapTo(top) else seek.animateTo(top, slide())
    }
    PredictiveBackHandler(enabled = stack.size > 1) { progress ->
        val below = Screen(stack[stack.lastIndex - 1], stack.lastIndex - 1)
        try {
            progress.collect { event ->
                if (!still) seek.seekTo(event.progress * SEEK_REACH, below)
            }
            onBack()
        } catch (e: CancellationException) {
            if (!still) scope.launch { seek.animateTo(top, slide()) }
            throw e
        }
    }

    val transition = rememberTransition(seek, label = "stack")
    transition.AnimatedContent(modifier.fillMaxSize(), transitionSpec = { slides(still) }, contentKey = { key(it.item) }) { screen ->
        val shade by this.transition.animateFloat({ even() }, label = "shade") { state ->
            val covered = screen.depth < maxOf(seek.currentState.depth, seek.targetState.depth)
            if (state != EnterExitState.Visible && covered) DIM else 0f
        }
        Box(
            Modifier.fillMaxSize().drawWithContent {
                drawContent()
                if (shade > 0f) drawRect(Color.Black.copy(alpha = shade))
            },
        ) { content(screen.item) }
    }
}

/** Keeps what each screen on the stack saves. A screen that left starts over, rather than with what was typed in it before. */
@Composable
fun rememberScreenStates(open: List<String>): SaveableStateHolder {
    val saved = rememberSaveableStateHolder()
    val held = remember { mutableSetOf<String>() }
    LaunchedEffect(open) {
        (held - open.toSet()).forEach(saved::removeState)
        held.clear()
        held += open
    }
    return saved
}

/** The gesture moves the screen this much of the way; letting go does the rest. */
private const val SEEK_REACH = 0.6f

private fun <T> slide() = tween<T>(Motion.PUSH_MS, easing = Motion.Push)

/** `slide` eases the transition as a whole and the finger drives it evenly, so what moves in it must not ease again. */
private fun <T> even() = tween<T>(Motion.PUSH_MS, easing = LinearEasing)

private fun <T> AnimatedContentTransitionScope<Screen<T>>.slides(still: Boolean): ContentTransform {
    val push = targetState.depth > initialState.depth
    if (still || targetState.depth == initialState.depth) return EnterTransition.None togetherWith ExitTransition.None
    val spec = even<IntOffset>()
    val moves = if (push) {
        slideInHorizontally(spec) { it } togetherWith slideOutHorizontally(spec) { -it / PARALLAX }
    } else {
        slideInHorizontally(spec) { -it / PARALLAX } togetherWith slideOutHorizontally(spec) { it }
    }
    return moves.apply { targetContentZIndex = targetState.depth.toFloat() }
}
