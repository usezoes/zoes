package app.zoes.android.markdown

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp

/** A box behind a run of text; `size` is the run's font size. */
class ChipLook(val fill: Color, val line: Color?, val radius: Dp, val size: TextUnit)

private const val CHIP = "chip"

/** Marks what `text` appends for [chips] to box, in the look named `look`. */
fun AnnotatedString.Builder.chip(look: String = "", text: AnnotatedString.Builder.() -> Unit) {
    pushStringAnnotation(CHIP, look)
    text()
    pop()
}

/** Boxes the text's chips, one box to a line: a span's background has no corners or edge. */
fun Modifier.chips(text: AnnotatedString, layout: () -> TextLayoutResult?, look: (String) -> ChipLook): Modifier {
    val chips = text.getStringAnnotations(CHIP, 0, text.length)
    if (chips.isEmpty()) return this
    return drawBehind {
        val lines = layout() ?: return@drawBehind
        for (chip in chips) box(lines, chip.start, chip.end, look(chip.item))
    }
}

private fun DrawScope.box(layout: TextLayoutResult, start: Int, end: Int, look: ChipLook) {
    val size = look.size.toPx()
    val edge = 1.dp.toPx()
    for (line in layout.getLineForOffset(start)..layout.getLineForOffset(end - 1)) {
        val from = layout.getBoundingBox(maxOf(start, layout.getLineStart(line)))
        val to = layout.getBoundingBox(minOf(end, layout.getLineEnd(line, visibleEnd = true)) - 1)
        val baseline = layout.getLineBaseline(line)
        val top = baseline - 0.95f * size - edge
        val at = Offset(minOf(from.left, to.left), top)
        val box = Size(maxOf(from.right, to.right) - at.x, baseline + 0.24f * size + edge - top)
        val corner = CornerRadius(look.radius.toPx())
        drawRoundRect(look.fill, at, box, corner)
        if (look.line != null) drawRoundRect(look.line, at, box, corner, Stroke(edge))
    }
}
