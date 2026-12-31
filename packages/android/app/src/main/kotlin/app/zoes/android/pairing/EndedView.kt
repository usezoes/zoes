package app.zoes.android.pairing

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max
import app.zoes.android.design.ActionButton
import app.zoes.android.design.ActionKind
import app.zoes.android.design.ActionSheet
import app.zoes.android.design.DitherBackground
import app.zoes.android.design.Mascot
import app.zoes.android.design.Mood
import app.zoes.android.design.Zoes
import app.zoes.android.design.rememberHaptics
import app.zoes.android.design.tryOpen
import app.zoes.domain.Dither
import app.zoes.stores.HostModel
import app.zoes.stores.Reachability
import app.zoes.stores.endedCopy
import app.zoes.stores.machineName

/** The wash behind `EndedView`, from the screen's top, under whatever bar is over it. Drawn in light colours only. */
@Composable
fun EndedBackdrop(reach: Reachability) {
    if (Zoes.colors.dark) return
    val roomy = reach == Reachability.REVOKED
    DitherBackground(Dither.ended(if (roomy) 0.4 else 0.3), Modifier.fillMaxWidth().height(if (roomy) 420.dp else 220.dp))
}

/** What a machine whose link ended for good shows instead of its sessions: removed from it, or a side to update. */
@Composable
fun EndedView(host: HostModel, reach: Reachability, modifier: Modifier = Modifier) {
    val colors = Zoes.colors
    val state by host.state.collectAsState()
    val name = state.machineName(host.credentials.machineName)
    val copy = reach.endedCopy(name)
    val roomy = reach == Reachability.REVOKED
    val actions = LocalEndedActions.current
    val haptics = rememberHaptics()
    val links = LocalUriHandler.current
    var forgetting by rememberSaveable { mutableStateOf(false) }
    // The mascot is placed from the screen's top; the status bar and Home's bar are already above.
    val above = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 56.dp
    val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    Column(modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(
            Modifier.padding(start = if (roomy) 32.dp else 28.dp, end = if (roomy) 32.dp else 28.dp, top = max((if (roomy) 170.dp else 40.dp) - above, 0.dp)),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Mascot(Mood.STUCK, if (roomy) 140.dp else 88.dp)
            Text(
                copy.title, style = if (roomy) Zoes.title else Zoes.headline, color = colors.text, textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = if (roomy) 16.dp else 8.dp).semantics { heading() },
            )
            Text(
                copy.message, style = if (roomy) Zoes.body else Zoes.meta, color = colors.text2, textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = if (roomy) 8.dp else 6.dp).then(if (roomy) Modifier.widthIn(max = 300.dp) else Modifier),
            )
        }
        Spacer(Modifier.weight(1f))
        Column(
            Modifier.widthIn(max = 560.dp).padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = max(bottom, if (roomy) 44.dp else 24.dp)),
            Arrangement.spacedBy(8.dp),
        ) {
            when (reach) {
                Reachability.REVOKED -> {
                    ActionButton("Pair again", { actions.pairAgain(host) }, Modifier.fillMaxWidth())
                    ActionButton("Forget this machine", { forgetting = true }, Modifier.fillMaxWidth(), ActionKind.Destructive)
                }
                Reachability.UPDATE_APP -> ActionButton("Open the Play Store", { links.tryOpen(PLAY_STORE) }, Modifier.fillMaxWidth())
                else -> ActionButton("Try again", {
                    haptics.tap()
                    actions.restart(host)
                }, Modifier.fillMaxWidth())
            }
        }
    }
    if (forgetting) {
        ActionSheet(
            "Forget $name?", "This device stops connecting to it. Pair again to bring it back.", "Forget $name",
            onAction = { actions.forget(host) }, onDismiss = { forgetting = false },
        )
    }
}
