package app.zoes.android.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import app.zoes.android.R
import app.zoes.android.design.ActionButton
import app.zoes.android.design.ActionKind
import app.zoes.android.design.ActionSheet
import app.zoes.android.design.GroupCard
import app.zoes.android.design.GroupRow
import app.zoes.android.design.LaptopOutline
import app.zoes.android.design.RowHeight
import app.zoes.android.design.RowSeparator
import app.zoes.android.design.Seal
import app.zoes.android.design.SectionHeader
import app.zoes.android.design.TopBar
import app.zoes.android.design.ZIcon
import app.zoes.android.design.Zoes
import app.zoes.android.design.card
import app.zoes.android.design.rememberHaptics
import app.zoes.android.design.rememberReachability
import app.zoes.android.design.rowPress
import app.zoes.stores.AppModel
import app.zoes.stores.HostModel
import app.zoes.stores.MachineFacts
import app.zoes.stores.Reachability
import app.zoes.stores.machineName

private class Fact(val name: String, val value: String, val mono: Boolean = false, val failed: Boolean = false)

/** One machine: its link, Tailscale and keep-awake, what this phone may do on it, and forgetting it. */
@Composable
fun MachineScreen(app: AppModel, host: HostModel, onBack: () -> Unit, onForgot: (String) -> Unit) {
    val colors = Zoes.colors
    val state by host.state.collectAsState()
    val reach = rememberReachability(state)
    val haptics = rememberHaptics()
    val name = state.machineName(host.credentials.machineName)
    var forgetting by remember { mutableStateOf(false) }
    val facts = buildList {
        add(Fact("Status", reach.label))
        add(Fact("Address", host.credentials.host, mono = true))
        state.hello?.version?.let { add(Fact("Zoes", it, mono = true)) }
        state.hello?.host?.let {
            add(Fact("Tailscale", if (it.tailnet) "Connected" else "Off"))
            add(Fact("Keeping awake", if (it.keepingAwake) "On" else "Off"))
            it.upgradeFailed?.let { failed -> add(Fact("Last update", "$failed failed", failed = true)) }
        }
    }

    Column(Modifier.fillMaxSize().background(colors.bg).statusBarsPadding()) {
        TopBar(name, onBack)
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(horizontal = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(Modifier.widthIn(max = 720.dp).padding(top = 8.dp, bottom = 24.dp), Arrangement.spacedBy(24.dp)) {
                Box(Modifier.align(Alignment.CenterHorizontally).size(72.dp).card(20.dp).clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
                    LaptopOutline(34.dp)
                }
                Column {
                    SectionHeader("Connection")
                    GroupCard {
                        facts.forEachIndexed { i, fact ->
                            if (i > 0) RowSeparator(inset = 12.dp)
                            GroupRow(fact.name, Modifier.semantics(mergeDescendants = true) {}) {
                                SelectionContainer {
                                    Text(
                                        fact.value,
                                        style = if (fact.mono) Zoes.subheadline.copy(fontFamily = FontFamily.Monospace) else Zoes.body,
                                        color = if (fact.failed) colors.red else colors.text2,
                                    )
                                }
                            }
                        }
                    }
                    if (reach != Reachability.ONLINE) {
                        ActionButton("Reconnect", {
                            haptics.tap()
                            reconnect(app, host)
                        }, Modifier.fillMaxWidth().padding(top = 12.dp), ActionKind.Secondary, icon = R.drawable.ic_reload)
                    }
                }
                Column {
                    SectionHeader("This device can")
                    GroupCard {
                        MachineFacts.grants(state.hello?.scopes).forEachIndexed { i, grant ->
                            if (i > 0) RowSeparator(inset = 12.dp)
                            GroupRow(grant.title, Modifier.semantics(mergeDescendants = true) { stateDescription = if (grant.allowed) "Allowed" else "Not allowed" }) {
                                if (grant.allowed) Seal(15.dp) else ZIcon(R.drawable.ic_x, tint = colors.text3, size = 14.dp)
                            }
                        }
                    }
                    Text("The machine decides these in Zoes → Settings → Phone.", style = Zoes.meta, color = colors.text2, modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 8.dp))
                }
                Box(
                    Modifier.fillMaxWidth().card().rowPress { forgetting = true }.heightIn(min = RowHeight.single).padding(horizontal = 12.dp),
                    contentAlignment = Alignment.CenterStart,
                ) { Text("Forget this machine", style = Zoes.rowTitle, color = colors.red) }
            }
        }
    }

    if (forgetting) {
        ActionSheet(
            "Forget $name?", "This device stops connecting to $name. To remove it on the machine too, revoke it in Zoes → Settings → Phone.", "Forget",
            onAction = {
                app.forget(host.id)
                onForgot(host.id)
            },
            onDismiss = { forgetting = false },
        )
    }
}
