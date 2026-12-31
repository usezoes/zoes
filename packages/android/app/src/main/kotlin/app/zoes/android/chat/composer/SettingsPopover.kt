package app.zoes.android.chat.composer

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.zoes.android.R
import app.zoes.android.design.AgentTile
import app.zoes.android.design.EffortSlider
import app.zoes.android.design.Radius
import app.zoes.android.design.RowHeight
import app.zoes.android.design.ZIcon
import app.zoes.android.design.Zoes
import app.zoes.android.design.fades
import app.zoes.android.design.floating
import app.zoes.chat.GoalPill
import app.zoes.chat.ModelPill
import app.zoes.domain.AgentName
import app.zoes.wire.AgentModel
import app.zoes.wire.Goal

/** The effort slider, over the composer. An agent that hasn't said its effort starts on "Default". */
@Composable
fun EffortPopover(provider: String, efforts: List<String>, effort: String?, onPick: (String) -> Unit) {
    val set = efforts.indexOf(effort)
    val unset = if (set < 0) 1 else 0
    Popover {
        Column(Modifier.padding(12.dp)) {
            Text(
                AgentName.effort(provider), style = Zoes.groupHeader.copy(fontWeight = FontWeight.Medium), color = Zoes.colors.text,
                modifier = Modifier.padding(start = 2.dp, end = 2.dp, bottom = 10.dp),
            )
            EffortSlider(
                List(unset) { "Default" } + efforts.map(ModelPill::effortLabel), selection = set.coerceAtLeast(0), unsetFirst = unset == 1,
                onPick = { if (it >= unset) onPick(efforts[it - unset]) },
            )
        }
    }
}

/** The goal in full, over the composer, with what can be done to it. */
@Composable
fun GoalPopover(goal: Goal, pauses: Boolean, onAct: (String) -> Unit) {
    val colors = Zoes.colors
    val active = goal.status == "active"
    Popover {
        Column {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), Arrangement.spacedBy(4.dp)) {
                Text("Goal", style = Zoes.pill, color = colors.text2)
                Text(goal.objective, style = Zoes.subheadline, color = colors.text)
                GoalPill.spent(goal)?.let { Text(it, style = Zoes.meta.copy(fontFamily = FontFamily.Monospace), color = colors.text2) }
            }
            if (pauses) GoalAction(if (active) "Pause" else "Resume", if (active) R.drawable.ic_pause else R.drawable.ic_play, colors.text) { onAct(if (active) "pause" else "resume") }
            GoalAction("Clear the goal", R.drawable.ic_trash, colors.red) { onAct("clear") }
        }
    }
}

@Composable
private fun GoalAction(title: String, @DrawableRes icon: Int, ink: Color, onClick: () -> Unit) {
    Box(Modifier.fillMaxWidth().height(1.dp).background(Zoes.colors.line))
    Row(Modifier.fillMaxWidth().fades(onClick = onClick).heightIn(min = RowHeight.single).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), style = Zoes.body, color = ink)
        ZIcon(icon, tint = ink, size = 16.dp)
    }
}

@Composable
fun ModelPopover(provider: String, models: List<AgentModel>, running: AgentModel?, onPick: (String) -> Unit) {
    val colors = Zoes.colors
    Popover {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(PaddingValues(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 6.dp))) {
            Text("Model", style = Zoes.groupHeader, color = colors.text2, modifier = Modifier.padding(start = 2.dp, end = 2.dp, bottom = 2.dp))
            models.forEachIndexed { i, model ->
                if (i > 0) Box(Modifier.padding(start = 34.dp).fillMaxWidth().height(1.dp).background(colors.line))
                Row(
                    Modifier.fillMaxWidth().semantics { selected = model == running }.fades { onPick(model.value) }.heightIn(min = RowHeight.single).padding(horizontal = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AgentTile(provider, 20.dp)
                    Text(ModelPill.name(model), style = Zoes.rowTitle, color = colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    ModelPill.group(model)?.let { Text(it, style = Zoes.meta, color = colors.text2, maxLines = 1) }
                    if (model == running) {
                        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) { ZIcon(R.drawable.ic_check, size = 16.dp) }
                    }
                }
            }
        }
    }
}

@Composable
private fun Popover(content: @Composable () -> Unit) {
    val shape = RoundedCornerShape(Radius.popover)
    Box(Modifier.width(300.dp).floating(shape).clip(shape).background(Zoes.colors.popover).border(1.dp, Zoes.colors.line, shape).pointerInput(Unit) {}) { content() }
}
