package app.zoes.android.git

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.zoes.android.design.Zoes
import app.zoes.diff.DiffDocument
import app.zoes.diff.GitText

/** The bar's middle on a diff: the file, where it is and how much changed. */
@Composable
fun DiffTitle(path: String, document: DiffDocument?, modifier: Modifier = Modifier) {
    val colors = Zoes.colors
    val (name, dir) = GitText.split(path)
    Row(
        modifier.semantics(mergeDescendants = true) { heading() },
        horizontalArrangement = Arrangement.spacedBy(9.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        FileTile(path, 28.dp)
        Column(Modifier.weight(1f, fill = false)) {
            Text(name, style = Zoes.callout, fontWeight = FontWeight.SemiBold, color = colors.text, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    document?.oldPath?.let { "From ${GitText.split(it).name}" } ?: dir.ifEmpty { "Project root" },
                    style = Zoes.meta, color = colors.text2, maxLines = 1, overflow = TextOverflow.StartEllipsis, modifier = Modifier.weight(1f, fill = false),
                )
                if (document != null && document.state == DiffDocument.State.ROWS) LineCounts(null, document.added, document.removed)
            }
        }
    }
}
