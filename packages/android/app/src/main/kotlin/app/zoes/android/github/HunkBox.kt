package app.zoes.android.github

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.zoes.android.design.Zoes
import app.zoes.stores.HunkLines

/** The end of a review comment's hunk, down to the line it is on. */
@Composable
fun HunkBox(lines: List<HunkLines.Line>, modifier: Modifier = Modifier) {
    val colors = Zoes.colors
    val font = Zoes.branch.copy(fontWeight = FontWeight.Normal)
    Column(modifier.fillMaxWidth().background(colors.codeBackground)) {
        lines.forEach { line ->
            val (fill, bar) = when {
                line.text.startsWith("+") -> colors.greenBackground to colors.greenBar
                line.text.startsWith("-") -> colors.redBackground to colors.redBar
                else -> Color.Transparent to Color.Transparent
            }
            Row(
                Modifier.fillMaxWidth().background(fill).drawBehind { drawRect(bar, size = Size(3.dp.toPx(), size.height)) }.heightIn(min = 18.dp).padding(end = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(line.number?.toString().orEmpty(), style = font, color = colors.text3, textAlign = TextAlign.End, modifier = Modifier.width(30.dp))
                // Android draws a tab with no width.
                Text(line.text.replace("\t", "    ").ifEmpty { " " }, style = font, color = colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 8.dp))
            }
        }
    }
}
