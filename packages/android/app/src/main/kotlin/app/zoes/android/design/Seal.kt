package app.zoes.android.design

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** The scalloped green check of something done. */
@Composable
fun Seal(size: Dp = 16.dp, modifier: Modifier = Modifier) {
    val fill = Zoes.colors.success
    Canvas(modifier.size(size)) {
        scale(this.size.width / 16, pivot = Offset.Zero) {
            drawPath(scallop, fill)
            drawPath(check, Color.White, style = Stroke(2f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

private val scallop = Path().apply {
    for (k in 0 until 120) {
        val phi = 2 * PI * k / 120
        val r = 7.15 + 0.45 * cos(10 * phi)
        val x = (8 + r * sin(phi)).toFloat()
        val y = (8 - r * cos(phi)).toFloat()
        if (k == 0) moveTo(x, y) else lineTo(x, y)
    }
    close()
}

private val check = Path().apply {
    moveTo(5f, 8.3f)
    lineTo(7.1f, 10.4f)
    lineTo(11.1f, 5.9f)
}
