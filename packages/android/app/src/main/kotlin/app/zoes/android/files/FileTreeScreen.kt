package app.zoes.android.files

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.zoes.android.R
import app.zoes.android.design.CardRow
import app.zoes.android.design.CircleButton
import app.zoes.android.design.GradientSpinner
import app.zoes.android.design.LocalBackdrop
import app.zoes.android.design.LocalToasts
import app.zoes.android.design.MenuItem
import app.zoes.android.design.MenuSection
import app.zoes.android.design.Mood
import app.zoes.android.design.NoticeBar
import app.zoes.android.design.Refreshable
import app.zoes.android.design.TopBar
import app.zoes.android.design.ZIcon
import app.zoes.android.design.ZMenu
import app.zoes.android.design.Zoes
import app.zoes.android.design.backdrop
import app.zoes.android.design.fades
import app.zoes.android.design.floating
import app.zoes.android.design.glass
import app.zoes.android.design.reduceMotion
import app.zoes.android.design.rememberBackdrop
import app.zoes.android.design.rememberHaptics
import app.zoes.android.shell.Route
import app.zoes.domain.FileText
import app.zoes.stores.ChatTarget
import app.zoes.stores.FileFilter
import app.zoes.stores.FileRow
import app.zoes.stores.GitLetter
import app.zoes.stores.HostModel
import app.zoes.stores.chatTarget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A tree's folders and files, opened one folder at a time, with git's letters; `dir` is the folder a link named. */
@Composable
fun FileTreeScreen(host: HostModel, tree: String, dir: String, chat: String?, onBack: () -> Unit, onOpen: (Route) -> Unit) {
    val colors = Zoes.colors
    val state by host.state.collectAsState()
    val model by host.files.tree(tree).collectAsState()
    val context = LocalContext.current
    val prefs = remember { FilesPrefs(context) }
    val toasts = LocalToasts.current
    val haptics = rememberHaptics()
    val handoff = rememberHandoff(host, tree, chat, onOpen)
    val target = remember(state.agents, state.projects, tree, chat) { state.chatTarget(tree, chat) }
    var options by remember { mutableStateOf(false) }
    var searching by rememberSaveable { mutableStateOf(false) }
    // The route's folder is opened once per screen, so coming back keeps what the reader folded.
    var revealed by rememberSaveable { mutableStateOf(false) }
    var scrolled by rememberSaveable { mutableStateOf(false) }
    DisposableEffect(host, tree) {
        host.git.show(tree)
        onDispose { host.git.hide(tree) }
    }
    LaunchedEffect(host, tree) {
        host.files.filter(prefs.filter)
        if (!revealed) {
            revealed = true
            host.files.reveal(tree, dir)
        }
        host.files.open(tree)
    }
    fun filter(next: FileFilter) {
        prefs.filter = next
        host.files.filter(next)
    }
    fun copy(path: String) {
        context.copy(path)
        haptics.success()
        toasts.show("Copied path")
    }
    val project = state.projects.firstOrNull { p -> p.path == tree || p.worktrees.any { it.path == tree } }
    val subtitle = project?.let { p -> listOf(p.name, p.worktrees.firstOrNull { it.path == tree }?.branch.orEmpty()).filter { it.isNotEmpty() }.joinToString(" · ") }
    val rows by produceState<List<FileRow>?>(null, model) { value = withContext(Dispatchers.Default) { model.rows } }
    Column(Modifier.fillMaxSize().background(colors.bg).statusBarsPadding()) {
        TopBar("Files", onBack, subtitle = subtitle ?: FileText.home(tree)) {
            Box {
                CircleButton(R.drawable.ic_filter_lines, "Options", { options = !options }, ghost = true)
                val shown = model.filter
                ZMenu(
                    options, { options = false },
                    listOf(
                        MenuSection(
                            listOf(
                                MenuItem("Show Ignored Files", R.drawable.ic_eye, checked = !shown.hideIgnored) { filter(shown.copy(hideIgnored = !shown.hideIgnored)) },
                                MenuItem("Show Dotfiles", R.drawable.ic_status_todo, checked = !shown.hideDotfiles) { filter(shown.copy(hideDotfiles = !shown.hideDotfiles)) },
                            ),
                        ),
                        MenuSection(
                            listOf(
                                MenuItem("Copy Folder Path", R.drawable.ic_copy) { copy(tree) },
                                MenuItem("Refresh", R.drawable.ic_reload) { host.files.open(tree) },
                            ),
                        ),
                    ),
                )
            }
        }
        val failure = model.failure
        val shown = rows
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                failure != null && !model.loaded -> FilesState("Can't show these files", mood = Mood.STUCK, detail = failure, action = "Try Again") { host.files.open(tree) }
                !model.loaded || shown == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { GradientSpinner(18.dp) }
                shown.isEmpty() -> FilesState("No files", detail = "Hidden files aren't shown.".takeIf { model.filter.hideIgnored || model.filter.hideDotfiles })
                else -> {
                    val list = rememberLazyListState()
                    val still = reduceMotion()
                    val backdrop = rememberBackdrop()
                    val at = if (dir.isEmpty() || scrolled || FileText.folder(dir) !in model.files.listings) -1 else shown.indexOfFirst { it.path == dir }
                    LaunchedEffect(at) {
                        if (at >= 0) {
                            list.scrollToItem(at)
                            scrolled = true
                        }
                    }
                    Refreshable({ host.files.open(tree) }, Modifier.fillMaxSize().backdrop(backdrop)) {
                        LazyColumn(Modifier.fillMaxSize(), list, PaddingValues(start = 16.dp, end = 16.dp, bottom = 100.dp)) {
                            itemsIndexed(shown, key = { _, row -> row.path }) { i, row ->
                                CardRow(first = i == 0, last = i == shown.lastIndex, modifier = if (still) Modifier else Modifier.animateItem()) {
                                    var menu by remember { mutableStateOf(false) }
                                    Box(Modifier.padding(top = if (i == 0) 4.dp else 0.dp, bottom = if (i == shown.lastIndex) 4.dp else 0.dp)) {
                                        FileTreeRow(
                                            row, count = model.files.listings[row.path]?.size.takeIf { row.entry.dir },
                                            onClick = {
                                                if (row.entry.dir) {
                                                    haptics.tap()
                                                    host.files.toggle(tree, row.path)
                                                } else {
                                                    onOpen(Route.File(host.id, tree, row.path, chat = chat))
                                                }
                                            },
                                            onHold = { menu = true },
                                            onRetry = { host.files.list(tree, row.path) },
                                        )
                                        if (menu) {
                                            val items = listOfNotNull(
                                                if (row.entry.dir) null else MenuItem("Open", R.drawable.ic_file) { onOpen(Route.File(host.id, tree, row.path, chat = chat)) },
                                                if (target == ChatTarget.None) null else MenuItem("Mention in Chat", R.drawable.ic_comment) { handoff.hand(Handoff.Mention(row.path)) },
                                                MenuItem("Copy Path", R.drawable.ic_copy) { copy(FileText.absolute(tree, row.path)) },
                                                MenuItem("Copy Relative Path", R.drawable.ic_copy) { copy(row.path) },
                                                row.entry.git?.let { MenuItem(GitLetter.word(it), enabled = false) },
                                            )
                                            ZMenu(true, { menu = false }, listOf(MenuSection(items)))
                                        }
                                    }
                                }
                            }
                        }
                    }
                    CompositionLocalProvider(LocalBackdrop provides backdrop) {
                        Column(Modifier.align(Alignment.BottomCenter).navigationBarsPadding()) {
                            NoticeBar(handoff.notice)
                            Row(
                                Modifier.align(Alignment.CenterHorizontally).padding(horizontal = 16.dp, vertical = 8.dp).widthIn(max = 560.dp).fillMaxWidth()
                                    .floating(CircleShape).glass(CircleShape).fades { searching = true }.heightIn(min = 50.dp).padding(horizontal = 16.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                ZIcon(R.drawable.ic_search, tint = colors.text3, size = 17.dp)
                                Text("Go to file", style = Zoes.subheadline, color = colors.text3)
                            }
                        }
                    }
                }
            }
        }
    }
    if (searching) GoToFileSheet(host, tree, { searching = false }) { onOpen(Route.File(host.id, tree, it, chat = chat)) }
}
