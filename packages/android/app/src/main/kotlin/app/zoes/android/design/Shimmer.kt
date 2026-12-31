package app.zoes.android.design

import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer

/** A band of light crossing what it is on. */
fun Modifier.shimmer(active: Boolean = true, band: Color = Color.White.copy(alpha = 0.9f)): Modifier = composed {
    if (!active || reduceMotion()) return@composed this
    val now by rememberClock()
    graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
        drawContent()
        val at = -0.2f + 1.4f * loop(now, 1600)
        drawRect(
            Brush.horizontalGradient(listOf(Color.Transparent, band, Color.Transparent), startX = (at - 0.2f) * size.width, endX = (at + 0.2f) * size.width),
            blendMode = BlendMode.SrcAtop,
        )
    }
}
