package app.zoes.android.github

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.zoes.android.design.Detent
import app.zoes.android.design.Sheet
import app.zoes.android.design.SheetHeader
import app.zoes.android.design.TextInput
import app.zoes.android.design.Zoes
import app.zoes.android.design.card
import app.zoes.android.design.rememberHaptics
import app.zoes.stores.FixPrompt
import app.zoes.stores.ThreadGroups
import app.zoes.wire.ReviewThread

/** A reply to one thread. Closed without sending, what was typed is handed to `keep`. */
@Composable
fun ReplySheet(thread: ReviewThread, draft: String, footer: String, online: Boolean, keep: (String) -> Unit, send: (String) -> Unit, onDismiss: () -> Unit) {
    val colors = Zoes.colors
    val text = rememberTextFieldState(draft)
    var sent by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val haptics = rememberHaptics()
    DisposableEffect(Unit) {
        onDispose { if (!sent) keep(text.text.toString().takeIf { it.isNotBlank() }.orEmpty()) }
    }
    Sheet(onDismiss, Detent.Large, grabber = false) { close ->
        SheetHeader("Reply", close, action = "Send", actionEnabled = text.text.isNotBlank() && online, onAction = {
            haptics.tap()
            sent = true
            send(text.text.toString())
            close()
        })
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().imePadding().padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(FixPrompt.place(thread), style = Zoes.branch, color = colors.text2, maxLines = 1, softWrap = false, overflow = TextOverflow.StartEllipsis)
            TextInput(
                text, ThreadGroups.replyPrompt(thread), "Reply",
                Modifier.fillMaxWidth().card().heightIn(min = 124.dp, max = 270.dp).padding(12.dp).focusRequester(focus),
            )
            Text(footer, style = Zoes.meta, color = colors.text2, modifier = Modifier.padding(horizontal = 4.dp))
        }
        LaunchedEffect(Unit) { focus.requestFocus() }
    }
}
