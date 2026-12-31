package app.zoes.android.files

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.zoes.android.design.Radius
import app.zoes.android.design.Zoes
import kotlin.math.ceil

/** A framed picture on a checkerboard, so what it leaves clear shows. */
@Composable
fun PictureCard(height: Dp, modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val colors = Zoes.colors
    val shape = RoundedCornerShape(Radius.card)
    Box(
        modifier.fillMaxWidth().height(height).clip(shape).drawBehind {
            val cell = 12.dp.toPx()
            drawRect(colors.surface)
            for (row in 0 until ceil(size.height / cell).toInt()) {
                for (column in 0 until ceil(size.width / cell).toInt()) {
                    if ((row + column) % 2 == 0) drawRect(colors.fill2, Offset(column * cell, row * cell), Size(cell, cell))
                }
            }
        }.border(1.dp, colors.line, shape),
        contentAlignment = Alignment.Center, content = content,
    )
}
