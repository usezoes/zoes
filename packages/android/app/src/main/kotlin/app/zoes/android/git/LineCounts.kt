package app.zoes.android.git

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import app.zoes.android.design.Zoes
import app.zoes.diff.ShownCounts

/** A file's added and removed lines, leaving out what says nothing: a zero, or the side its status rules out. */
@Composable
fun LineCounts(status: String?, added: Int?, removed: Int?, modifier: Modifier = Modifier, binary: Boolean = false, style: TextStyle = Zoes.diffStat) {
    val colors = Zoes.colors
    val shown = ShownCounts(status)
    val plus = added?.takeIf { it > 0 && shown.added }
    val minus = removed?.takeIf { it > 0 && shown.removed }
    val spoken = if (binary) "binary" else listOfNotNull(plus?.let { "$it added" }, minus?.let { "$it removed" }).joinToString()
    Row(modifier.clearAndSetSemantics { contentDescription = spoken }, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        if (binary) Text("binary", style = style, color = colors.text3, maxLines = 1)
        else {
            if (plus != null) Text("+$plus", style = style, color = colors.green, maxLines = 1)
            if (minus != null) Text("−$minus", style = style, color = colors.red, maxLines = 1)
        }
    }
}
