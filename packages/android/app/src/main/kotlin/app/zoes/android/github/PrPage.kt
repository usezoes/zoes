package app.zoes.android.github

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import app.zoes.android.design.LocalBackdrop
import app.zoes.android.design.Notice
import app.zoes.android.design.NoticeBar
import app.zoes.android.design.Refreshable
import app.zoes.android.design.backdrop
import app.zoes.android.design.rememberBackdrop

/** A PR screen that scrolls under its bottom bar, refreshes on a pull, and raises its notice above the bar. */
@Composable
fun PrPage(refresh: suspend () -> Unit, bar: (@Composable ColumnScope.() -> Unit)?, notice: Notice? = null, content: @Composable ColumnScope.() -> Unit) {
    val backdrop = rememberBackdrop()
    var barHeight by remember { mutableIntStateOf(0) }
    val below = if (bar == null) 0.dp else with(LocalDensity.current) { barHeight.toDp() }
    Box(Modifier.fillMaxSize()) {
        Refreshable(refresh, Modifier.fillMaxSize().backdrop(backdrop)) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = below)) {
                content()
                if (bar == null) Box(Modifier.navigationBarsPadding())
            }
        }
        Column(Modifier.align(Alignment.BottomCenter)) {
            NoticeBar(notice, if (bar == null) Modifier.navigationBarsPadding() else Modifier)
            if (bar != null) {
                CompositionLocalProvider(LocalBackdrop provides backdrop) { PrBottomBar(Modifier.onSizeChanged { barHeight = it.height }, bar) }
            }
        }
    }
}
