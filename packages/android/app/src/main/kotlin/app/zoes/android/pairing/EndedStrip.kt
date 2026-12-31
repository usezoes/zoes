package app.zoes.android.pairing

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.zoes.android.R
import app.zoes.android.design.HitTarget
import app.zoes.android.design.ZIcon
import app.zoes.android.design.Zoes
import app.zoes.android.design.fades
import app.zoes.android.design.rememberHaptics
import app.zoes.android.design.rememberReachability
import app.zoes.android.design.tryOpen
import app.zoes.stores.HostModel
import app.zoes.stores.Reachability
import app.zoes.stores.endedCopy
import app.zoes.stores.machineName

/**
 * Across a screen pushed for a machine whose link ended for good: why, and the way back, as `EndedView` says it. What the
 * screen shows stays readable.
 */
@Composable
fun EndedStrip(host: HostModel, modifier: Modifier = Modifier) {
    val colors = Zoes.colors
    val state by host.state.collectAsState()
    val reach = rememberReachability(state)
    if (!reach.isFinal) return
    val copy = reach.endedCopy(state.machineName(host.credentials.machineName))
    val actions = LocalEndedActions.current
    val haptics = rememberHaptics()
    val links = LocalUriHandler.current
    Row(
        modifier.fillMaxWidth().background(colors.surface).background(colors.redBackground).heightIn(min = HitTarget).padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ZIcon(R.drawable.ic_unlink, tint = colors.red, size = 18.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(copy.title, style = Zoes.meta.copy(fontWeight = FontWeight.SemiBold), color = colors.text)
            Text(copy.message, style = Zoes.meta, color = colors.text3, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        val (label, act) = when (reach) {
            Reachability.REVOKED -> "Pair again" to { actions.pairAgain(host) }
            Reachability.UPDATE_APP -> "Play Store" to { links.tryOpen(PLAY_STORE) }
            else -> "Try again" to {
                haptics.tap()
                actions.restart(host)
            }
        }
        Text(label, style = Zoes.body.copy(fontWeight = FontWeight.SemiBold), color = colors.accent, modifier = Modifier.fades(onClick = act).padding(vertical = 10.dp))
    }
}
