package app.zoes.android.git

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.zoes.android.design.Zoes
import app.zoes.android.home.FlatRow
import app.zoes.diff.GitText

@Composable
fun ChangesTitle(title: String, files: Int, added: Int, removed: Int, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().padding(start = FlatRow.margin, end = FlatRow.margin, top = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            title, style = Zoes.largeTitle, color = Zoes.colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).alignByBaseline().semantics { heading() },
        )
        if (files > 0) {
            val style = Zoes.subheadline.copy(fontFeatureSettings = "tnum")
            Row(Modifier.alignByBaseline(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(GitText.files(files), style = style, color = Zoes.colors.text2)
                LineCounts(null, added, removed, style = style.copy(fontWeight = FontWeight.Medium))
            }
        }
    }
}
