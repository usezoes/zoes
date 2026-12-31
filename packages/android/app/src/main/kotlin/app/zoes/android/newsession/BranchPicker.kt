package app.zoes.android.newsession

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zoes.android.R
import app.zoes.android.design.EmptyState
import app.zoes.android.design.GradientSpinner
import app.zoes.android.design.HitTarget
import app.zoes.android.design.Mood
import app.zoes.android.design.RowHeight
import app.zoes.android.design.RowSeparator
import app.zoes.android.design.SearchBox
import app.zoes.android.design.ZIcon
import app.zoes.android.design.Zoes
import app.zoes.android.design.fades
import app.zoes.android.design.rowPress
import app.zoes.domain.WorktreeName
import app.zoes.wire.BranchList

/** Both null while loading. */
data class Branches(val list: BranchList? = null, val problem: String? = null)

/** Picks a branch; with `allowDefault`, "Default" (null) leaves the pick to the machine. */
@Composable
fun BranchPicker(title: String, branches: Branches, selected: String?, allowDefault: Boolean, onRetry: () -> Unit, onPick: (String?) -> Unit, onBack: () -> Unit) {
    val search = rememberTextFieldState()
    val query = search.text.toString()
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 2.dp).heightIn(min = 48.dp), contentAlignment = Alignment.Center) {
            Box(Modifier.align(Alignment.CenterStart).size(56.dp, HitTarget).fades(onClick = onBack), contentAlignment = Alignment.CenterStart) {
                ZIcon(R.drawable.ic_back, size = 18.dp, label = "Back")
            }
            Text(title, style = Zoes.headline, color = Zoes.colors.text, textAlign = TextAlign.Center, modifier = Modifier.semantics { heading() })
        }
        val list = branches.list
        if (list == null) {
            Box(Modifier.fillMaxSize(), Alignment.Center) {
                if (branches.problem == null) GradientSpinner(20.dp)
                else EmptyState("Couldn't load branches", mood = Mood.STUCK, detail = branches.problem, action = "Try Again", onAction = onRetry)
            }
            return
        }
        SearchBox(search, "Branches", Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 8.dp))
        val found = WorktreeName.listed(list.local.map { it.name }, list.remote.map { it.name }, query)
        val offersDefault = allowDefault && query.isEmpty()
        if (found.isEmpty() && !offersDefault) {
            Box(Modifier.fillMaxSize(), Alignment.Center) { EmptyState("No matches", detail = "No branch matches \"$query\".") }
            return
        }
        LazyColumn(Modifier.fillMaxSize()) {
            if (offersDefault) item("default") {
                Row(
                    Modifier.fillMaxWidth().semantics { this.selected = selected == null }.rowPress { onPick(null) }.heightIn(min = RowHeight.double).padding(horizontal = 28.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
                        Text("Default", style = Zoes.rowTitle, color = Zoes.colors.text)
                        Text("The project’s usual base", style = Zoes.meta, color = Zoes.colors.text2)
                    }
                    if (selected == null) ZIcon(R.drawable.ic_check, size = 16.dp)
                }
            }
            itemsIndexed(found, key = { _, it -> "${it.local} ${it.name}" }) { i, branch ->
                if (i > 0 || offersDefault) RowSeparator(inset = 60.dp)
                BranchRow(branch, picked = branch.name == selected) { onPick(branch.name) }
            }
        }
    }
}

@Composable
private fun BranchRow(branch: WorktreeName.Listed, picked: Boolean, onClick: () -> Unit) {
    val colors = Zoes.colors
    Row(
        Modifier.fillMaxWidth().semantics { selected = picked }.rowPress(onClick = onClick).heightIn(min = RowHeight.single).padding(horizontal = 28.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ZIcon(R.drawable.ic_branch, tint = colors.text2, size = 18.dp)
        Text(
            branch.name, fontSize = 14.sp, fontWeight = FontWeight.Medium, fontFamily = FontFamily.Monospace, color = colors.text,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
        )
        if (!branch.local) Text("On origin", style = Zoes.meta, color = colors.text3)
        if (picked) ZIcon(R.drawable.ic_check, size = 16.dp)
    }
}
