package app.zoes.android.design

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp

/** "+12 −3". */
@Composable
fun DiffStat(added: Int, removed: Int, modifier: Modifier = Modifier) {
    Row(modifier.clearAndSetSemantics { contentDescription = "$added added, $removed removed" }, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Text("+$added", style = Zoes.diffStat, color = Zoes.colors.green, maxLines = 1)
        if (removed > 0) Text("−$removed", style = Zoes.diffStat, color = Zoes.colors.red, maxLines = 1)
    }
}
