package app.zoes.android.git

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.zoes.android.R
import app.zoes.android.design.ZIcon
import app.zoes.android.design.Zoes
import app.zoes.diff.ChangeSection
import app.zoes.diff.selectedPaths

/** Select mode's bar: a way out, how many files, then Stage, Unstage and Discard for the picked files they apply to. */
@Composable
fun SelectionBar(
    selection: Collection<String>, writable: Boolean, onDone: () -> Unit, onStage: (paths: List<String>, staged: Boolean) -> Unit,
    onDiscard: (List<String>) -> Unit, modifier: Modifier = Modifier,
) {
    val changed = selectedPaths(selection, ChangeSection.CHANGES)
    val staged = selectedPaths(selection, ChangeSection.STAGED)
    val count = (changed + staged).toSet().size
    FloatingBar(modifier) {
        BarButton(onDone, round = true) { ZIcon(R.drawable.ic_x, size = 18.dp, label = "Done") }
        val spoken = "$count file${if (count == 1) "" else "s"} selected"
        Box(Modifier.weight(1f).heightIn(min = 50.dp).semantics { contentDescription = spoken }, contentAlignment = Alignment.Center) {
            Text("$count", style = Zoes.body.copy(fontFeatureSettings = "tnum"), color = Zoes.colors.text2)
        }
        if (staged.isNotEmpty()) {
            val only = changed.isEmpty()
            BarButton({ onStage(staged, false) }, primary = only, enabled = writable) { BarText("Unstage", only) }
        }
        if (changed.isNotEmpty()) {
            BarButton({ onDiscard(changed) }, enabled = writable) { BarText("Discard") }
            BarButton({ onStage(changed, true) }, primary = true, enabled = writable) { BarText("Stage", true) }
        }
        if (count == 0) BarButton({}, primary = true, enabled = false) { BarText("Stage", true) }
    }
}
