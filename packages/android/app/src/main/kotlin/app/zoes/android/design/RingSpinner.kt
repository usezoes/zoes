package app.zoes.android.design

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** An arc going round a ring once a second, for one thing on its way. */
@Composable
fun RingSpinner(size: Dp = 12.dp, tint: Color = Zoes.colors.accent, modifier: Modifier = Modifier) {
    val still = reduceMotion()
    val now by rememberClock(running = !still)
    val track = Zoes.colors.line2
    Canvas(modifier.size(size)) {
        val width = 1.5.dp.toPx()
        val inset = Offset(width / 2, width / 2)
        val arc = Size(this.size.width - width, this.size.height - width)
        drawArc(track, 0f, 360f, useCenter = false, topLeft = inset, size = arc, style = Stroke(width))
        val turn = if (still) 0f else loop(now, 1000)
        drawArc(tint, turn * 360, 108f, useCenter = false, topLeft = inset, size = arc, style = Stroke(width, cap = StrokeCap.Round))
    }
}
