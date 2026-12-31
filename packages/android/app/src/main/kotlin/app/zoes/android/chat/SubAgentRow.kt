package app.zoes.android.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.zoes.android.R
import app.zoes.android.design.AgentTile
import app.zoes.android.design.Space
import app.zoes.android.design.StatusMark
import app.zoes.android.design.ZIcon
import app.zoes.android.design.Zoes
import app.zoes.android.design.card
import app.zoes.android.design.rememberHaptics
import app.zoes.chat.Agent
import app.zoes.chat.Call
import app.zoes.chat.Mark
import app.zoes.chat.SubAgent
import app.zoes.domain.Status

@Composable
internal fun SubAgentRow(call: Call, agent: SubAgent, provider: String, onOpen: () -> Unit) {
    val colors = Zoes.colors
    val haptics = rememberHaptics()
    Row(
        Modifier.padding(vertical = 2.dp).fillMaxWidth().card().clickable(role = Role.Button) {
            haptics.tap()
            onOpen()
        }.heightIn(min = 56.dp).padding(horizontal = Space.m),
        Arrangement.spacedBy(Space.m), Alignment.CenterVertically,
    ) {
        AgentTile(provider, 28.dp)
        Column(Modifier.weight(1f).padding(vertical = 6.dp), Arrangement.spacedBy(2.dp)) {
            Text(Agent.name(agent), style = Zoes.body, color = colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(Agent.status(call, agent), style = ChatFont.caption, color = colors.text2, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        AgentMark(Agent.mark(call, agent))
        ZIcon(R.drawable.ic_chevron_right, tint = colors.text3, size = 13.dp)
    }
}

@Composable
internal fun AgentMark(mark: Mark, size: Dp = 14.dp) = when (mark) {
    Mark.STARTING -> ZIcon(R.drawable.ic_clock, tint = Zoes.colors.text2, size = size)
    Mark.RUNNING -> StatusMark(Status.WORKING, size)
    Mark.DONE -> StatusMark(Status.DONE, size)
    Mark.FAILED -> StatusMark(Status.FAILED, size)
}
