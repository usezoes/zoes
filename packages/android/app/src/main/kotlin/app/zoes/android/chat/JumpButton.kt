package app.zoes.android.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import app.zoes.android.R
import app.zoes.android.design.CircleButton
import app.zoes.android.design.Motion
import app.zoes.android.design.reduceMotion
import app.zoes.android.design.rememberHaptics

private const val MS = 180

/** Scrolls to the bottom, floating just above the composer while the end is far. */
@Composable
internal fun JumpButton(shown: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val still = reduceMotion()
    val haptics = rememberHaptics()
    val fades = tween<Float>(MS, easing = Motion.Rise)
    AnimatedVisibility(
        shown, modifier,
        enter = if (still) fadeIn(fades) else fadeIn(fades) + scaleIn(fades, initialScale = 0.9f),
        exit = if (still) fadeOut(fades) else fadeOut(fades) + scaleOut(fades, targetScale = 0.9f),
    ) {
        CircleButton(R.drawable.ic_arrow_down, "Scroll to bottom", {
            haptics.tap()
            onClick()
        })
    }
}
