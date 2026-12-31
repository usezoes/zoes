package app.zoes.android.chat.composer

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zoes.android.R
import app.zoes.android.chat.AgentMark
import app.zoes.android.chat.ChatFont
import app.zoes.android.chat.Ticking
import app.zoes.android.design.GradientSpinner
import app.zoes.android.design.HitTarget
import app.zoes.android.design.Space
import app.zoes.android.design.ZIcon
import app.zoes.android.design.Zoes
import app.zoes.android.design.fades
import app.zoes.android.design.rememberHaptics
import app.zoes.chat.Agent
import app.zoes.chat.Background
import app.zoes.chat.Call

/** What runs on past its turn: a tap opens a sub-agent, or shows a command where it ran. */
@Composable
fun BackgroundTray(tasks: List<Call>, stops: Boolean, onStop: () -> Unit, onShow: (Call) -> Unit, onHide: () -> Unit) {
    val colors = Zoes.colors
    val haptics = rememberHaptics()
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.heightIn(min = 30.dp).padding(start = Space.s), Arrangement.spacedBy(Space.s), Alignment.CenterVertically) {
            ZIcon(R.drawable.ic_layers, tint = colors.text2, size = 14.dp)
            Text("${tasks.size} in background", Modifier.weight(1f), style = Zoes.pill.copy(fontWeight = FontWeight.SemiBold), color = colors.text2)
            if (stops) {
                Row(
                    Modifier.fades {
                        haptics.warning()
                        onStop()
                    }.padding(horizontal = 6.dp, vertical = 7.dp),
                    Arrangement.spacedBy(6.dp), Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(8.dp).background(colors.text2, RoundedCornerShape(2.dp)))
                    Text("Stop all", style = Zoes.pill.copy(fontWeight = FontWeight.SemiBold), color = colors.text2)
                }
            }
            Box(
                Modifier.size(width = HitTarget, height = 30.dp).clickable(role = Role.Button, interactionSource = null, indication = null, onClick = onHide),
                contentAlignment = Alignment.Center,
            ) { ZIcon(R.drawable.ic_chevron_down, tint = colors.text2, size = 13.dp, label = "Hide") }
        }
        Column(Modifier.heightIn(max = 240.dp).verticalScroll(rememberScrollState()), Arrangement.spacedBy(6.dp)) { tasks.forEach { TaskRow(it, onShow) } }
    }
}

@Composable
private fun TaskRow(call: Call, onShow: (Call) -> Unit) {
    val colors = Zoes.colors
    val agent = call.agent
    val row = RoundedCornerShape(10.dp)
    Row(
        Modifier.fillMaxWidth().clip(row).background(colors.surface, row).border(1.dp, colors.line, row).clickable(role = Role.Button) { onShow(call) }.heightIn(min = 48.dp).padding(horizontal = Space.s),
        Arrangement.spacedBy(Space.s), Alignment.CenterVertically,
    ) {
        Box(Modifier.width(14.dp), contentAlignment = Alignment.Center) { if (agent != null) AgentMark(Agent.mark(call, agent), 11.dp) else GradientSpinner(11.dp) }
        Column(Modifier.weight(1f).padding(vertical = 4.dp), Arrangement.spacedBy(2.dp)) {
            Text(Background.name(call), style = if (agent == null) ChatFont.mono else ChatFont.small, color = colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Ticking { now ->
                Text(Background.line(call, now), style = ChatFont.caption.copy(fontSize = 12.sp, lineHeight = 16.sp), color = colors.text2, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        ZIcon(if (agent != null) R.drawable.ic_chevron_right else R.drawable.ic_arrow_up, tint = colors.text3, size = 13.dp)
    }
}
