package app.zoes.android.chat.composer

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp

/** A drag this far down the transcript hides the keyboard, as does a tap; a nudge or a swipe up doesn't. */
private val DRAG = 24.dp

/** Goes on the transcript, whose own touches it only watches. */
fun Modifier.hidesKeyboard(): Modifier = composed {
    val focus = LocalFocusManager.current
    pointerInput(focus) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            var moved = false
            while (true) {
                val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
                val by = change.position - down.position
                moved = moved || by.getDistance() > viewConfiguration.touchSlop
                if (by.y >= DRAG.toPx() || (!change.pressed && !moved)) focus.clearFocus()
                if (!change.pressed) break
            }
        }
    }
}
