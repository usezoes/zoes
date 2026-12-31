package app.zoes.android.pairing

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zoes.android.design.Zoes
import app.zoes.android.design.floating
import app.zoes.domain.Status

@Composable
fun OnboardingNeedsYouArt(live: Boolean) {
    Box(Modifier.size(ArtWidth, ArtHeight)) {
        Banner(Modifier.offset(14.dp, 44.dp).width(ArtWidth - 28.dp).arrives(live, Arrival.drop, delayMs = 950))
        Column(Modifier.offset(24.dp, 164.dp).width(ArtWidth - 48.dp), Arrangement.spacedBy(10.dp)) {
            OnboardingRow("claude", "Wallet connect retry loop", Status.NEEDS_YOU, Modifier.arrives(live, Arrival.up, delayMs = 150))
            OnboardingRow("cursor", "Apple Pay sheet", Status.WORKING, Modifier.arrives(live, Arrival.up, delayMs = 270))
            OnboardingRow("codex", "Tests for backoff", Status.DONE, Modifier.arrives(live, Arrival.up, delayMs = 390))
        }
    }
}

@Composable
private fun Banner(modifier: Modifier) {
    val colors = Zoes.colors
    val shape = RoundedCornerShape(22.dp)
    Row(
        modifier.floating(shape).background(colors.surface, shape).border(1.dp, colors.line, shape)
            .padding(start = 11.dp, top = 11.dp, bottom = 11.dp, end = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        NotificationIcon(36.dp)
        Column(Modifier.weight(1f)) {
            Row {
                Text("Allow Bash?", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = colors.text, modifier = Modifier.weight(1f))
                Text("now", fontSize = 12.sp, color = colors.text2)
            }
            Text("Claude Code · Wallet connect retry loop", fontSize = 13.5.sp, color = colors.text2, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
