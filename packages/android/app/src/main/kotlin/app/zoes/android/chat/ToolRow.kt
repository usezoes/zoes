package app.zoes.android.chat

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.zoes.android.R
import app.zoes.android.design.DiffStat
import app.zoes.android.design.RingSpinner
import app.zoes.android.design.Seal
import app.zoes.android.design.Space
import app.zoes.android.design.ZIcon
import app.zoes.android.design.Zoes
import app.zoes.android.design.rememberHaptics
import app.zoes.android.design.shimmer
import app.zoes.chat.Call
import app.zoes.chat.CallStatus
import app.zoes.chat.ToolSummary
import app.zoes.chat.editDiff

/** One call of a sub-agent, which opens to its diff or what it printed. */
@Composable
internal fun ToolRow(call: Call) {
    val colors = Zoes.colors
    val haptics = rememberHaptics()
    val tool = ToolSummary.of(call)
    val shell = tool.icon == ToolSummary.Icon.BASH
    val failed = call.status == CallStatus.Failed
    val diff = if (failed) null else editDiff(call)?.second
    val output = call.output?.takeIf { it.isNotBlank() }
    val opens = diff != null || output != null
    var open by rememberSaveable(call.id) { mutableStateOf(false) }
    Column {
        Row(
            Modifier.clickable(enabled = opens, role = Role.Button, interactionSource = null, indication = null) {
                haptics.tap()
                open = !open
            }.heightIn(min = 36.dp),
            Arrangement.spacedBy(Space.s), Alignment.CenterVertically,
        ) {
            val tile = RoundedCornerShape(7.dp)
            Box(Modifier.size(24.dp).background(colors.surface, tile).border(1.dp, colors.line, tile), contentAlignment = Alignment.Center) {
                ZIcon(toolIcon(tool.icon), tint = if (failed) colors.red else colors.text2, size = 14.dp)
            }
            Row(Modifier.weight(1f).shimmer(call.status == CallStatus.Running), Arrangement.spacedBy(Space.s), Alignment.CenterVertically) {
                Text(tool.verb, style = ChatFont.tool.copy(fontWeight = FontWeight.SemiBold), color = colors.text, maxLines = 1)
                if (tool.arg.isNotEmpty()) Text(tool.arg, style = ChatFont.mono, color = colors.text2, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                when (val outcome = tool.outcome) {
                    is ToolSummary.Outcome.Count -> Text(outcome.text, style = ChatFont.monoSmall, color = colors.text3)
                    is ToolSummary.Outcome.Diff -> DiffStat(outcome.added, outcome.removed)
                    null -> Unit
                }
                when {
                    call.status == CallStatus.Running -> RingSpinner(12.dp)
                    failed -> ZIcon(R.drawable.ic_circle_x, tint = colors.red, size = 14.dp, label = "Failed")
                    shell -> Seal(13.dp)
                }
                if (opens) ZIcon(if (open) R.drawable.ic_chevron_down else R.drawable.ic_chevron_right, tint = colors.text3, size = 13.dp)
            }
        }
        val card = Modifier.padding(start = 32.dp, top = 2.dp, bottom = Space.xs)
        if (open && diff != null) ChatDiff(diff.lines, card)
        else if (open && output != null) ToolOutput(output, failed, tool.arg.takeIf { shell }, card)
    }
}

@DrawableRes
internal fun toolIcon(icon: ToolSummary.Icon): Int = when (icon) {
    ToolSummary.Icon.READ -> R.drawable.ic_file
    ToolSummary.Icon.EDIT -> R.drawable.ic_pencil
    ToolSummary.Icon.WRITE -> R.drawable.ic_file_plus
    ToolSummary.Icon.SEARCH -> R.drawable.ic_search
    ToolSummary.Icon.WEB -> R.drawable.ic_globe
    ToolSummary.Icon.BASH -> R.drawable.ic_terminal
    ToolSummary.Icon.SLASH -> R.drawable.ic_bolt
    ToolSummary.Icon.GEAR -> R.drawable.ic_tool
}
