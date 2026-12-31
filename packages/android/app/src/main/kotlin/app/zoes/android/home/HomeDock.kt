package app.zoes.android.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.unit.dp
import app.zoes.android.R
import app.zoes.android.design.SearchBox
import app.zoes.android.design.ZIcon
import app.zoes.android.design.Zoes
import app.zoes.android.design.floating
import app.zoes.android.design.pressable
import app.zoes.android.design.rememberHaptics

/** Search and New session, floating over the end of Home's list. */
@Composable
fun HomeDock(query: TextFieldState, canStart: Boolean, onNew: () -> Unit, modifier: Modifier = Modifier) {
    val colors = Zoes.colors
    val haptics = rememberHaptics()
    Row(
        modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(colors.bg.copy(alpha = 0f), colors.bg))).navigationBarsPadding().imePadding()
            .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SearchBox(query, "Search sessions", Modifier.weight(1f), floating = true)
        Box(
            Modifier.alpha(if (canStart) 1f else 0.35f).pressable(canStart) {
                haptics.tap()
                onNew()
            }.size(50.dp).floating(CircleShape).background(colors.text, CircleShape),
            contentAlignment = Alignment.Center,
        ) { ZIcon(R.drawable.ic_compose, tint = colors.textInverse, size = 21.dp, label = "New session") }
    }
}
