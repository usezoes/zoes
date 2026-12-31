package app.zoes.android.pairing

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale

@Composable
fun ScanBrackets(modifier: Modifier = Modifier) {
    Canvas(modifier.fillMaxSize()) {
        // One corner, drawn in dp at the top left and turned to the other three.
        val corner = Path().apply {
            moveTo(1.5f, 44f)
            lineTo(1.5f, 20f)
            quadraticTo(1.5f, 1.5f, 20f, 1.5f)
            lineTo(44f, 1.5f)
        }
        repeat(4) { turn -> rotate(turn * 90f) { scale(density, pivot = Offset.Zero) { drawPath(corner, Color.White, style = Stroke(3f)) } } }
    }
}
