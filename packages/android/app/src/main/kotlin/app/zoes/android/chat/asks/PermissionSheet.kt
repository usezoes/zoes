package app.zoes.android.chat.asks

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.zoes.android.R
import app.zoes.android.design.CircleButton
import app.zoes.android.design.Radius
import app.zoes.android.design.RingSpinner
import app.zoes.android.design.Space
import app.zoes.android.design.ZIcon
import app.zoes.android.design.Zoes
import app.zoes.android.design.fades
import app.zoes.android.design.rememberHaptics
import app.zoes.chat.RequestText
import app.zoes.chat.requestText
import app.zoes.wire.AgentSummary
import app.zoes.wire.PermissionRequest

/** A permission request in full, with its answers: Deny, Reply with feedback, Allow once, and what else pocketd offers. */
@Composable
fun PermissionSheet(
    request: PermissionRequest,
    ask: Ask,
    agent: AgentSummary?,
    onAllow: (option: String?) -> Unit,
    onDeny: (message: String?) -> Unit,
    onClosed: () -> Unit,
) {
    val colors = Zoes.colors
    val haptics = rememberHaptics()
    val said = remember(request) { requestText(request) }
    val reply = rememberTextFieldState()
    var replying by remember { mutableStateOf(false) }
    val enabled = ask.online && !ask.sent
    val scroll = rememberScrollState()
    // The field opens under what may be a long diff, as the keyboard takes half the room.
    if (replying) LaunchedEffect(scroll) { snapshotFlow { scroll.maxValue }.collect { scroll.scrollTo(it) } }
    fun allow(option: String?) {
        haptics.success()
        onAllow(option)
    }
    FittedSheet(
        onClosed, ask.gone, scroll,
        header = { close ->
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
                RequestGlyph(R.drawable.ic_hand, 48.dp)
                CircleButton(R.drawable.ic_x, "Close", close)
            }
        },
        footer = {
            if (ask.answerable) Column(verticalArrangement = Arrangement.spacedBy(Space.s)) {
                ask.notice?.let { Text(it, style = Zoes.meta, color = colors.amber) }
                request.options.orEmpty().forEach { option ->
                    Answer(option.label, colors.fill, colors.text, Modifier.fillMaxWidth(), enabled) { allow(option.id) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                    Answer("Deny", colors.red.copy(alpha = 0.15f), colors.red, Modifier.weight(1f), enabled) {
                        haptics.warning()
                        onDeny(null)
                    }
                    if (request.feedback == true) {
                        Answer(if (replying) "Send" else "Reply", colors.accent.copy(alpha = 0.15f), colors.accent, Modifier.weight(1f), enabled && !(replying && reply.text.isBlank())) {
                            if (replying) onDeny(reply.text.toString()) else replying = true
                        }
                    }
                    Answer("Allow once", colors.text, colors.textInverse, Modifier.weight(1f), enabled, busy = ask.sent) { allow(null) }
                }
            }
        },
    ) {
        Column {
            Text(said.title, style = Zoes.title.copy(fontWeight = FontWeight.Bold), color = colors.text, modifier = Modifier.semantics { heading() })
            Text(status(said, ask), style = Zoes.callout, color = colors.text2, modifier = Modifier.padding(top = 6.dp, bottom = 20.dp))
            Subject(said, agent)
            if (replying) {
                val focus = remember { FocusRequester() }
                LaunchedEffect(Unit) { focus.requestFocus() }
                Spacer(Modifier.height(Space.m))
                AskField(reply, "Tell ${ask.who} what to do instead", Radius.popover, lines = 6, Modifier.focusRequester(focus))
            }
        }
    }
}

private fun status(said: RequestText, ask: Ask): String = when {
    !ask.answerable -> "${ask.who} wants to ${said.wants}. Answer it on ${ask.machine}."
    ask.online -> "${ask.who} wants to ${said.wants} on ${ask.machine}."
    else -> "Reconnect to ${ask.machine} to answer this request."
}

/** What it would act on: where, then the command or the file, then a file's change. */
@Composable
private fun Subject(said: RequestText, agent: AgentSummary?) {
    val colors = Zoes.colors
    val shape = RoundedCornerShape(Radius.card)
    val place = Zoes.meta.copy(fontWeight = FontWeight.Medium)
    Column(Modifier.fillMaxWidth().clip(shape).background(colors.surface).border(1.dp, colors.line, shape)) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 11.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
            ZIcon(R.drawable.ic_folder, tint = colors.text2, size = 14.dp)
            Text((agent?.project ?: agent?.cwd).orEmpty().trimEnd('/').substringAfterLast('/'), style = place, color = colors.text2, maxLines = 1)
            agent?.branch?.takeIf { it.isNotEmpty() }?.let {
                ZIcon(R.drawable.ic_branch, tint = colors.text2, size = 13.dp)
                Text(it, style = place, color = colors.text2, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Line()
        SelectionContainer(Modifier.padding(14.dp)) { Text(said.subject, style = Zoes.meta.copy(fontFamily = FontFamily.Monospace), color = colors.text) }
        said.diff?.takeIf { it.lines.isNotEmpty() }?.let {
            Line()
            RequestDiff(it)
        }
    }
}

@Composable
private fun Line() = Box(Modifier.fillMaxWidth().height(1.dp).background(Zoes.colors.line))

@Composable
private fun Answer(text: String, fill: Color, ink: Color, modifier: Modifier, enabled: Boolean, busy: Boolean = false, onClick: () -> Unit) {
    Box(
        modifier.alpha(if (enabled || busy) 1f else 0.45f).fades(enabled, onClick = onClick).background(fill, CircleShape).heightIn(min = 50.dp).padding(horizontal = Space.s),
        contentAlignment = Alignment.Center,
    ) {
        if (busy) RingSpinner(16.dp, ink) else Text(text, style = Zoes.groupHeader, color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
