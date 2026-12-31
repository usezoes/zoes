package app.zoes.android.design

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.unit.Dp

@Composable
fun LaptopOutline(size: Dp, modifier: Modifier = Modifier) {
    val ink = Zoes.colors.text
    Canvas(modifier.size(size)) {
        scale(this.size.width / 24, pivot = Offset.Zero) {
            val stroke = Stroke(1.5f, cap = StrokeCap.Round)
            drawRoundRect(ink, Offset(5f, 5f), Size(14f, 10f), CornerRadius(1.8f), style = stroke)
            drawLine(ink, Offset(2.5f, 19f), Offset(21.5f, 19f), 1.5f, StrokeCap.Round)
        }
    }
}
