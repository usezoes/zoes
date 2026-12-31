package app.zoes.android.pairing

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zoes.android.design.Mascot
import app.zoes.android.design.Mood
import app.zoes.android.design.ZIcon
import app.zoes.android.design.Zoes
import app.zoes.android.design.agentIcon
import app.zoes.android.design.agentInk
import app.zoes.android.design.floating

/** A chip of an agent: where it rests, what it flies in from, and how it drifts once there. */
private class Chip(
    val provider: String,
    val name: String,
    val x: Int,
    val y: Int,
    val fromX: Int,
    val fromY: Int,
    val driftX: Int,
    val driftY: Int,
    val periodMs: Int,
)

private val chips = listOf(
    Chip("claude", "Claude Code", 22, 62, -260, 0, 3, -4, 6200),
    Chip("codex", "Codex", 264, 50, 260, 0, -3, -3, 5600),
    Chip("cursor", "Cursor", 10, 166, -260, 0, 4, 3, 6800),
    Chip("grok", "Grok", 298, 154, 260, 0, -4, 4, 5900),
    Chip("opencode", "OpenCode", 26, 270, -260, 0, 3, 4, 6500),
    Chip("pi", "Pi", 314, 262, 260, 0, -3, -4, 5400),
    Chip("hermes", "Hermes", 72, 356, 0, 320, 4, -3, 6900),
    Chip("antigravity", "Antigravity", 202, 364, 0, 320, -4, -3, 6100),
)

@Composable
fun OnboardingAgentsArt(live: Boolean) {
    Box(Modifier.size(ArtWidth, ArtHeight)) {
        Box(Modifier.offset((ArtWidth - 128.dp) / 2, 116.dp).drifts(0.dp, (-6).dp, 3600).size(128.dp), contentAlignment = Alignment.Center) {
            Mascot(Mood.WAITING, 128.dp, Modifier.wrapContentSize(unbounded = true))
        }
        chips.forEachIndexed { i, chip ->
            Box(
                Modifier.offset(chip.x.dp, chip.y.dp).wrapContentSize(Alignment.TopStart, unbounded = true)
                    .arrives(live, Arrival.fly(chip.fromX.dp, chip.fromY.dp), delayMs = 200 + i * 120, calmMs = i * 40)
                    .drifts(chip.driftX.dp, chip.driftY.dp, chip.periodMs),
            ) { Pill(chip) }
        }
    }
}

@Composable
private fun Pill(chip: Chip) {
    val colors = Zoes.colors
    Row(
        Modifier.floating(CircleShape).background(colors.surface, CircleShape).border(1.dp, colors.line, CircleShape).height(34.dp)
            .padding(start = 9.dp, end = 13.dp),
        horizontalArrangement = Arrangement.spacedBy(7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ZIcon(agentIcon(chip.provider), tint = agentInk(chip.provider), size = 18.dp)
        Text(chip.name, fontSize = 13.5.sp, fontWeight = FontWeight.Medium, color = colors.text, maxLines = 1, softWrap = false)
    }
}
