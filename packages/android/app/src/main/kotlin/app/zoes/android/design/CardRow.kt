package app.zoes.android.design

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.unit.dp

/** One row of a card too long to lay out whole: the frame is drawn row by row, so a lazy list still looks like one card. */
@Composable
fun CardRow(first: Boolean, last: Boolean, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val colors = Zoes.colors
    val top = if (first) Radius.card else 0.dp
    val bottom = if (last) Radius.card else 0.dp
    Box(
        modifier.fillMaxWidth().clip(RoundedCornerShape(top, top, bottom, bottom)).background(colors.surface).drawWithContent {
            drawContent()
            val line = 1.dp.toPx()
            val radius = Radius.card.toPx()
            // The frame of a card reaching past this row, so only its sides show between the ends.
            val above = if (first) 0f else radius * 2
            val below = if (last) 0f else radius * 2
            clipRect {
                drawRoundRect(
                    colors.line, Offset(line / 2, line / 2 - above), Size(size.width - line, size.height - line + above + below),
                    CornerRadius(radius), style = Stroke(line),
                )
            }
        },
    ) {
        Column {
            if (!first) RowSeparator(inset = 0.dp, modifier = Modifier.padding(start = 12.dp))
            content()
        }
    }
}
