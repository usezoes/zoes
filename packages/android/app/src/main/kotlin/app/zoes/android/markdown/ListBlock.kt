package app.zoes.android.markdown

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zoes.android.design.Zoes
import app.zoes.markdown.MdBlock

@Composable
internal fun ListBlock(list: MdBlock.ItemList, ink: Ink) {
    val style = ink.style
    Column(verticalArrangement = Arrangement.spacedBy((if (list.tight) style.itemGap else style.gap).scaled())) {
        list.items.forEachIndexed { index, item ->
            val counted = list.ordered && item.checked == null
            Row {
                Marker(item.checked, "${list.start + index}.".takeIf { list.ordered }, style)
                Blocks(
                    item.blocks,
                    ink.copy(fade = ink.fade.takeIf { index == list.items.lastIndex }, done = ink.done || item.checked == true),
                    Modifier.weight(1f).padding(start = if (counted) 6.dp else 0.dp),
                    gap = style.itemGap.scaled(),
                )
            }
        }
    }
}

@Composable
private fun Marker(checked: Boolean?, number: String?, style: MarkdownStyle) {
    val ink = Zoes.colors.text
    val indent = style.indent.scaled()
    val line = Modifier.width(indent).height(style.line.scaled())
    when {
        checked != null -> Box(line, contentAlignment = Alignment.CenterStart) { TaskBox(checked, (style.body * 0.9f).scaled()) }
        number != null -> BasicText(
            number,
            // A long number grows out over the margin, not into the text.
            Modifier.width(indent).wrapContentWidth(Alignment.End, unbounded = true),
            style = TextStyle(color = ink, fontSize = style.body.sp, lineHeight = style.line.sp, fontFeatureSettings = "tnum", lineHeightStyle = Leading),
        )
        else -> Box(line.padding(start = indent * 0.3f), contentAlignment = Alignment.CenterStart) {
            Canvas(Modifier.size(5.dp)) { drawCircle(ink) }
        }
    }
}

@Composable
private fun TaskBox(checked: Boolean, side: Dp) {
    val colors = Zoes.colors
    Canvas(Modifier.size(side).semantics { contentDescription = if (checked) "Done" else "To do" }) {
        val radius = CornerRadius(size.width * 0.25f)
        val stroke = 1.5.dp.toPx()
        if (checked) {
            drawRoundRect(colors.accent, cornerRadius = radius)
            val check = Path().apply {
                moveTo(size.width * 0.26f, size.height * 0.53f)
                lineTo(size.width * 0.43f, size.height * 0.70f)
                lineTo(size.width * 0.74f, size.height * 0.31f)
            }
            drawPath(check, Color.White, style = Stroke(stroke))
        } else {
            drawRoundRect(
                colors.text3,
                topLeft = Offset(stroke / 2, stroke / 2),
                size = Size(size.width - stroke, size.height - stroke),
                cornerRadius = radius,
                style = Stroke(stroke),
            )
        }
    }
}
