package app.zoes.android.git

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import app.zoes.android.design.Zoes
import app.zoes.diff.GraphEdges
import app.zoes.diff.GraphRow
import app.zoes.diff.LaneColor

private val LANE = 14.dp

const val MAX_LANES = 8

fun graphWidth(lanes: Int) = LANE * lanes.coerceAtLeast(1)

@Composable
fun GraphCell(row: GraphRow, edges: GraphEdges, lanes: Int, modifier: Modifier = Modifier) {
    val colors = Zoes.colors
    fun ink(color: LaneColor): Color = if (color == LaneColor.Head) colors.accent else colors.text3
    Canvas(modifier.width(graphWidth(lanes)).fillMaxHeight().clipToBounds()) {
        fun x(lane: Int) = LANE.toPx() * (lane + 0.5f)
        val dot = Offset(x(row.column), size.height / 2)
        edges.through.forEach { strand(Offset(x(it.from), 0f), Offset(x(it.to), size.height), ink(it.color)) }
        edges.into.forEach { strand(Offset(x(it.column), 0f), dot, ink(it.color)) }
        edges.out.forEach { strand(dot, Offset(x(it.column), size.height), ink(it.color)) }
        drawCircle(colors.surface, 5.dp.toPx(), dot)
        drawCircle(ink(row.color), 5.dp.toPx(), dot, style = Stroke(2.dp.toPx()))
    }
}

private fun DrawScope.strand(from: Offset, to: Offset, color: Color) {
    val path = Path().apply {
        moveTo(from.x, from.y)
        if (from.x == to.x) lineTo(to.x, to.y)
        else ((from.y + to.y) / 2).let { mid -> cubicTo(from.x, mid, to.x, mid, to.x, to.y) }
    }
    drawPath(path, color, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
}
