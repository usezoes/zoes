package app.zoes.android.pairing

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import app.zoes.android.design.reduceMotion
import kotlin.math.PI
import kotlin.math.sin

private val Line = Color(0xFF9A91FA)

/** The period of iOS's `sin(t * 2.2)`. */
private const val SWEEP_MS = 2856

/** Sweeps up and down the viewfinder, a glow with it. */
@Composable
fun ScanLine(modifier: Modifier = Modifier) {
    val still = reduceMotion()
    val phase by rememberInfiniteTransition("scan").animateFloat(0f, (2 * PI).toFloat(), infiniteRepeatable(tween(SWEEP_MS, easing = LinearEasing)), label = "scan")
    Canvas(modifier.fillMaxSize()) {
        val y = size.height * if (still) 0.52f else 0.5f + 0.34f * sin(phase)
        val inset = 24.dp.toPx()
        val width = size.width - 2 * inset
        val glow = 10.dp.toPx()
        drawRect(
            Brush.verticalGradient(listOf(Color.Transparent, Line.copy(alpha = 0.22f), Color.Transparent), y - glow, y + glow),
            Offset(inset, y - glow), Size(width, 2 * glow),
        )
        drawRoundRect(Line, Offset(inset, y - 1.dp.toPx()), Size(width, 2.dp.toPx()), CornerRadius(1.dp.toPx()))
    }
}
