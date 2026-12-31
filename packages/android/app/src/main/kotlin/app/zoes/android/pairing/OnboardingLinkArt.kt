package app.zoes.android.pairing

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zoes.android.R
import app.zoes.android.design.Motion
import app.zoes.android.design.ZIcon
import app.zoes.android.design.Zoes
import app.zoes.android.design.floating
import app.zoes.android.design.reduceMotion

private val Draw = CubicBezierEasing(0.4f, 0f, 0.2f, 1f)

@Composable
fun OnboardingLinkArt(live: Boolean) {
    val still = reduceMotion()
    val drawn = remember { Animatable(0f) }
    LaunchedEffect(live) {
        if (!live) return@LaunchedEffect drawn.snapTo(0f)
        drawn.animateTo(1f, if (still) tween(200, 200, Motion.EaseOut) else tween(600, 350, Draw))
    }
    Row(Modifier.size(ArtWidth, ArtHeight).padding(start = 36.dp, end = 36.dp, top = 196.dp)) {
        Device(R.drawable.ic_phone, "Phone", Modifier.arrives(live, Arrival.pop, delayMs = 50))
        Box(Modifier.weight(1f).padding(horizontal = 10.dp), contentAlignment = Alignment.TopCenter) {
            val dots = Zoes.colors.text.copy(alpha = 0.45f)
            Canvas(Modifier.padding(top = 40.dp).fillMaxWidth().height(4.dp)) {
                clipRect(right = size.width * drawn.value) {
                    drawLine(
                        dots, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), 2.dp.toPx(), StrokeCap.Round,
                        PathEffect.dashPathEffect(floatArrayOf(0.1f, 6.dp.toPx())),
                    )
                }
            }
            Box(
                Modifier.padding(top = 24.dp).arrives(live, Arrival.pop, delayMs = 950).size(36.dp).floating(CircleShape)
                    .background(Zoes.colors.surface, CircleShape).border(1.dp, Zoes.colors.line, CircleShape),
                contentAlignment = Alignment.Center,
            ) { ZIcon(R.drawable.ic_lock, size = 16.dp) }
            Text(
                "Tailscale", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = Zoes.colors.text3,
                modifier = Modifier.padding(top = 70.dp).arrives(live, Arrival.pop, delayMs = 1050),
            )
        }
        Device(R.drawable.ic_laptop, "Machine", Modifier.arrives(live, Arrival.pop, delayMs = 170))
    }
}

@Composable
private fun Device(@DrawableRes icon: Int, name: String, modifier: Modifier) {
    val colors = Zoes.colors
    val shape = RoundedCornerShape(24.dp)
    Column(modifier, Arrangement.spacedBy(10.dp), Alignment.CenterHorizontally) {
        Box(
            Modifier.size(84.dp).floating(shape).background(colors.surface, shape).border(1.dp, colors.line, shape),
            contentAlignment = Alignment.Center,
        ) { ZIcon(icon, size = 34.dp) }
        Text(name, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = colors.text2)
    }
}
