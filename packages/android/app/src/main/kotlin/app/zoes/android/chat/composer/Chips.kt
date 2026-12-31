package app.zoes.android.chat.composer

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.zoes.android.R
import app.zoes.android.design.StatusMark
import app.zoes.android.design.ZIcon
import app.zoes.android.design.Zoes
import app.zoes.android.design.rememberHaptics
import app.zoes.android.design.shimmer
import app.zoes.chat.GoalPill
import app.zoes.domain.Status
import app.zoes.wire.Goal

/** What the agent keeps going at, atop the box: its goal, what runs in the background, and its sub-agents at work. */
@Composable
fun Chips(goal: Goal?, goalOpen: Boolean, onGoal: () -> Unit, tasks: Int, tasksOpen: Boolean, onTasks: () -> Unit, agents: String?, onAgents: () -> Unit) {
    val colors = Zoes.colors
    val words = goal?.let(GoalPill::label)
    if (words == null && tasks == 0 && agents == null) return
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(start = 10.dp, end = 10.dp, top = 2.dp), Arrangement.spacedBy(6.dp)) {
        if (words != null) {
            Chip(colors.accentBackground, onGoal, border = colors.accent.takeIf { goalOpen }) {
                ZIcon(R.drawable.ic_target, tint = colors.accent, size = 13.dp)
                Text(words, Modifier.shimmer(goal.status == "active"), style = Zoes.pill, color = colors.accent)
            }
        }
        if (tasks > 0) {
            val ink = if (tasksOpen) colors.textInverse else colors.text
            Chip(if (tasksOpen) colors.text else colors.fill, onTasks) {
                ZIcon(R.drawable.ic_layers, tint = ink, size = 13.dp)
                Text("$tasks in background", style = Zoes.pill, color = ink)
            }
        }
        if (agents != null) {
            Chip(colors.fill, onAgents) {
                StatusMark(Status.WORKING, 11.dp)
                Text(agents, style = Zoes.pill, color = colors.text)
            }
        }
    }
}

@Composable
private fun Chip(fill: Color, onClick: () -> Unit, border: Color? = null, content: @Composable RowScope.() -> Unit) {
    val haptics = rememberHaptics()
    Row(
        Modifier.clickable(role = Role.Button, interactionSource = null, indication = null) {
            haptics.tap()
            onClick()
        }.padding(vertical = 8.dp).background(fill, CircleShape).then(if (border != null) Modifier.border(1.dp, border, CircleShape) else Modifier)
            .heightIn(min = 26.dp).padding(horizontal = 10.dp),
        Arrangement.spacedBy(5.dp), Alignment.CenterVertically, content = content,
    )
}
