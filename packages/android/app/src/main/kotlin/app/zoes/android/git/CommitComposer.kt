package app.zoes.android.git

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.zoes.android.design.MenuItem
import app.zoes.android.design.MenuSection
import app.zoes.android.design.Motion
import app.zoes.android.design.Radius
import app.zoes.android.design.ZMenu
import app.zoes.android.design.Zoes
import app.zoes.android.design.floating
import app.zoes.android.design.glass
import app.zoes.android.design.reduceMotion
import app.zoes.android.design.rememberHaptics
import app.zoes.diff.CommitKind
import app.zoes.diff.CommitStep
import app.zoes.diff.commitCount
import app.zoes.diff.commitStep
import app.zoes.stores.GitStore
import app.zoes.stores.TreeChanges
import app.zoes.wire.GitTotals

private val OPEN = CubicBezierEasing(0.23f, 1f, 0.32f, 1f)

/** The message and Commit; holding Commit offers amending and pushing with it. */
@Composable
fun CommitComposer(git: GitStore, tree: String, changes: TreeChanges, enabled: Boolean, modifier: Modifier = Modifier) {
    val colors = Zoes.colors
    val haptics = rememberHaptics()
    val focusManager = LocalFocusManager.current
    val focus = remember { FocusRequester() }
    val message = rememberTextFieldState()
    var amend by rememberSaveable { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    var focused by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var sent by rememberSaveable { mutableStateOf("") }
    var seen by rememberSaveable { mutableIntStateOf(changes.committed) }
    // The message goes once its commit lands, so a failed push leaves Push N as the retry, not a second commit. What was typed since stays.
    LaunchedEffect(changes.committed) {
        if (changes.committed > seen) {
            if (message.text.toString() == sent) message.clearText()
            amend = false
        }
        seen = changes.committed
    }

    val totals = changes.head?.totals ?: GitTotals(0, 0, 0, 0)
    val busy = changes.busy
    val count = if (busy == null && !amend) commitCount(totals, changes.commitAll) else 0
    val ready = amend || busy != null || totals.files > 0 && message.text.isNotBlank()

    fun commit(kind: CommitKind) {
        when (val step = commitStep(totals, kind, message.text.toString(), busy != null, changes.commitAll)) {
            CommitStep.Skip -> Unit
            CommitStep.AskMessage -> focus.requestFocus()
            CommitStep.StageFirst -> note = "Stage the changes to commit first"
            is CommitStep.Run -> {
                note = null
                focusManager.clearFocus()
                haptics.tap()
                val text = message.text.toString()
                sent = text
                git.launch { if (commit(tree, text, kind, step.all)) haptics.success() else haptics.warning() }
            }
        }
    }

    Column(modifier) {
        note?.let { Text(it, style = Zoes.meta, color = colors.amber, modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 16.dp)) }
        FloatingBar {
            val shape = RoundedCornerShape(Radius.composer)
            var buttonWidth by remember { mutableIntStateOf(0) }
            Box(
                Modifier.weight(1f).floating(shape).glass(shape)
                    .animateContentSize(if (reduceMotion()) snap() else tween(240, easing = OPEN)),
            ) {
                val end = if (focused) 18.dp else with(LocalDensity.current) { buttonWidth.toDp() } + 12.dp
                Box(
                    Modifier.fillMaxWidth().padding(start = 18.dp, end = end, top = if (focused) 16.dp else 0.dp, bottom = if (focused) 60.dp else 0.dp)
                        .heightIn(min = if (focused) 0.dp else 52.dp).alpha(if (enabled) 1f else 0.4f),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    val hint = if (amend) "Message (empty keeps the last)" else "Commit message"
                    if (message.text.isEmpty()) Text(hint, style = Zoes.body, color = colors.text3, maxLines = 1)
                    BasicTextField(
                        message,
                        Modifier.fillMaxWidth().focusRequester(focus).onFocusChanged { focused = it.isFocused }.semantics { contentDescription = hint },
                        enabled = enabled, textStyle = Zoes.body.copy(color = colors.text), cursorBrush = SolidColor(colors.accent),
                        lineLimits = if (focused) TextFieldLineLimits.MultiLine(2, 6) else TextFieldLineLimits.MultiLine(1, 1),
                    )
                }
                Box(Modifier.align(Alignment.BottomEnd).onSizeChanged { buttonWidth = it.width }.padding(6.dp)) {
                    val fill by animateColorAsState(if (ready) colors.text else colors.fill, Motion.easeOut(160), label = "fill")
                    val ink = if (ready) colors.textInverse else colors.text2
                    val style = Zoes.groupHeader.copy(fontFeatureSettings = "tnum")
                    Row(
                        Modifier.alpha(if (enabled) 1f else 0.4f).background(fill, CircleShape)
                            .combinedClickable(enabled, role = Role.Button, onLongClickLabel = "More commit options", onLongClick = { menu = true }) {
                                commit(if (amend) CommitKind.AMEND else CommitKind.COMMIT)
                            }
                            .height(40.dp).padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(busy ?: if (amend) "Amend" else "Commit", style = style, color = ink, maxLines = 1)
                        if (count > 0) Text("$count", style = style, color = ink.copy(alpha = 0.6f), maxLines = 1)
                    }
                    ZMenu(
                        menu, { menu = false },
                        listOf(
                            MenuSection(
                                listOf(
                                    MenuItem("Amend Last Commit", checked = amend, enabled = busy == null) { amend = !amend },
                                    MenuItem("Commit & Push", enabled = busy == null) { commit(CommitKind.PUSH) },
                                ),
                            ),
                        ),
                    )
                }
            }
        }
    }
}
