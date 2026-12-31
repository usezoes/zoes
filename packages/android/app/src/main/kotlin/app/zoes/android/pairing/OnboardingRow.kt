package app.zoes.android.pairing

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zoes.android.design.AgentTile
import app.zoes.android.design.Motion
import app.zoes.android.design.Radius
import app.zoes.android.design.Seal
import app.zoes.android.design.StatusMark
import app.zoes.android.design.Zoes
import app.zoes.android.design.agentInk
import app.zoes.android.design.floating
import app.zoes.android.design.loop
import app.zoes.android.design.reduceMotion
import app.zoes.android.design.rememberClock
import app.zoes.domain.Status

/** A session row as the art shows one. */
@Composable
fun OnboardingRow(provider: String, title: String, status: Status, modifier: Modifier = Modifier) {
    val colors = Zoes.colors
    val shape = RoundedCornerShape(16.dp)
    Row(
        modifier.floating(shape).background(colors.surface, shape).border(1.dp, colors.line, shape).heightIn(min = 60.dp).padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(contentAlignment = Alignment.Center) {
            AgentTile(provider, 30.dp)
            if (status == Status.WORKING) RunningRing(provider)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = Zoes.rowTitle, color = colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                Text("Ferry", fontSize = 13.sp, color = colors.text2)
                Text("·", fontSize = 13.sp, color = colors.text3)
                Crossfade(status, animationSpec = Motion.easeOut(220), label = "status") {
                    Text(label(it), fontSize = 13.sp, color = colors.text2, maxLines = 1)
                }
            }
        }
        if (status == Status.DONE) Seal(18.dp) else StatusMark(status)
    }
}

private fun label(status: Status) = when (status) {
    Status.NEEDS_YOU -> "Allow Bash?"
    Status.WORKING -> "Working"
    else -> "Done"
}

/** The running agent's tile: a faint frame, and a light going round it. */
@Composable
private fun RunningRing(provider: String) {
    val ink = agentInk(provider)
    val dim = if (Zoes.colors.dark) 0.28f else 0.22f
    val still = reduceMotion()
    val now by rememberClock(running = !still, fps = 30)
    Canvas(Modifier.requiredSize(38.dp)) {
        val corner = CornerRadius(Radius.agentTile(30.dp).toPx() + 4.dp.toPx())
        val stroke = Stroke(1.5.dp.toPx())
        drawRoundRect(ink.copy(alpha = dim), cornerRadius = corner, style = stroke)
        val turn = if (still) 0.3f else loop(now, 1400)
        // A sweep starts at 3 o'clock, so the stops turn with the clock.
        val stops = listOf(0f to Color.Transparent, 0.55f to Color.Transparent, 0.8f to ink, 1f to Color.Transparent)
        val at = stops.map { (stop, color) -> (stop + turn) to color }
        val wrapped = (at.map { (stop, color) -> (stop - 1) to color } + at).filter { it.first in 0f..1f }.sortedBy { it.first }
        drawRoundRect(Brush.sweepGradient(*wrapped.toTypedArray()), cornerRadius = corner, style = stroke)
    }
}
