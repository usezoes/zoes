package app.zoes.android.git

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zoes.android.design.Zoes
import app.zoes.android.design.rowPress
import app.zoes.diff.GitText
import app.zoes.diff.GraphEdges
import app.zoes.diff.GraphRow
import app.zoes.diff.TipLabel
import app.zoes.wire.LogCommit

/** `now` is in Unix seconds, as a commit's time is. */
@Composable
fun HistoryRow(commit: LogCommit, row: GraphRow, edges: GraphEdges, lanes: Int, labels: List<TipLabel>, now: Long, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = Zoes.colors
    Row(
        modifier.fillMaxWidth().rowPress(onClick = onClick).height(56.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)).padding(start = 8.dp, end = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        GraphCell(row, edges, lanes)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(commit.subject, style = Zoes.rowTitle, color = colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                // Two long labels, a branch and its remote, must not squeeze the subject out.
                if (labels.isNotEmpty()) Row(
                    Modifier.layout { labelled, constraints ->
                        val placed = labelled.measure(constraints.copy(minWidth = 0, maxWidth = (constraints.maxWidth * 0.6f).toInt()))
                        layout(placed.width, placed.height) { placed.place(0, 0) }
                    },
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    labels.forEach { label ->
                        Text(
                            label.name, fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium, fontFamily = FontFamily.Monospace, color = colors.text,
                            maxLines = 1, overflow = TextOverflow.MiddleEllipsis,
                            modifier = Modifier.weight(1f, fill = false).background(colors.fill, CircleShape).padding(horizontal = 6.dp, vertical = 1.dp),
                        )
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(GitText.short(commit.sha), style = Zoes.branch, color = colors.text2, maxLines = 1, modifier = Modifier.alignByBaseline())
                Text("·", style = Zoes.meta, color = colors.text3, modifier = Modifier.alignByBaseline())
                Text(commit.author, style = Zoes.meta, color = colors.text2, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false).alignByBaseline())
                Text("·", style = Zoes.meta, color = colors.text3, modifier = Modifier.alignByBaseline())
                Text(GitText.age(commit.at, now), style = Zoes.meta, color = colors.text2, maxLines = 1, modifier = Modifier.alignByBaseline())
            }
        }
    }
}
