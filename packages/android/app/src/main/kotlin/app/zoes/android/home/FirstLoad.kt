package app.zoes.android.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zoes.android.design.ActionButton
import app.zoes.android.design.ActionKind
import app.zoes.android.design.ActionSize
import app.zoes.android.design.Mascot
import app.zoes.android.design.Mood
import app.zoes.android.design.Zoes
import app.zoes.android.design.rememberHaptics
import app.zoes.android.design.rememberReachability
import app.zoes.stores.HostModel
import app.zoes.stores.HostState
import app.zoes.stores.Reachability

/** In place of a machine's list until it can show: a spinner, then why the machine can't be reached. `onShowSaved` is null when it has sent nothing. */
@Composable
fun FirstLoad(host: HostModel, state: HostState, onShowSaved: (() -> Unit)?, modifier: Modifier = Modifier) {
    val haptics = rememberHaptics()
    val machine = host.credentials.machineName
    val reach = rememberReachability(state)
    when {
        state.retrying -> Screen("Reconnecting…", Mood.WAITING, "Trying to reach $machine over Tailscale.", modifier) {
            ActionButton("Cancel", {
                haptics.tap()
                host.cancelRetry()
            }, kind = ActionKind.Secondary, size = ActionSize.Large)
        }
        reach == Reachability.UNREACHABLE -> Screen("No connection", Mood.STUCK, "Make sure $machine is awake and connected to Tailscale.", modifier) {
            ActionButton("Retry connection", {
                haptics.tap()
                host.retry()
            }, size = ActionSize.Large)
            if (onShowSaved != null) ActionButton("View saved sessions", onShowSaved, kind = ActionKind.Link, size = ActionSize.Large)
        }
        else -> Column(modifier.fillMaxSize(), Arrangement.spacedBy(10.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
            CircularProgressIndicator(color = Zoes.colors.text2, strokeWidth = 2.dp)
            Text("Connecting to $machine…", style = Zoes.body, color = Zoes.colors.text2)
        }
    }
}

@Composable
private fun Screen(title: String, mood: Mood, detail: String, modifier: Modifier, actions: @Composable () -> Unit) {
    Column(modifier.fillMaxSize().padding(horizontal = 24.dp), Arrangement.Center, Alignment.CenterHorizontally) {
        Mascot(mood, 112.dp, Modifier.padding(bottom = 24.dp))
        Text(title, fontSize = 26.sp, lineHeight = 32.sp, fontWeight = FontWeight.Bold, color = Zoes.colors.text, textAlign = TextAlign.Center)
        Text(detail, style = Zoes.body, color = Zoes.colors.text2, textAlign = TextAlign.Center, modifier = Modifier.widthIn(max = 300.dp).padding(top = 8.dp))
        Column(Modifier.padding(top = 28.dp), Arrangement.spacedBy(4.dp), Alignment.CenterHorizontally) { actions() }
    }
}
