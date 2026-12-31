package app.zoes.android.chat.asks

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.zoes.android.design.Space
import app.zoes.android.design.Zoes
import app.zoes.wire.DiffLine
import app.zoes.wire.FileDiff

private const val MOST = 60

/** What an edit waiting on permission would change, up to its first lines. */
@Composable
fun RequestDiff(diff: FileDiff) {
    val colors = Zoes.colors
    val style = Zoes.code.copy(lineHeight = Zoes.pill.lineHeight)
    Column(Modifier.padding(vertical = Space.s)) {
        diff.lines.take(MOST).forEach { line ->
            val (sign, tint, fill) = when (line.kind) {
                DiffLine.ADD -> Triple("+", colors.green, colors.greenBackground)
                DiffLine.DEL -> Triple("−", colors.red, colors.redBackground)
                else -> Triple(" ", colors.text3, Color.Transparent)
            }
            Row(Modifier.fillMaxWidth().background(fill).padding(horizontal = 14.dp, vertical = 1.dp).semantics(mergeDescendants = true) {}, Arrangement.spacedBy(Space.s)) {
                Text(sign, style = style, color = tint)
                Text(line.text, style = style, color = colors.text)
            }
        }
        if (diff.lines.size > MOST) {
            Text("${diff.lines.size - MOST} more lines", style = style, color = colors.text2, modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = Space.s))
        }
    }
}
