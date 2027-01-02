package app.zoes.android.chat.composer

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.zoes.android.design.StatusMark
import app.zoes.android.design.Zoes
import app.zoes.android.design.rememberHaptics
import app.zoes.domain.Status

/** The sub-agents at work, atop the box. */
@Composable
fun AgentsChip(agents: String, onClick: () -> Unit) {
    val colors = Zoes.colors
    val haptics = rememberHaptics()
    Row(
        Modifier.padding(start = 10.dp, end = 10.dp, top = 2.dp).clickable(role = Role.Button, interactionSource = null, indication = null) {
            haptics.tap()
            onClick()
        }.padding(vertical = 8.dp).background(colors.fill, CircleShape).heightIn(min = 26.dp).padding(horizontal = 10.dp),
        Arrangement.spacedBy(5.dp), Alignment.CenterVertically,
    ) {
        StatusMark(Status.WORKING, 11.dp)
        Text(agents, style = Zoes.pill, color = colors.text)
    }
}
