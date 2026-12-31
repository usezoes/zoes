package app.zoes.android.git

import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import app.zoes.android.design.Radius
import app.zoes.android.design.Zoes

/** One row's share of a card around a lazy list's rows: the first takes the top corners, the last the bottom ones. */
@Composable
fun Modifier.cardSlice(first: Boolean, last: Boolean): Modifier {
    val colors = Zoes.colors
    val top = if (first) Radius.card else 0.dp
    val bottom = if (last) Radius.card else 0.dp
    return clip(RoundedCornerShape(top, top, bottom, bottom)).background(colors.surface).drawWithContent {
        drawContent()
        val line = 1.dp.toPx()
        val radius = Radius.card.toPx()
        // Past the row where the card goes on, so the clip cuts the edge it doesn't have.
        val from = if (first) line / 2 else -radius
        val to = if (last) size.height - line / 2 else size.height + radius
        drawRoundRect(colors.line, Offset(line / 2, from), Size(size.width - line, to - from), CornerRadius(radius), Stroke(line))
    }
}
