package app.zoes.android.git

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import app.zoes.android.R
import app.zoes.android.design.GradientSpinner
import app.zoes.android.design.RowSeparator
import app.zoes.android.design.Zoes
import app.zoes.android.design.rowPress
import app.zoes.android.home.FlatRow
import app.zoes.stores.HostModel
import app.zoes.wire.FileStatus
import kotlinx.coroutines.launch

/** What a tree committed since it left `against`, read-only. The next page loads near the end. */
@Composable
fun CompareList(host: HostModel, tree: String, against: String, list: LazyListState, onMissing: () -> Unit, onOpen: (String) -> Unit) {
    val git = host.git
    val compare by remember(git, tree, against) { git.compare(tree, against) }.collectAsState()
    val changes by remember(git, tree) { git.changes(tree) }.collectAsState()
    LaunchedEffect(against, changes.head?.rev) {
        git.loadCompare(tree, against)
        if (git.compare(tree, against).value.missing) onMissing()
    }
    val scope = rememberCoroutineScope()
    var refreshing by remember { mutableStateOf(false) }
    PullToRefreshBox(refreshing, onRefresh = {
        refreshing = true
        scope.launch {
            git.loadCompare(tree, against)
            refreshing = false
        }
    }, Modifier.fillMaxSize()) {
        val totals = compare.totals
        val grown = LocalDensity.current.fontScale.coerceAtLeast(1f)
        LazyColumn(Modifier.fillMaxSize(), list, PaddingValues(bottom = 24.dp)) {
            if (totals != null && compare.files.isNotEmpty()) {
                item("title") { ChangesTitle("vs $against", totals.files, totals.added, totals.removed, Modifier.padding(bottom = 12.dp)) }
                val keys = uniqueKeys(compare.files) { it.path }
                itemsIndexed(compare.files, key = { i, _ -> keys[i] }) { i, file ->
                    Box {
                        FlatFileRow(
                            file.path, file.status, file.added, file.removed,
                            Modifier.fillMaxWidth().rowPress { onOpen(file.path) }.height(68.dp * grown).padding(end = FlatRow.margin),
                            binary = file.added == null && file.status != FileStatus.DELETED,
                        )
                        if (i > 0) RowSeparator(inset = FlatRow.textInset)
                    }
                }
                if (compare.nextCursor != null) item("more") {
                    LaunchedEffect(compare.nextCursor, compare.loading) {
                        if (!compare.loading && compare.error == null) git.launch { loadCompare(tree, against, more = true) }
                    }
                    Box(Modifier.fillMaxWidth().padding(vertical = 16.dp), Alignment.Center) { GradientSpinner(18.dp) }
                }
            }
        }
        val error = compare.error
        when {
            compare.missing -> EmptyPane("Can't find $against", R.drawable.ic_question, detail = "No branch or commit has that name.")
            totals == null && error != null -> EmptyPane("Couldn't compare with $against", R.drawable.ic_warning, detail = error) {
                git.launch { loadCompare(tree, against) }
            }
            totals == null -> Column(Modifier.align(Alignment.Center), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
                GradientSpinner(18.dp)
                Text("Comparing…", style = Zoes.body, color = Zoes.colors.text3)
            }
            compare.files.isEmpty() -> EmptyPane("No differences with $against", R.drawable.ic_circle_check)
        }
    }
}
