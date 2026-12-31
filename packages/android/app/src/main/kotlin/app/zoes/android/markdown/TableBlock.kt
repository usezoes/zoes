package app.zoes.android.markdown

import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import app.zoes.android.design.Zoes
import app.zoes.markdown.MdAlignment
import app.zoes.markdown.MdBlock
import kotlin.math.ceil

@Composable
internal fun TableBlock(table: MdBlock.Table, ink: Ink) {
    val columns = table.alignments.size
    val rows = listOf(table.header) + table.rows
    val line = Zoes.colors.line
    val still = ink.copy(fade = null)
    val shape = RoundedCornerShape(10.dp)
    // Scrolling lifts the maximum width but keeps the minimum, which is how the layout learns the width to fill.
    Layout(
        content = {
            rows.forEachIndexed { r, row ->
                row.forEachIndexed { c, cell ->
                    InlineText(
                        cell,
                        still,
                        Modifier
                            .drawBehind {
                                val rule = 1.dp.toPx()
                                if (c < columns - 1) {
                                    drawLine(line, Offset(size.width - rule / 2, 0f), Offset(size.width - rule / 2, size.height), rule)
                                }
                                if (r < rows.lastIndex) {
                                    drawLine(line, Offset(0f, size.height - rule / 2), Offset(size.width, size.height - rule / 2), rule)
                                }
                            }
                            .padding(12.dp),
                        weight = if (r == 0) FontWeight.SemiBold else FontWeight.Normal,
                        align = when (table.alignments[c]) {
                            MdAlignment.CENTER -> TextAlign.Center
                            MdAlignment.RIGHT -> TextAlign.End
                            MdAlignment.LEFT, MdAlignment.NONE -> TextAlign.Start
                        },
                        leading = Tight,
                    )
                }
            }
        },
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .clip(shape)
            .border(1.dp, Zoes.colors.line2, shape),
    ) { cells, constraints ->
        val grid = cells.chunked(columns)
        val natural = List(columns) { c -> grid.maxOf { it[c].maxIntrinsicWidth(Constraints.Infinity) } }
        val widths = columnWidths(natural, constraints.minWidth, 160.dp.roundToPx()..480.dp.roundToPx())
        val placeables = grid.map { row ->
            val height = row.indices.maxOf { row[it].maxIntrinsicHeight(widths[it]) }
            row.mapIndexed { c, cell -> cell.measure(Constraints.fixed(widths[c], height)) }
        }
        layout(widths.sum(), placeables.sumOf { it.first().height }) {
            var y = 0
            for (row in placeables) {
                var x = 0
                for (cell in row) {
                    cell.place(x, y)
                    x += cell.width
                }
                y += row.first().height
            }
        }
    }
}

/**
 * Each column's natural width, grown to fill [available], or shrunk by wrapping toward its floor (half its width,
 * kept within [floors]) when they don't fit. Past the floors the table is wider than [available] and scrolls.
 */
private fun columnWidths(natural: List<Int>, available: Int, floors: IntRange): List<Int> {
    val total = natural.sum()
    if (total <= available) {
        val spare = available - total
        return natural.mapIndexed { i, width -> width + spare / natural.size + if (i < spare % natural.size) 1 else 0 }
    }
    val give = natural.map { it - minOf(it, (it / 2).coerceIn(floors)) }
    val room = give.sum()
    if (room == 0) return natural
    val share = minOf(1f, (total - available) / room.toFloat())
    return natural.zip(give) { width, most -> width - ceil(most * share).toInt() }
}
