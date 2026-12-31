package app.zoes.android.chat.asks

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.zoes.android.R
import app.zoes.android.design.ActionButton
import app.zoes.android.design.ActionKind
import app.zoes.android.design.CircleButton
import app.zoes.android.design.Motion
import app.zoes.android.design.RingSpinner
import app.zoes.android.design.Space
import app.zoes.android.design.Zoes
import app.zoes.android.design.reduceMotion
import app.zoes.android.design.rememberHaptics
import app.zoes.android.markdown.Markdown
import app.zoes.android.markdown.MarkdownStyle
import app.zoes.chat.Wizard
import app.zoes.chat.titleAndBody
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop

/**
 * The agent's questions, a page each: a single pick moves on after a beat, typed words win over picks, and the last page
 * sends every answer. Closing it keeps the answers so far.
 */
@Composable
fun QuestionSheet(wizard: Wizard, onChange: (Wizard) -> Unit, ask: Ask, onSkip: () -> Unit, onSend: (Wizard) -> Unit, onClosed: () -> Unit) {
    val colors = Zoes.colors
    val haptics = rememberHaptics()
    val focus = LocalFocusManager.current
    val latest by rememberUpdatedState(wizard)
    // The wizard as a single pick left it, until it moves on; anything else done meanwhile calls that off.
    var advancing by remember { mutableStateOf<Wizard?>(null) }
    fun turn(to: Wizard) {
        focus.clearFocus()
        onChange(to)
    }
    LaunchedEffect(advancing) {
        val picked = advancing ?: return@LaunchedEffect
        delay(Wizard.ADVANCE_MS)
        if (latest == picked) turn(picked.next())
        advancing = null
    }
    FittedSheet(
        onClosed, ask.gone,
        header = { close ->
            Box(Modifier.fillMaxWidth()) {
                Text(
                    if (wizard.questions.size > 1) "Question ${wizard.page + 1} of ${wizard.questions.size}" else "Question", style = Zoes.groupHeader,
                    color = colors.text2, modifier = Modifier.align(Alignment.Center),
                )
                if (wizard.page > 0) CircleButton(R.drawable.ic_back, "Previous question", { turn(wizard.back()) }, Modifier.align(Alignment.CenterStart))
                CircleButton(R.drawable.ic_x, "Close", close, Modifier.align(Alignment.CenterEnd))
            }
        },
        footer = {
            if (ask.answerable) Column(verticalArrangement = Arrangement.spacedBy(Space.s)) {
                val warning = if (ask.online) ask.notice else "Reconnect to ${ask.machine} to send answers or skip."
                if (warning != null) Text(warning, style = Zoes.meta, color = colors.amber)
                Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                    ActionButton("Skip & stop", {
                        haptics.warning()
                        onSkip()
                    }, Modifier.weight(1f), ActionKind.Secondary, capsule = true, enabled = ask.online && !ask.sent)
                    Box(Modifier.weight(1.35f), contentAlignment = Alignment.Center) {
                        ActionButton(if (ask.sent) "" else wizard.primary, {
                            if (wizard.last) {
                                haptics.success()
                                focus.clearFocus()
                                onSend(wizard)
                            } else {
                                haptics.tap()
                                turn(wizard.next())
                            }
                        }, Modifier.fillMaxWidth(), capsule = true, enabled = wizard.canAdvance && !ask.sent && (ask.online || !wizard.last))
                        if (ask.sent) RingSpinner(16.dp, colors.textInverse)
                    }
                }
            }
        },
    ) {
        val still = reduceMotion()
        val step = with(LocalDensity.current) { 14.dp.roundToPx() }
        AnimatedContent(
            wizard,
            transitionSpec = {
                val from = if (targetState.forward) step else -step
                (if (still) fadeIn(Motion.easeOut(180)) else fadeIn(Motion.easeOut(180)) + slideInHorizontally(Motion.easeOut(180)) { from }) togetherWith
                    ExitTransition.None using SizeTransform(clip = false) { _, _ -> Motion.easeOut(180) }
            },
            contentKey = { it.page },
            label = "page",
        ) { shown ->
            // The page leaving goes at once, as the one coming in stands where it stood.
            if (shown.page == wizard.page) {
                Page(
                    shown, ask, enabled = ask.answerable && !ask.sent,
                    onPick = {
                        haptics.tap()
                        val next = shown.select(it)
                        onChange(next)
                        advancing = next.takeIf { it.advances }
                    },
                    onType = { onChange(shown.type(it)) },
                )
            }
        }
    }
}

@Composable
private fun Page(wizard: Wizard, ask: Ask, enabled: Boolean, onPick: (Int) -> Unit, onType: (String) -> Unit) {
    val colors = Zoes.colors
    val question = wizard.question
    val (title, body) = titleAndBody(question.question)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(9.dp)) {
        Text(title, style = Zoes.title.copy(fontWeight = FontWeight.Bold), color = colors.text, modifier = Modifier.semantics { heading() })
        if (body != null) {
            Markdown(body, Modifier.fillMaxWidth(), MarkdownStyle.Compact)
        }
        Text(
            if (!ask.answerable) "Answer it on ${ask.machine}." else if (question.multi) "Select one or more" else "Choose one option",
            style = Zoes.subheadline, color = colors.text2, modifier = Modifier.padding(bottom = Space.xs),
        )
        question.options.forEachIndexed { i, option -> OptionCard(option, question.multi, picked = wizard.shows(i), enabled) { onPick(i) } }
        OtherField(wizard.typed[wizard.page], wizard.placeholder, enabled, onType)
    }
}

/** The words typed on one page. A pick clears them, so they are kept in step both ways. */
@Composable
private fun OtherField(text: String, hint: String, enabled: Boolean, onType: (String) -> Unit) {
    val state = rememberTextFieldState(text)
    val type by rememberUpdatedState(onType)
    LaunchedEffect(state) { snapshotFlow { state.text.toString() }.drop(1).collect { type(it) } }
    LaunchedEffect(text.isEmpty()) { if (text.isEmpty()) state.clearText() }
    AskField(state, hint, radius = 22.dp, lines = 4, enabled = enabled, icon = R.drawable.ic_pencil)
}
