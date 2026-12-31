package app.zoes.android.chat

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
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.zoes.android.design.Space
import app.zoes.android.design.Zoes
import app.zoes.wire.DiffLine

/** Edits are short, so every row is built; long lines clip. */
@Composable
internal fun ChatDiff(lines: List<DiffLine>, modifier: Modifier = Modifier) {
    val colors = Zoes.colors
    Column(modifier.fillMaxWidth().codeCard().padding(vertical = Space.xs)) {
        lines.forEach { line ->
            val (mark, tint, bar) = when (line.kind) {
                DiffLine.ADD -> Triple("+", colors.greenBackground, colors.greenBar)
                DiffLine.DEL -> Triple("-", colors.redBackground, colors.redBar)
                else -> Triple(" ", null, null)
            }
            Row(
                Modifier.fillMaxWidth().heightIn(min = 18.dp).semantics(mergeDescendants = true) {}.drawBehind {
                    if (tint != null) drawRect(tint)
                    if (bar != null) drawRect(bar, size = Size(3.dp.toPx(), size.height))
                },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(line.number?.toString().orEmpty(), Modifier.width(38.dp).padding(end = 8.dp), style = Zoes.code, color = colors.text3, textAlign = TextAlign.End, maxLines = 1)
                Text("$mark ${line.text}", Modifier.weight(1f), style = Zoes.code, color = colors.text, maxLines = 1, softWrap = false)
            }
        }
    }
}
