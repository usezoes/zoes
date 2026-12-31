package app.zoes.android.files

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import app.zoes.android.R
import app.zoes.android.design.CardRow
import app.zoes.android.design.CircleButton
import app.zoes.android.design.Detent
import app.zoes.android.design.GradientSpinner
import app.zoes.android.design.Mood
import app.zoes.android.design.SearchBox
import app.zoes.android.design.SectionHeader
import app.zoes.android.design.Sheet
import app.zoes.android.design.Zoes
import app.zoes.stores.HostModel
import app.zoes.stores.SearchHit

/** Fuzzy go-to-file over the tree; changed files lead an empty query. */
@Composable
fun GoToFileSheet(host: HostModel, tree: String, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    val search = remember { host.files.makeSearch(tree, scope) }
    val state by search.state.collectAsState()
    val text = rememberTextFieldState()
    val focus = remember { FocusRequester() }
    LaunchedEffect(search) { search.start() }
    LaunchedEffect(search) { snapshotFlow { text.text.toString() }.collect(search::query) }
    Sheet(onDismiss, Detent.Large, fill = Zoes.colors.bg, grabber = false) { close ->
        val pick: (String) -> Unit = {
            onDismiss()
            onPick(it)
        }
        Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
            CircleButton(R.drawable.ic_x, "Close", close, Modifier.align(Alignment.CenterStart))
            Text("Go to file", style = Zoes.headline, color = Zoes.colors.text, modifier = Modifier.align(Alignment.Center))
        }
        SearchBox(
            text, "File name", Modifier.padding(horizontal = 16.dp).focusRequester(focus),
            onSubmit = { state.results.firstOrNull()?.let(pick) },
        )
        LaunchedEffect(Unit) { focus.requestFocus() }
        val failure = state.failure
        Box(Modifier.weight(1f).fillMaxWidth().imePadding()) {
            if (state.results.isEmpty() && !state.searching) {
                when {
                    failure != null -> FilesState("Can't search", mood = Mood.STUCK, detail = failure)
                    state.query.isEmpty() -> FilesState("No files")
                    else -> FilesState("No results for “${state.query}”", detail = "Check the spelling, or try a shorter name.")
                }
            } else {
                val list = rememberLazyListState()
                val keys = LocalFocusManager.current
                LaunchedEffect(list.isScrollInProgress) { if (list.isScrollInProgress) keys.clearFocus() }
                LazyColumn(Modifier.fillMaxSize(), list, PaddingValues(16.dp)) {
                    item("header") { SectionHeader(if (state.query.isEmpty()) "Files" else "Best matches") }
                    itemsIndexed(state.results, key = { _, path -> path }) { i, path ->
                        CardRow(first = i == 0, last = i == state.results.lastIndex) {
                            SearchHitRow(remember(path, state.query) { SearchHit.of(path, state.query) }) { pick(path) }
                        }
                    }
                }
                if (state.searching) Column(Modifier.align(Alignment.TopCenter).padding(top = 4.dp)) { GradientSpinner(12.dp) }
            }
        }
    }
}
