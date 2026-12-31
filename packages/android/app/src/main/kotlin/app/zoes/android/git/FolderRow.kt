package app.zoes.android.git

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.zoes.android.R
import app.zoes.android.design.ZIcon
import app.zoes.android.design.Zoes
import app.zoes.android.design.rowPress
import app.zoes.android.home.FlatRow

/** A folder of the tree view: its chevron, folder icon and path; tapping it folds what it holds. */
@Composable
fun FolderRow(label: String, depth: Int, open: Boolean, onToggle: () -> Unit, modifier: Modifier = Modifier) {
    val colors = Zoes.colors
    Row(
        modifier.rowPress(onClick = onToggle).semantics(mergeDescendants = true) { stateDescription = if (open) "Open" else "Folded" }
            .fillMaxSize().padding(start = FlatRow.margin + TREE_INDENT * depth, end = FlatRow.margin),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        ZIcon(R.drawable.ic_chevron_right, tint = colors.text3, size = 14.dp, modifier = Modifier.rotate(if (open) 90f else 0f))
        ZIcon(R.drawable.ic_folder, tint = colors.text2, size = 16.dp)
        Text(label, style = Zoes.body, color = colors.text, maxLines = 1, overflow = TextOverflow.StartEllipsis)
    }
}
