package app.zoes.android.settings

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.zoes.android.R
import app.zoes.android.design.ActionSheet
import app.zoes.android.design.Appearance
import app.zoes.android.design.CircleButton
import app.zoes.android.design.GroupCard
import app.zoes.android.design.GroupRow
import app.zoes.android.design.LaptopOutline
import app.zoes.android.design.LocalAppearance
import app.zoes.android.design.MenuItem
import app.zoes.android.design.MenuSection
import app.zoes.android.design.Motion
import app.zoes.android.design.Radius
import app.zoes.android.design.RowHeight
import app.zoes.android.design.RowSeparator
import app.zoes.android.design.RowValue
import app.zoes.android.design.SectionHeader
import app.zoes.android.design.Segment
import app.zoes.android.design.SegmentedControl
import app.zoes.android.design.ZIcon
import app.zoes.android.design.ZMenu
import app.zoes.android.design.Zoes
import app.zoes.android.design.rememberHaptics
import app.zoes.android.design.rememberReachability
import app.zoes.android.design.rowPress
import app.zoes.android.design.tryOpen
import app.zoes.stores.AppModel
import app.zoes.stores.HostModel
import app.zoes.stores.MachineFacts
import app.zoes.stores.machineName
import app.zoes.wire.Caps

private const val TAILSCALE_SETUP = "https://tailscale.com/kb/1017/install"

@Composable
fun SettingsScreen(app: AppModel, onBack: () -> Unit, onMachine: (hostId: String) -> Unit, onPair: () -> Unit, onForgot: (String) -> Unit) {
    val colors = Zoes.colors
    val hosts by app.hosts.collectAsState()
    val haptics = rememberHaptics()
    val links = LocalUriHandler.current
    val context = LocalContext.current
    val version = remember { context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty() }
    var forgetting by remember { mutableStateOf<HostModel?>(null) }
    val scroll = rememberScrollState()
    // The large title gives way to one in the bar once it has scrolled under it.
    val collapsed = scroll.value > with(LocalDensity.current) { 44.dp.toPx() }
    val inline by animateFloatAsState(if (collapsed) 1f else 0f, Motion.easeOut(200), label = "title")

    Column(Modifier.fillMaxSize().background(colors.bg).statusBarsPadding()) {
        Box(Modifier.fillMaxWidth().height(RowHeight.topBar).padding(horizontal = 12.dp)) {
            CircleButton(R.drawable.ic_back, "Back", onBack, Modifier.align(Alignment.CenterStart))
            Text("Settings", style = Zoes.headline, color = colors.text, modifier = Modifier.align(Alignment.Center).alpha(inline).clearAndSetSemantics {})
        }
        Column(Modifier.weight(1f).verticalScroll(scroll).navigationBarsPadding().padding(horizontal = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Column(Modifier.widthIn(max = 720.dp).padding(bottom = 24.dp), Arrangement.spacedBy(24.dp)) {
                Column {
                    Text(
                        "Settings", style = Zoes.largeTitle, color = colors.text,
                        modifier = Modifier.padding(top = 4.dp, bottom = 12.dp).semantics { heading() },
                    )
                    SectionHeader("Paired Machines")
                    GroupCard {
                        hosts.forEach { host ->
                            MachineRow(host, onOpen = { onMachine(host.id) }, onReconnect = { reconnect(app, host) }, onForget = { forgetting = host })
                            RowSeparator()
                        }
                        Row(
                            Modifier.fillMaxWidth().rowPress {
                                haptics.tap()
                                onPair()
                            }.heightIn(min = RowHeight.single).padding(horizontal = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) { ZIcon(R.drawable.ic_plus, tint = colors.accent, size = 18.dp) }
                            Text("Pair another machine", style = Zoes.rowTitle, color = colors.accent)
                        }
                    }
                }
                LocalAppearance.current?.let { setting ->
                    Column {
                        SectionHeader("Appearance")
                        SegmentedControl(Appearance.entries.map { Segment(it.name, it.label) }, setting.value.name, { setting.set(Appearance.valueOf(it)) })
                    }
                }
                Column {
                    SectionHeader("About")
                    GroupCard {
                        GroupRow("Version") { RowValue(version, chevron = false) }
                        RowSeparator(inset = 12.dp)
                        GroupRow("Protocol") { RowValue("${Caps.PROTOCOL_MAX}", chevron = false) }
                        RowSeparator(inset = 12.dp)
                        GroupRow("Setting up Tailscale", onClick = { links.tryOpen(TAILSCALE_SETUP) }) { RowValue() }
                    }
                }
            }
        }
    }

    forgetting?.let { host ->
        val state by host.state.collectAsState()
        val name = state.machineName(host.credentials.machineName)
        ActionSheet("Forget $name?", "This device stops connecting to it. Pair again to bring it back.", "Forget", onAction = {
            app.forget(host.id)
            onForgot(host.id)
        }, onDismiss = { forgetting = null })
    }
}

/** Dials a machine that is out of reach now; one whose link ended for good starts over. */
fun reconnect(app: AppModel, host: HostModel) {
    if (host.state.value.reachability(System.currentTimeMillis()).isFinal) app.restart(host.id) else host.reconnectNow()
}

@Composable
private fun MachineRow(host: HostModel, onOpen: () -> Unit, onReconnect: () -> Unit, onForget: () -> Unit) {
    val state by host.state.collectAsState()
    val reach = rememberReachability(state)
    var menu by remember { mutableStateOf(false) }
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    Box {
        GroupRow(
            state.machineName(host.credentials.machineName),
            Modifier.background(if (pressed) Zoes.colors.fill else Zoes.colors.surface)
                .combinedClickable(source, indication = null, onLongClickLabel = "Options", onLongClick = { menu = true }, onClick = onOpen)
                .semantics(mergeDescendants = true) {},
            detail = MachineFacts.status(reach, state.hello?.version),
            leading = { MachineTile() },
        ) { ZIcon(R.drawable.ic_chevron_right, tint = Zoes.colors.text3, size = 14.dp) }
        ZMenu(menu, { menu = false }, listOf(MenuSection(listOf(
            MenuItem("Reconnect", icon = R.drawable.ic_reload, onClick = onReconnect),
            MenuItem("Forget", icon = R.drawable.ic_trash, destructive = true, onClick = onForget),
        ))))
    }
}

@Composable
private fun MachineTile() {
    Box(Modifier.size(28.dp).background(Zoes.colors.fill, RoundedCornerShape(Radius.small)), contentAlignment = Alignment.Center) { LaptopOutline(16.dp) }
}
