package app.zoes.android.design

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** How tall a sheet opens: as its content is, part of the screen, half of it with room to pull up, or all of it. */
sealed interface Detent {
    data object Fitted : Detent
    data class Part(val fraction: Float) : Detent
    data object Medium : Detent
    data object Large : Detent
}

/**
 * A sheet over the screen it is about. `content` gets a `close` that slides it away before `onDismiss`; removing the sheet
 * without it cuts the slide short.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Sheet(
    onDismiss: () -> Unit,
    detent: Detent = Detent.Fitted,
    fill: Color = Zoes.colors.sheet,
    grabber: Boolean = true,
    /** Kept up while something it started is under way. */
    locked: Boolean = false,
    content: @Composable ColumnScope.(close: () -> Unit) -> Unit,
) {
    val state = rememberBottomSheetState(
        SheetValue.Hidden, if (detent == Detent.Medium) SheetValue.entries.toSet() else setOf(SheetValue.Hidden, SheetValue.Expanded),
    )
    val scope = rememberCoroutineScope()
    val close: () -> Unit = { scope.launch { state.hide() }.invokeOnCompletion { if (!state.isVisible) onDismiss() } }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = state,
        sheetGesturesEnabled = !locked,
        properties = ModalBottomSheetProperties(shouldDismissOnBackPress = !locked, shouldDismissOnClickOutside = !locked),
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = fill,
        contentColor = Zoes.colors.text,
        tonalElevation = 0.dp,
        scrimColor = Zoes.colors.scrim,
        dragHandle = null,
        contentWindowInsets = { WindowInsets(0) },
    ) {
        val height = when (detent) {
            Detent.Fitted -> Modifier
            is Detent.Part -> Modifier.fillMaxHeight(detent.fraction)
            Detent.Medium, Detent.Large -> Modifier.fillMaxHeight(0.94f)
        }
        Column(Modifier.fillMaxWidth().then(height)) {
            if (grabber) Grabber(Modifier.align(Alignment.CenterHorizontally).padding(top = 6.dp))
            content(close)
        }
    }
}

@Composable
fun Grabber(modifier: Modifier = Modifier) {
    Box(modifier.size(36.dp, 5.dp).background(Zoes.colors.line2, CircleShape))
}

/** A sheet's own bar: the way out, its title, and what it does. */
@Composable
fun SheetHeader(title: String, onCancel: () -> Unit, modifier: Modifier = Modifier, cancel: String = "Cancel", action: String? = null, actionEnabled: Boolean = true, onAction: () -> Unit = {}) {
    val colors = Zoes.colors
    Box(modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 2.dp).heightIn(min = 48.dp)) {
        Box(Modifier.align(Alignment.CenterStart).size(width = 72.dp, height = HitTarget).fades(onClick = onCancel), contentAlignment = Alignment.CenterStart) {
            Text(cancel, style = Zoes.subheadline, color = colors.text, maxLines = 1)
        }
        Text(
            title, style = Zoes.headline, color = colors.text, textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.align(Alignment.Center).padding(horizontal = 76.dp).semantics { heading() },
        )
        if (action != null) {
            Box(
                Modifier.align(Alignment.CenterEnd).widthIn(min = 56.dp).heightIn(min = HitTarget).fades(actionEnabled, onClick = onAction),
                contentAlignment = Alignment.CenterEnd,
            ) { Text(action, style = Zoes.headline, color = if (actionEnabled) colors.text else colors.text3, maxLines = 1) }
        }
    }
}
