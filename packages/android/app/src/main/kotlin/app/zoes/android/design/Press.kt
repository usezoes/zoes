package app.zoes.android.design

import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role

/** Dips under a finger. */
fun Modifier.pressable(enabled: Boolean = true, role: Role = Role.Button, onClick: () -> Unit): Modifier = composed {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val down by animateFloatAsState(if (pressed) 1f else 0f, Motion.easeOut(150), label = "press")
    graphicsLayer {
        scaleX = 1 - 0.06f * down
        scaleY = scaleX
        alpha = 1 - 0.3f * down
    }.clickable(source, indication = null, enabled = enabled, role = role, onClick = onClick)
}

/** A control that fades while held and otherwise stays put: text buttons and filled buttons. */
fun Modifier.fades(enabled: Boolean = true, role: Role = Role.Button, onClick: () -> Unit): Modifier = composed {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    graphicsLayer { alpha = if (pressed) 0.7f else 1f }.clickable(source, indication = null, enabled = enabled, role = role, onClick = onClick)
}

/** A row that takes a tint while held. */
fun Modifier.rowPress(enabled: Boolean = true, onClick: () -> Unit): Modifier = composed {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val fill = Zoes.colors.fill
    (if (pressed) background(fill) else this).clickable(source, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
}

/** As above, for a row that also has a long press. */
fun Modifier.rowPress(onLongClick: () -> Unit, onClick: () -> Unit): Modifier = composed {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val fill = Zoes.colors.fill
    (if (pressed) background(fill) else this)
        .combinedClickable(source, indication = null, role = Role.Button, onLongClick = onLongClick, onClick = onClick)
}

class Haptics(private val view: View) {
    fun tap() {
        view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
    }

    fun success() {
        view.performHapticFeedback(if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.CONTEXT_CLICK)
    }

    fun warning() {
        view.performHapticFeedback(if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.REJECT else HapticFeedbackConstants.LONG_PRESS)
    }
}

@Composable
fun rememberHaptics(): Haptics {
    val view = LocalView.current
    return remember(view) { Haptics(view) }
}
