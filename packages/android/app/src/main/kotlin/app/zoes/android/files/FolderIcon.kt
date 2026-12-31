package app.zoes.android.files

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.unit.Dp
import app.zoes.android.design.Zoes

/** A folder, shut or open. */
@Composable
fun FolderIcon(open: Boolean, size: Dp, modifier: Modifier = Modifier) {
    val ink = Zoes.colors.text2
    Canvas(modifier.size(size)) {
        scale(this.size.width / 24, pivot = Offset.Zero) {
            val stroke = Stroke(1.5f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            if (open) {
                drawPath(back, ink, style = stroke)
                drawPath(front, ink, style = stroke)
            } else {
                drawPath(shut, ink, style = stroke)
            }
        }
    }
}

private val shut = Path().apply {
    moveTo(3.5f, 7.5f)
    quadraticTo(3.5f, 5.5f, 5.5f, 5.5f)
    lineTo(9.5f, 5.5f)
    lineTo(11.5f, 7.5f)
    lineTo(18.5f, 7.5f)
    quadraticTo(20.5f, 7.5f, 20.5f, 9.5f)
    lineTo(20.5f, 17.5f)
    quadraticTo(20.5f, 19.5f, 18.5f, 19.5f)
    lineTo(5.5f, 19.5f)
    quadraticTo(3.5f, 19.5f, 3.5f, 17.5f)
    close()
}

private val back = Path().apply {
    moveTo(3.5f, 17f)
    lineTo(3.5f, 7.5f)
    quadraticTo(3.5f, 5.5f, 5.5f, 5.5f)
    lineTo(9.5f, 5.5f)
    lineTo(11.5f, 7.5f)
    lineTo(17.5f, 7.5f)
    quadraticTo(19.5f, 7.5f, 19.5f, 9.5f)
    lineTo(19.5f, 11f)
}

private val front = Path().apply {
    moveTo(3.5f, 17f)
    lineTo(5.9f, 11.5f)
    quadraticTo(6.4f, 10.6f, 7.3f, 10.6f)
    lineTo(20f, 10.6f)
    quadraticTo(21.2f, 10.6f, 20.9f, 12f)
    lineTo(18.6f, 17.5f)
    quadraticTo(18.2f, 18.7f, 16.8f, 18.7f)
    lineTo(5.2f, 18.7f)
    quadraticTo(3.5f, 18.7f, 3.5f, 17f)
    close()
}
