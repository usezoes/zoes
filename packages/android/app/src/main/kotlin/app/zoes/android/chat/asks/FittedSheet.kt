package app.zoes.android.chat.asks

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import app.zoes.android.design.Sheet
import app.zoes.android.design.Space
import app.zoes.android.design.Zoes

/** How much of the window a sheet may take, so its header stays under the status bar. */
private const val TALLEST = 0.92f

/** A sheet as tall as what it holds, which scrolls between its header and its buttons once it no longer fits. It slides away once `gone`. */
@Composable
fun FittedSheet(
    onClosed: () -> Unit,
    gone: Boolean = false,
    scroll: ScrollState = rememberScrollState(),
    header: @Composable (close: () -> Unit) -> Unit,
    footer: @Composable () -> Unit = {},
    content: @Composable () -> Unit,
) {
    Sheet(onClosed, fill = Zoes.colors.bg) { close ->
        LaunchedEffect(gone) { if (gone) close() }
        val tallest = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() } * TALLEST
        Column(Modifier.fillMaxWidth().heightIn(max = tallest).imePadding().navigationBarsPadding()) {
            Box(Modifier.padding(start = 20.dp, end = 20.dp, top = 9.dp, bottom = Space.s)) { header(close) }
            Box(Modifier.weight(1f, fill = false).verticalScroll(scroll).fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = Space.xs, bottom = Space.l)) { content() }
            Box(Modifier.padding(start = 20.dp, end = 20.dp, top = Space.xs, bottom = Space.m)) { footer() }
        }
    }
}
