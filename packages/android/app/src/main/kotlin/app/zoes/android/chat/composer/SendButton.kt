package app.zoes.android.chat.composer

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.zoes.android.R
import app.zoes.android.design.HitTarget
import app.zoes.android.design.MenuItem
import app.zoes.android.design.MenuSection
import app.zoes.android.design.RingSpinner
import app.zoes.android.design.ZIcon
import app.zoes.android.design.ZMenu
import app.zoes.android.design.Zoes
import app.zoes.android.design.fades
import app.zoes.android.design.rememberHaptics
import app.zoes.chat.Action

/** The composer's one action. With `onQueue` a send could also wait for the turn to end, which adds the choice beside it. `armed` is one waiting on images. */
@Composable
fun SendButton(action: Action, empty: Boolean, enabled: Boolean, armed: Boolean, onQueue: (() -> Unit)?, onPress: () -> Unit) {
    val colors = Zoes.colors
    val haptics = rememberHaptics()
    val choice = onQueue.takeIf { !armed }
    val presses = enabled && (armed || (action != Action.STOPPING && !(action == Action.SEND && empty)))
    Row(
        Modifier.padding(horizontal = 6.dp).alpha(if (enabled) 1f else 0.35f)
            .then(if (choice != null) Modifier.background(colors.text, CircleShape).padding(end = 6.dp) else Modifier),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.height(32.dp).semantics { contentDescription = if (armed) "Cancel send" else action.label }.fades(presses) {
                if (action == Action.STOP) haptics.warning() else haptics.tap()
                onPress()
            },
            contentAlignment = Alignment.Center,
        ) {
            when {
                armed -> Disc(colors.text) {
                    RingSpinner(24.dp, colors.textInverse)
                    ZIcon(R.drawable.ic_arrow_up, tint = colors.textInverse, size = 14.dp)
                }
                action == Action.SEND || action == Action.STEER -> Disc(if (empty) colors.fill else colors.text) {
                    ZIcon(R.drawable.ic_arrow_up, tint = if (empty) colors.text3 else colors.textInverse, size = 18.dp)
                }
                action == Action.QUEUE -> Text(
                    action.label, style = Zoes.meta.copy(fontWeight = FontWeight.SemiBold), color = colors.textInverse,
                    modifier = Modifier.background(colors.text, CircleShape).padding(horizontal = 12.dp, vertical = 7.dp),
                )
                else -> Disc(colors.text, Modifier.alpha(if (action == Action.STOPPING) 0.5f else 1f)) { Square(colors.textInverse) }
            }
        }
        if (choice != null) {
            var open by remember { mutableStateOf(false) }
            Box(
                Modifier.size(width = 18.dp, height = 32.dp).semantics { contentDescription = "Steer or queue" }.fades(enabled) { open = !open },
                contentAlignment = Alignment.Center,
            ) {
                ZIcon(R.drawable.ic_chevron_down, tint = colors.textInverse, size = 12.dp)
                ZMenu(
                    open, { open = false },
                    listOf(
                        MenuSection(
                            listOf(
                                MenuItem("Steer", R.drawable.ic_arrow_up, hint = "Send into this turn", onClick = onPress),
                                MenuItem("Queue", R.drawable.ic_queue, hint = "Queue for after this turn", onClick = choice),
                            ),
                        ),
                    ),
                )
            }
        }
    }
}

/** Stop beside Steer, while a draft has the button. */
@Composable
fun GhostStop(enabled: Boolean, onStop: () -> Unit) {
    val haptics = rememberHaptics()
    Box(
        Modifier.size(width = 36.dp, height = HitTarget).alpha(if (enabled) 1f else 0.35f).semantics { contentDescription = "Stop" }.fades(enabled) {
            haptics.warning()
            onStop()
        },
        contentAlignment = Alignment.Center,
    ) { Square(Zoes.colors.text) }
}

@Composable
private fun Disc(fill: Color, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(modifier.width(32.dp).height(32.dp).background(fill, CircleShape), contentAlignment = Alignment.Center) { content() }
}

@Composable
private fun Square(color: Color) = Box(Modifier.size(10.dp).background(color, RoundedCornerShape(2.dp)))
