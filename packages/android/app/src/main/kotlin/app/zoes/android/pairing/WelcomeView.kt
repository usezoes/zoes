package app.zoes.android.pairing

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max
import androidx.compose.ui.unit.min
import app.zoes.android.R
import app.zoes.android.design.ActionButton
import app.zoes.android.design.ActionKind
import app.zoes.android.design.ActionSize
import app.zoes.android.design.DitherBackground
import app.zoes.android.design.GroupCard
import app.zoes.android.design.Mascot
import app.zoes.android.design.Mood
import app.zoes.android.design.RowIcon
import app.zoes.android.design.RowSeparator
import app.zoes.android.design.Zoes
import app.zoes.android.design.rememberHaptics
import app.zoes.domain.Dither

/** Where "Pair another machine" lands: what Zoes does, and the two ways to pair. */
@Composable
fun WelcomeView(onScan: () -> Unit, onEnter: () -> Unit) {
    val colors = Zoes.colors
    val haptics = rememberHaptics()
    val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    Box(Modifier.fillMaxSize().background(colors.bg)) {
        // The welcome's dither is drawn in light colours only.
        if (!colors.dark) DitherBackground(Dither.welcome, Modifier.fillMaxWidth().height(420.dp))
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val screen = maxHeight
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = screen)
                    .padding(top = if (screen < 660.dp) 24.dp else max(top, 110.dp), bottom = max(bottom, 34.dp)),
                Arrangement.Center,
                Alignment.CenterHorizontally,
            ) {
                Column(Modifier.padding(horizontal = 32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Mascot(Mood.WAITING, min(120.dp, screen / 7))
                    Text("Zoes", style = Zoes.largeTitle, color = colors.text, modifier = Modifier.padding(top = 8.dp).semantics { heading() })
                    Text(
                        "Watch and drive the coding agents on your machine", style = Zoes.body, color = colors.text2, textAlign = TextAlign.Center,
                        modifier = Modifier.padding(top = 8.dp).widthIn(max = 290.dp),
                    )
                }
                GroupCard(Modifier.widthIn(max = 528.dp).padding(start = 16.dp, end = 16.dp, top = 16.dp)) {
                    Point(R.drawable.ic_bell, "Know when a session needs you")
                    RowSeparator()
                    Point(R.drawable.ic_lock, "Private link over Tailscale")
                }
                Spacer(Modifier.height((screen - 660.dp).coerceIn(16.dp, 100.dp)))
                Column(Modifier.widthIn(max = 560.dp).padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
                    Text(
                        "On your machine, open Zoes → Settings → Phone → Pair a phone.", style = Zoes.meta, color = colors.text2,
                        textAlign = TextAlign.Center, modifier = Modifier.padding(bottom = 6.dp),
                    )
                    ActionButton("Scan pairing code", onClick = {
                        haptics.tap()
                        onScan()
                    }, Modifier.fillMaxWidth(), size = ActionSize.Large, icon = R.drawable.ic_qr_code)
                    ActionButton("Enter code instead", onEnter, Modifier.fillMaxWidth(), ActionKind.Tinted, ActionSize.Large, icon = R.drawable.ic_keyboard)
                    GetTailscale(Modifier.padding(top = 6.dp))
                }
            }
        }
    }
}

@Composable
private fun Point(@DrawableRes icon: Int, title: String) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RowIcon(icon)
        Text(title, style = Zoes.rowTitle, color = Zoes.colors.text)
    }
}
