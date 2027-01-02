package app.zoes.android.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.zoes.android.R
import app.zoes.android.chat.asks.FittedSheet
import app.zoes.android.design.ActionButton
import app.zoes.android.design.ActionKind
import app.zoes.android.design.ActionSize
import app.zoes.android.design.CircleButton
import app.zoes.android.design.Space
import app.zoes.android.design.Zoes
import app.zoes.chat.GoalText
import app.zoes.wire.Goal

/** The agent's goal in full, with what can be done to it. It closes once the goal is over. */
@Composable
internal fun GoalSheet(goal: Goal?, pauses: Boolean, onAct: (String) -> Unit, onClosed: () -> Unit) {
    val colors = Zoes.colors
    val standing = goal?.takeIf { GoalText.state(it) != null }
    val shown = rememberLast(standing) ?: return
    var acted by remember { mutableStateOf(false) }
    fun act(verb: String) {
        acted = true
        onAct(verb)
    }
    FittedSheet(
        onClosed,
        gone = acted || standing == null,
        header = { close -> WorkSheetHeader("Goal", close) },
        footer = {
            Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                if (pauses) {
                    val active = shown.status == "active"
                    ActionButton(if (active) "Pause" else "Resume", { act(if (active) "pause" else "resume") }, Modifier.weight(1f), ActionKind.Secondary, ActionSize.Large, enabled = !acted)
                }
                ActionButton("Clear the goal", { act("clear") }, Modifier.weight(1f), ActionKind.Destructive, ActionSize.Large, enabled = !acted)
            }
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(GoalText.state(shown).orEmpty(), style = Zoes.meta.copy(fontWeight = FontWeight.Medium), color = colors.text2)
            SelectionContainer { Text(shown.objective, style = Zoes.callout, color = colors.text) }
            GoalText.spent(shown)?.let { Text(it, style = Zoes.meta.copy(fontFamily = FontFamily.Monospace), color = colors.text2) }
        }
    }
}

@Composable
internal fun WorkSheetHeader(title: String, close: () -> Unit) {
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Text(title, style = Zoes.title.copy(fontWeight = FontWeight.Bold), color = Zoes.colors.text, modifier = Modifier.semantics { heading() })
        CircleButton(R.drawable.ic_x, "Close", close)
    }
}

/** `value`, or the last there was, so a sheet keeps what it shows while it slides away. */
@Composable
internal fun <T : Any> rememberLast(value: T?): T? {
    val last = remember { object { var value: T? = null } }
    if (value != null) last.value = value
    return last.value
}
