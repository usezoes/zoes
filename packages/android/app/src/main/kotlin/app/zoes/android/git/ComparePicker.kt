package app.zoes.android.git

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.zoes.android.R
import app.zoes.android.design.Detent
import app.zoes.android.design.GradientSpinner
import app.zoes.android.design.RowHeight
import app.zoes.android.design.RowSeparator
import app.zoes.android.design.SearchBox
import app.zoes.android.design.Sheet
import app.zoes.android.design.SheetHeader
import app.zoes.android.design.ZIcon
import app.zoes.android.design.Zoes
import app.zoes.android.design.rowPress
import app.zoes.client.DaemonError
import app.zoes.domain.WorktreeName
import app.zoes.stores.HostModel
import app.zoes.wire.BranchList

/** The branch Compare is against: the base first, then the tree's branches, local ones first. `picked` null is the base. */
@Composable
fun ComparePicker(host: HostModel, tree: String, base: String?, picked: String?, onPick: (String?) -> Unit, onDismiss: () -> Unit) {
    var branches by remember { mutableStateOf<BranchList?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var tries by remember { mutableIntStateOf(0) }
    val search = rememberTextFieldState()
    LaunchedEffect(tries) {
        error = null
        try {
            branches = host.branches(tree)
        } catch (e: DaemonError) {
            error = e.message
        }
    }
    Sheet(onDismiss, detent = Detent.Large) { close ->
        SheetHeader("Compare Against", close)
        SearchBox(search, "Branches", Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
        val query = search.text.toString()
        val list = branches
        val listed = WorktreeName.listed(list?.local?.map { it.name }.orEmpty(), list?.remote?.map { it.name }.orEmpty(), query)
        val pick = { value: String? ->
            onPick(value)
            close()
        }
        val failed = error
        when {
            failed != null -> EmptyPane("Couldn't list branches", R.drawable.ic_warning, detail = failed) { tries++ }
            list == null -> Box(Modifier.fillMaxSize(), Alignment.Center) { GradientSpinner(20.dp) }
            listed.isEmpty() && query.isNotEmpty() -> EmptyPane("No results for “$query”", R.drawable.ic_search, detail = "Check the spelling or try a new search.")
            else -> LazyColumn(Modifier.fillMaxSize().navigationBarsPadding()) {
                if (base != null && query.isEmpty()) item("base") { BranchRow(base, "The base", picked == null) { pick(null) } }
                itemsIndexed(listed.filter { it.name != base }, key = { _, it -> "${it.local} ${it.name}" }) { i, branch ->
                    if (i > 0 || base != null) RowSeparator(inset = 20.dp)
                    BranchRow(branch.name, if (branch.local) null else "On origin", picked == branch.name) { pick(branch.name) }
                }
            }
        }
    }
}

@Composable
private fun BranchRow(label: String, detail: String?, picked: Boolean, onClick: () -> Unit) {
    val colors = Zoes.colors
    Row(
        Modifier.fillMaxWidth().semantics { selected = picked }.rowPress(onClick = onClick).heightIn(min = RowHeight.single).padding(horizontal = 20.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = Zoes.code, color = colors.text, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
            if (detail != null) Text(detail, style = Zoes.meta, color = colors.text3)
        }
        if (picked) ZIcon(R.drawable.ic_check, tint = colors.accent, size = 18.dp)
    }
}
