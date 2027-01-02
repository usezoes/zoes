package app.zoes.android.chat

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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zoes.android.R
import app.zoes.android.chat.asks.FittedSheet
import app.zoes.android.design.ActionButton
import app.zoes.android.design.ActionKind
import app.zoes.android.design.ActionSize
import app.zoes.android.design.GradientSpinner
import app.zoes.android.design.Space
import app.zoes.android.design.ZIcon
import app.zoes.android.design.Zoes
import app.zoes.android.design.rememberHaptics
import app.zoes.chat.Agent
import app.zoes.chat.Background
import app.zoes.chat.Call

/** What runs on past its turn: a tap opens a sub-agent, or shows a command where it ran. It closes once nothing does. */
@Composable
internal fun BackgroundSheet(tasks: List<Call>, stops: Boolean, onStop: () -> Unit, onShow: (Call) -> Unit, onClosed: () -> Unit) {
    val haptics = rememberHaptics()
    val shown = rememberLast(tasks.ifEmpty { null }) ?: return
    var picked by remember { mutableStateOf<Call?>(null) }
    FittedSheet(
        onClosed = {
            onClosed()
            picked?.let(onShow)
        },
        gone = tasks.isEmpty() || picked != null,
        header = { close -> WorkSheetHeader("Background tasks", close) },
        footer = {
            if (stops) {
                ActionButton(
                    "Stop all",
                    {
                        haptics.warning()
                        onStop()
                    },
                    Modifier.fillMaxWidth(), ActionKind.Destructive, ActionSize.Large,
                )
            }
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            shown.forEach { call -> TaskRow(call) { picked = call } }
        }
    }
}

@Composable
private fun TaskRow(call: Call, onClick: () -> Unit) {
    val colors = Zoes.colors
    val agent = call.agent
    val row = RoundedCornerShape(10.dp)
    Row(
        Modifier.fillMaxWidth().clip(row).background(colors.surface, row).border(1.dp, colors.line, row).clickable(role = Role.Button, onClick = onClick).heightIn(min = 48.dp).padding(horizontal = Space.s),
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
