package app.zoes.android.design

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.zoes.android.R
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos

enum class Mood { WAITING, STUCK, HAPPY }

@Composable
fun Mascot(mood: Mood = Mood.WAITING, size: Dp = 96.dp, modifier: Modifier = Modifier) {
    val still = reduceMotion() || mood != Mood.WAITING
    val now by rememberClock(running = !still)
    val dark = Zoes.colors.dark
    val base = painterResource(R.drawable.mascot_base)
    val middle = painterResource(R.drawable.mascot_middle)
    val head = painterResource(R.drawable.mascot_head)
    val stars = painterResource(R.drawable.mascot_stars)
    val eyes = painterResource(
        when (mood) {
            Mood.WAITING -> R.drawable.mascot_eyes
            Mood.STUCK -> R.drawable.mascot_oops
            Mood.HAPPY -> R.drawable.mascot_happy
        },
    )
    Canvas(modifier.size(size, size * 1.1f)) {
        val look = if (still) Look.of(mood) else Look.waiting(loop(now, BEAT_MS))
        glow(dark)
        translate(top = (this.size.height - this.size.width) / 2) {
            scale(this.size.width / 256f, pivot = Offset.Zero) {
                sheet(base, x = 1.5f * look.flutter, y = 7 * look.flutter)
                sheet(middle, x = -2 * look.flutter, y = 4 * look.flutter)
                sheet(head)
                // Close the eyes around y = 118 on the 256-unit artboard.
                sheet(eyes, x = 10 * look.glance, y = (1 - look.lid) * 118 + 2 * look.glance, height = 256 * look.lid)
                sheet(stars, alpha = look.sparkle)
            }
        }
    }
}

private fun DrawScope.sheet(painter: Painter, x: Float = 0f, y: Float = 0f, height: Float = 256f, alpha: Float = 1f) {
    translate(x, y) { with(painter) { draw(Size(256f, height), alpha) } }
}

private data class Look(val glance: Float = 0f, val flutter: Float = 0f, val lid: Float = 1f, val sparkle: Float = 0.75f) {
    companion object {
        fun of(mood: Mood) = when (mood) {
            Mood.WAITING -> Look()
            Mood.STUCK -> Look(sparkle = 0f)
            Mood.HAPPY -> Look(sparkle = 1f)
        }

        fun waiting(t: Float): Look {
            fun ease(u: Float) = 0.5f - 0.5f * cos(PI * u.coerceIn(0f, 1f)).toFloat()
            return Look(
                glance = ease((t - 0.32f) / 0.06f) - ease((t - 0.88f) / 0.06f),
                flutter = ease((t - 0.36f) / 0.07f) - ease((t - 0.54f) / 0.07f),
                lid = 0.1f + 0.9f * (abs(t - 0.82f) / 0.02f).coerceAtMost(1f),
                sparkle = 0.65f + 0.35f * (1 - ease(abs(t - 0.11f) / 0.11f)),
            )
        }
    }
}

private const val BEAT_MS = 4260L
private val Glow = Color(0xFF7A68BF)
private val DARK_GLOW = arrayOf(0f to 0.62f, 0.3f to 0.5f, 0.48f to 0.32f, 0.64f to 0.16f, 0.78f to 0.06f, 0.9f to 0.015f, 1f to 0f)
    .map { (at, alpha) -> at to Glow.copy(alpha = alpha) }.toTypedArray()

private fun DrawScope.glow(dark: Boolean) {
    val k = size.width / 200f
    val centre = Offset(size.width / 2 + if (dark) 2 * k else 0f, size.height / 2 + (if (dark) 38 else 40) * k)
    val radius = (if (dark) 125 else 81) * k
    val brush = if (dark) Brush.radialGradient(*DARK_GLOW, center = centre, radius = radius)
    else Brush.radialGradient(listOf(Glow.copy(alpha = 0.4f), Color.Transparent), centre, radius)
    drawCircle(brush, radius, centre)
}
