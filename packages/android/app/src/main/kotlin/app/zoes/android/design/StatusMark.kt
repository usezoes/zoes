package app.zoes.android.design

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.zoes.domain.Status

/** Status is a small dot or glyph, never a coloured chip. */
@Composable
fun StatusMark(status: Status, size: Dp = 14.dp, modifier: Modifier = Modifier) {
    val colors = Zoes.colors
    Box(modifier.size(size * 16 / 14), contentAlignment = Alignment.Center) {
        when (status) {
            Status.WORKING -> GradientSpinner(size)
            Status.IDLE -> Box(Modifier.size(size).padding(size * 3 / 14).border(1.5.dp, colors.text3, CircleShape))
            Status.FAILED -> DotMatrix(Dots.CROSS, colors.failed, size)
            Status.DONE -> DotMatrix(Dots.FULL, colors.success, size)
            Status.NEEDS_YOU -> DotMatrix(Dots.FULL, colors.waiting, size)
        }
    }
}

@Composable
fun Dot(color: Color, size: Dp = 8.dp, modifier: Modifier = Modifier) {
    Box(modifier.size(size).background(color, CircleShape))
}
