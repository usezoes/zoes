package app.zoes.android.design

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.floor

private const val PERIOD_MS = 800L
private const val DIM = 0.1f
private val DIAGONALS = listOf(Color(0xFF8FB8FF), Color(0xFFA9AAFA), Color(0xFFC39CF5), Color(0xFFE19DB7), Color(0xFFFF9F7A))

/** The working indicator: a 3×3 grid of dots, a pulse of light sweeping over them from the top left. */
@Composable
fun GradientSpinner(size: Dp = 14.dp, modifier: Modifier = Modifier) {
    val still = reduceMotion()
    val now by rememberClock(running = !still)
    Canvas(modifier.size(size)) {
        val t = if (still) 0f else loop(now, PERIOD_MS)
        grid { row, col -> DIAGONALS[row + col].copy(alpha = pulse(t - (row + col) / 8f)) }
    }
}

/** Which dots of a `DotMatrix` are lit, one bit each from the top left, row by row. */
object Dots {
    const val FULL = 0b111_111_111
    const val CROSS = 0b101_010_101
}

/** The spinner's grid at rest: `lit` dots in `color`, the rest dim. */
@Composable
fun DotMatrix(lit: Int, color: Color, size: Dp, modifier: Modifier = Modifier) {
    Canvas(modifier.size(size)) {
        grid { row, col -> color.copy(alpha = if (lit shr (8 - row * 3 - col) and 1 == 1) 1f else DIM) }
    }
}

/** Full at the start, down to dim by 45%, resting, back to full over the last 8%. */
private fun pulse(at: Float): Float {
    val t = at - floor(at)
    return when {
        t < 0.45f -> 1 + (DIM - 1) * t / 0.45f
        t < 0.92f -> DIM
        else -> DIM + (1 - DIM) * (t - 0.92f) / 0.08f
    }
}

private inline fun DrawScope.grid(color: (row: Int, col: Int) -> Color) {
    val dot = size.width / 4
    for (row in 0..2) for (col in 0..2) {
        drawCircle(color(row, col), dot / 2, Offset(col * dot * 1.5f + dot / 2, row * dot * 1.5f + dot / 2))
    }
}
