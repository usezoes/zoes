package app.zoes.android.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.zoes.android.R
import app.zoes.android.design.RingSpinner
import app.zoes.android.design.Space
import app.zoes.android.design.ZIcon
import app.zoes.android.design.Zoes
import app.zoes.android.design.pressable
import app.zoes.android.design.rememberHaptics
import app.zoes.android.design.shimmer
import app.zoes.chat.RowContent

/** The capsule under a reply that opens what the agent did in it. */
@Composable
private fun DetailsPill(onOpen: () -> Unit, enabled: Boolean, hint: String, modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    val colors = Zoes.colors
    val haptics = rememberHaptics()
    Row(
        modifier.semantics { onClick(hint, null) }.pressable(enabled) {
            haptics.tap()
            onOpen()
        }.padding(vertical = 5.dp).background(colors.fill, CircleShape).heightIn(min = 34.dp).padding(horizontal = Space.m),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        content()
        ZIcon(R.drawable.ic_chevron_right, tint = colors.text3, size = 12.dp)
    }
}

@Composable
internal fun ViewDetails(onOpen: () -> Unit, modifier: Modifier = Modifier) {
    DetailsPill(onOpen, enabled = true, hint = "Show this turn's activity", modifier) {
        ZIcon(R.drawable.ic_layers, tint = Zoes.colors.text2, size = 14.dp)
        Text("View details", style = ChatFont.fold, color = Zoes.colors.text2, maxLines = 1)
    }
}

/** What the agent is doing, under the reply it works on, with its time ticking. */
@Composable
internal fun WorkingRow(working: RowContent.Working, onOpen: () -> Unit) {
    DetailsPill(onOpen, enabled = working.details != null, hint = "Show the activity so far") {
        RingSpinner(13.dp, Zoes.colors.text2)
        Ticking { now ->
            Text(
                working.label(now), Modifier.weight(1f, fill = false).shimmer(), style = ChatFont.fold.copy(fontFeatureSettings = "tnum"), color = Zoes.colors.text2,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
