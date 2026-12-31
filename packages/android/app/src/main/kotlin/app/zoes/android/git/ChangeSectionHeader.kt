package app.zoes.android.git

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zoes.android.design.HitTarget
import app.zoes.android.design.Zoes
import app.zoes.android.design.fades
import app.zoes.android.design.pressable
import app.zoes.android.home.FlatRow
import app.zoes.diff.ChangeSection
import app.zoes.diff.GitText

/** `stageAll` is null while a filter hides rows it would still stage. */
@Composable
fun ChangeSectionHeader(
    section: ChangeSection, count: Int, folded: Boolean, stageAll: String?, busy: Boolean, onFold: () -> Unit, onStageAll: () -> Unit, modifier: Modifier = Modifier,
) {
    val colors = Zoes.colors
    Row(modifier.fillMaxWidth().padding(start = FlatRow.margin, end = FlatRow.margin, top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.fades(onClick = onFold).heightIn(min = HitTarget).semantics(mergeDescendants = true) {
                heading()
                stateDescription = if (folded) "Folded" else "Open"
            },
            contentAlignment = Alignment.CenterStart,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                Text(section.title, fontSize = 20.sp, lineHeight = 25.sp, fontWeight = FontWeight.SemiBold, color = colors.text, modifier = Modifier.alignByBaseline())
                Text(GitText.count(count), style = Zoes.subheadline, color = colors.text3, modifier = Modifier.alignByBaseline())
            }
        }
        Spacer(Modifier.weight(1f).padding(start = 12.dp))
        if (stageAll != null) {
            Box(Modifier.alpha(if (busy) 0.4f else 1f).pressable(!busy, onClick = onStageAll).heightIn(min = HitTarget), contentAlignment = Alignment.Center) {
                Text(stageAll, style = Zoes.subheadline, fontWeight = FontWeight.Medium, color = colors.text2)
            }
        }
    }
}
