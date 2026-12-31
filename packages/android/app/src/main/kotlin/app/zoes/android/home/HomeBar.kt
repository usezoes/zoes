package app.zoes.android.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zoes.android.R
import app.zoes.android.design.CircleButton
import app.zoes.android.design.Dot
import app.zoes.android.design.HitTarget
import app.zoes.android.design.MenuItem
import app.zoes.android.design.MenuSection
import app.zoes.android.design.ZIcon
import app.zoes.android.design.ZMenu
import app.zoes.android.design.Zoes
import app.zoes.android.design.glass
import app.zoes.android.design.pressable
import app.zoes.android.design.rememberHaptics
import app.zoes.android.design.rememberReachability
import app.zoes.domain.upNextCount
import app.zoes.stores.HostModel
import app.zoes.stores.Reachability

/** The machine and Settings, over Home and over what takes its place. */
@Composable
fun HomeBar(host: HostModel, hosts: List<HostModel>, onSelect: (String) -> Unit, onPair: () -> Unit, onSettings: () -> Unit, modifier: Modifier = Modifier) {
    val colors = Zoes.colors
    val haptics = rememberHaptics()
    val state by host.state.collectAsState()
    val reach = rememberReachability(state)
    var open by remember { mutableStateOf(false) }
    val name = host.credentials.machineName
    val machines = hosts.map { other ->
        val otherState by other.state.collectAsState()
        val waiting = remember(otherState.agents) { upNextCount(otherState.agents) }
        val label = otherState.reachability(System.currentTimeMillis()).label
        waiting to MenuItem(
            other.credentials.machineName, icon = R.drawable.ic_laptop, hint = if (waiting > 0) "$waiting up next · $label" else label, checked = other.id == host.id,
            onClick = {
                haptics.tap()
                onSelect(other.id)
            },
        )
    }
    val othersWait = machines.any { (waiting, item) -> waiting > 0 && !item.checked }
    Row(
        modifier.fillMaxWidth().height(56.dp).padding(start = 16.dp, end = 14.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f, fill = false)) {
            Row(
                Modifier.pressable { open = !open }.glass(CircleShape).height(HitTarget).padding(start = 12.dp, end = 14.dp)
                    .semantics(mergeDescendants = true) { contentDescription = "Machine: $name, ${reach.label}" + if (othersWait) ", another machine has sessions up next" else "" },
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box {
                    ZIcon(R.drawable.ic_laptop, size = 20.dp)
                    Box(
                        Modifier.align(Alignment.BottomEnd).offset(x = 5.dp, y = 3.dp).size(11.dp).background(colors.bg, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) { Dot(linkColor(reach), 7.dp) }
                }
                Text(name, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                if (othersWait) Dot(colors.accent, 7.dp)
                ZIcon(R.drawable.ic_chevron_down, tint = colors.text2, size = 14.dp)
            }
            ZMenu(open, { open = false }, listOf(
                MenuSection(machines.map { it.second }),
                MenuSection(listOf(MenuItem("Pair another machine", icon = R.drawable.ic_plus, onClick = onPair))),
            ))
        }
        CircleButton(R.drawable.ic_settings, "Settings", onSettings)
    }
}

@Composable
fun linkColor(reach: Reachability): Color = when (reach) {
    Reachability.ONLINE -> Zoes.colors.greenBar
    Reachability.CONNECTING, Reachability.RECONNECTING -> Zoes.colors.amberDot
    else -> Zoes.colors.text3
}
