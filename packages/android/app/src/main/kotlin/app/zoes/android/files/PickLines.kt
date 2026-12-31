package app.zoes.android.files

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput

/** The item under `y`, in the list's own space. */
fun LazyListState.itemAt(y: Float): LazyListItemInfo? {
    val at = y + layoutInfo.viewportStartOffset
    return layoutInfo.visibleItemsInfo.firstOrNull { at >= it.offset && at < it.offset + it.size }
}

/** A long press picks the line `lineAt` finds under it and a drag from there stretches the pick. It takes the drag from the scrolling. */
fun Modifier.pickLines(key: Any, onStart: (Int) -> Unit, onDrag: (Int) -> Unit, lineAt: (Offset) -> Int?): Modifier = pointerInput(key) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val held = awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
        lineAt(held.position)?.let(onStart) ?: return@awaitEachGesture
        while (true) {
            val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
            change.consume()
            if (!change.pressed) break
            lineAt(change.position)?.let(onDrag)
        }
    }
}
