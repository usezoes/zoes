package app.zoes.android.chat

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.zoes.android.design.Dot
import app.zoes.android.design.Motion
import app.zoes.android.design.Space
import app.zoes.android.design.Zoes
import app.zoes.android.design.reduceMotion
import app.zoes.android.design.rememberHaptics
import app.zoes.chat.Bubble
import app.zoes.chat.PendingSend

/** A send the transcript doesn't show yet: dimmed while on its way, with a retry once it failed, and when the agent reads it. */
@Composable
internal fun PendingBubble(send: PendingSend, waiting: String?, onRetry: () -> Unit, onDiscard: () -> Unit) {
    val colors = Zoes.colors
    val haptics = rememberHaptics()
    val still = reduceMotion()
    val risen = remember { Animatable(0f) }
    LaunchedEffect(Unit) { risen.animateTo(1f, Motion.easeOut(if (still) 150 else 240)) }
    Column(
        Modifier.fillMaxWidth().graphicsLayer {
            alpha = risen.value
            translationY = if (still) 0f else 12.dp.toPx() * (1 - risen.value)
        },
        Arrangement.spacedBy(Space.xs), Alignment.End,
    ) {
        BubbleBody(send.text, emptyList(), Modifier.alpha(0.65f))
        if (send.failed) {
            Row(horizontalArrangement = Arrangement.spacedBy(Space.m)) {
                Text(Bubble.NOT_DELIVERED, Modifier.clickable(role = Role.Button, interactionSource = null, indication = null) {
                    haptics.warning()
                    onRetry()
                }, style = ChatFont.caption, color = colors.red)
                Text("Discard", Modifier.clickable(role = Role.Button, interactionSource = null, indication = null, onClick = onDiscard), style = ChatFont.caption, color = colors.text2)
            }
        }
        if (waiting != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(Space.xs), verticalAlignment = Alignment.CenterVertically) {
                Dot(colors.accent, 5.dp)
                Text(waiting, style = ChatFont.caption, color = colors.text2)
            }
        }
    }
}
