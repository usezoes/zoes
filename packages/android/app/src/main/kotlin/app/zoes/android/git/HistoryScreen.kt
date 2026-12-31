package app.zoes.android.git

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.zoes.android.R
import app.zoes.android.design.GradientSpinner
import app.zoes.android.design.RowHeight
import app.zoes.android.design.RowIcon
import app.zoes.android.design.RowSeparator
import app.zoes.android.design.Zoes
import app.zoes.android.design.card
import app.zoes.diff.GraphEdges
import app.zoes.diff.tipLabels
import app.zoes.stores.HostModel
import kotlinx.coroutines.launch

/** A tree's history with its graph, a page at a time, loading more as the list nears its end. */
@Composable
fun HistoryScreen(host: HostModel, tree: String, onBack: () -> Unit, onCommit: (String) -> Unit) {
    val colors = Zoes.colors
    val git = host.git
    val history by remember(git, tree) { git.history(tree) }.collectAsState()
    val changes by remember(git, tree) { git.changes(tree) }.collectAsState()
    var all by rememberFlag("history.all", false)
    val head = changes.head

    DisposableEffect(git, tree) {
        git.show(tree)
        onDispose { git.hide(tree) }
    }
    LaunchedEffect(all) {
        val held = git.history(tree).value
        if (held.all != all || held.commits.isEmpty()) git.launch { loadHistory(tree, all) }
    }
    // The tree's rev moves with a commit made here or anywhere else; a first page with the same tips changes nothing.
    LaunchedEffect(head?.rev) {
        if (git.history(tree).value.commits.isNotEmpty()) git.launch { refreshHistory(tree) }
    }

    Column(Modifier.fillMaxSize().background(colors.bg).statusBarsPadding()) {
        GitBar(onBack) { BranchTitle("History", head?.branch) }
        val scope = rememberCoroutineScope()
        var refreshing by remember { mutableStateOf(false) }
        PullToRefreshBox(refreshing, onRefresh = {
            refreshing = true
            scope.launch {
                git.refreshHistory(tree)
                refreshing = false
            }
        }, Modifier.fillMaxSize()) {
            val commits = history.commits
            val rows = history.graph.rows
            val lanes = history.graph.width.coerceAtMost(MAX_LANES)
            val now = System.currentTimeMillis() / 1000
            val keys = remember(commits) { uniqueKeys(commits) { it.sha } }
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 48.dp)) {
                item("all") {
                    Row(
                        Modifier.fillMaxWidth().card().toggleable(all, role = Role.Switch) { all = it }.heightIn(min = RowHeight.single).padding(horizontal = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RowIcon(R.drawable.ic_branch)
                        Text("All Branches", style = Zoes.rowTitle, color = colors.text, modifier = Modifier.weight(1f))
                        Switch(all, null, colors = SwitchDefaults.colors(checkedTrackColor = colors.greenBar, checkedThumbColor = Color.White))
                    }
                }
                item("gap") { Box(Modifier.padding(top = 16.dp)) }
                itemsIndexed(commits, key = { i, _ -> keys[i] }) { i, commit ->
                    val row = rows[i]
                    if (i >= commits.size - 10) LaunchedEffect(commits.size) { git.launch { loadHistory(tree, all) } }
                    Box(Modifier.cardSlice(first = i == 0, last = i == commits.lastIndex)) {
                        HistoryRow(commit, row, remember(row) { GraphEdges(row) }, lanes, tipLabels(commit.sha, history.tips, head), now, { onCommit(commit.sha) })
                        if (i > 0) RowSeparator(inset = 8.dp + graphWidth(lanes) + 8.dp)
                    }
                }
                item("end") {
                    val error = history.error
                    Box(Modifier.fillMaxWidth().padding(top = 16.dp), Alignment.Center) {
                        when {
                            history.loading -> GradientSpinner(18.dp)
                            error != null -> ErrorRow(error, { git.dismissHistoryError(tree) })
                            commits.isEmpty() && !history.more -> Text("No commits yet", style = Zoes.body, color = colors.text3)
                        }
                    }
                }
            }
        }
    }
}
