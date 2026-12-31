package app.zoes.android.git

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.zoes.android.R
import app.zoes.android.design.DitherBackground
import app.zoes.android.design.EmptyState
import app.zoes.android.design.GradientSpinner
import app.zoes.android.design.HitTarget
import app.zoes.android.design.LocalBackdrop
import app.zoes.android.design.MenuItem
import app.zoes.android.design.MenuSection
import app.zoes.android.design.Motion
import app.zoes.android.design.RowSeparator
import app.zoes.android.design.StaleStrip
import app.zoes.android.design.ZIcon
import app.zoes.android.design.ZMenu
import app.zoes.android.design.Zoes
import app.zoes.android.design.backdrop
import app.zoes.android.design.glass
import app.zoes.android.design.pressable
import app.zoes.android.design.reduceMotion
import app.zoes.android.design.rememberBackdrop
import app.zoes.android.design.rememberHaptics
import app.zoes.android.design.rememberReachability
import app.zoes.android.design.rowPress
import app.zoes.android.files.copy
import app.zoes.android.home.FlatRow
import app.zoes.diff.ChangeLine
import app.zoes.diff.ChangeRow
import app.zoes.diff.ChangeSection
import app.zoes.diff.GitText
import app.zoes.diff.changeLines
import app.zoes.diff.changeRows
import app.zoes.diff.filterFiles
import app.zoes.domain.Dither
import app.zoes.stores.HostModel
import app.zoes.stores.TreeChanges
import app.zoes.wire.Caps
import app.zoes.wire.DiffAt
import app.zoes.wire.GitFile
import kotlinx.coroutines.launch

/**
 * A tree's uncommitted changes, staged from the list and committed under it, or what it committed since another branch.
 * The files are a lazy list of fixed-height rows.
 */
@Composable
fun ChangesScreen(host: HostModel, tree: String, onBack: () -> Unit, onHistory: () -> Unit, onDiff: (path: String, at: DiffAt) -> Unit) {
    val colors = Zoes.colors
    val git = host.git
    val state by host.state.collectAsState()
    val changes by remember(git, tree) { git.changes(tree) }.collectAsState()
    val reach = rememberReachability(state)
    var asTree by rememberFlag("changes.tree", false)
    var picked by rememberText("compare.$tree")
    var comparing by rememberSaveable { mutableStateOf(false) }
    var choosing by rememberSaveable { mutableStateOf(false) }
    var folded by rememberSaveable { mutableStateOf(listOf<String>()) }
    var selection by rememberSaveable { mutableStateOf<List<String>?>(null) }
    var finding by rememberSaveable { mutableStateOf(false) }
    val filter = rememberTextFieldState()
    var discarding by remember { mutableStateOf<List<String>?>(null) }
    var slides by remember { mutableStateOf(false) }
    val swiped = remember { SwipeOpen() }
    val list = rememberLazyListState()
    val compareList = rememberLazyListState()
    val haptics = rememberHaptics()
    val still = reduceMotion()
    val scope = rememberCoroutineScope()
    val online = state.online
    val against = if (state.hello?.has(Caps.COMPARE) == true) picked ?: changes.head?.base else null
    val compares = comparing && against != null

    DisposableEffect(git, tree) {
        git.show(tree)
        onDispose { git.hide(tree) }
    }

    fun stage(paths: List<String>, staged: Boolean) {
        if (paths.isEmpty()) return
        haptics.tap()
        selection = selection?.let { emptyList() }
        slides = !still && paths.size <= 20
        git.launch { stage(tree, paths, staged) }
        // Else a list at its top row follows that row to the section it goes to.
        list.requestScrollToItem(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset)
    }

    fun toggleSelecting() {
        swiped.row = null
        selection = if (selection == null) emptyList() else null
    }

    BackHandler(finding && !compares) {
        finding = false
        filter.clearText()
    }
    BackHandler(selection != null, ::toggleSelecting)

    val collapseAt = with(LocalDensity.current) { 40.dp.toPx() }
    val collapsed by remember(compares) {
        val shown = if (compares) compareList else list
        derivedStateOf { shown.firstVisibleItemIndex > 0 || shown.firstVisibleItemScrollOffset > collapseAt }
    }
    // Selecting files or comparing takes the composer away; what was typed waits for it.
    val composer = rememberSaveableStateHolder()
    val backdrop = rememberBackdrop()
    var barHeight by remember { mutableIntStateOf(0) }
    val barRoom = with(LocalDensity.current) { barHeight.toDp() }
    val unread = changes.head == null && !changes.loading && (!online || changes.error != null)

    Box(Modifier.fillMaxSize().background(colors.bg)) {
        if (!unread) DitherBackground(Dither.home(colors.dark), Modifier.fillMaxWidth().height(330.dp).alpha(if (colors.dark) 0.45f else 0.6f))
        Column(Modifier.fillMaxSize()) {
            val asOf = remember(reach, state.offlineSince) { state.staleAsOf(System.currentTimeMillis()) }.takeIf { changes.head != null }
            // The stale strip's tint runs up behind the bar and the status bar.
            Column(Modifier.background(if (asOf == null) Color.Transparent else colors.amberBackground).statusBarsPadding()) {
                val titled by animateFloatAsState(if (collapsed || changes.head == null) 1f else 0f, Motion.easeOut(200), label = "title")
                GitBar(onBack, trailing = {
                    if (changes.head != null) Actions(
                        finding.takeIf { !compares && changes.files.isNotEmpty() },
                        onFind = {
                            finding = !finding
                            if (!finding) filter.clearText()
                        },
                    ) {
                        buildList {
                            if (!compares) add(
                                MenuSection(
                                    listOf(
                                        MenuItem("Show as Tree", R.drawable.ic_list_tree, checked = asTree) {
                                            slides = false
                                            asTree = !asTree
                                        },
                                        MenuItem("Select Files", R.drawable.ic_circle_check) { toggleSelecting() },
                                    ),
                                ),
                            )
                            if (against != null) add(
                                MenuSection(
                                    listOfNotNull(
                                        if (compares) MenuItem("Uncommitted Changes", R.drawable.ic_diff_multiple) { comparing = false }
                                        else MenuItem("Compare with $against", R.drawable.ic_diff_split) { comparing = true },
                                        MenuItem("Compare with…", R.drawable.ic_branch) { choosing = true },
                                        MenuItem("Compare with the Base", R.drawable.ic_discard) { picked = null }.takeIf { picked != null },
                                    ),
                                ),
                            )
                            add(MenuSection(listOf(MenuItem("History", R.drawable.ic_clock) { onHistory() })))
                        }
                    }
                }) { BarTitle(if (compares) "vs $against" else "Changes", Modifier.alpha(titled).then(if (titled == 0f) Modifier.clearAndSetSemantics {} else Modifier)) }
                if (asOf != null) StaleStrip(host.credentials.machineName, asOf)
            }
            if (finding && !compares) FilterField("Filter files", filter)

            Box(Modifier.weight(1f).fillMaxWidth()) {
                when {
                    unread -> EmptyPane(
                        if (!online) "Can't reach ${host.credentials.machineName}" else "Couldn't read the changes",
                        if (!online) R.drawable.ic_wifi_off else R.drawable.ic_warning,
                        detail = changes.error.takeIf { online },
                        retry = {
                            git.dismissError(tree)
                            git.launch { refresh(tree) }
                        },
                    )
                    compares -> CompareList(host, tree, against, compareList, onMissing = { picked = null }, onOpen = { onDiff(it, DiffAt.Base(against)) })
                    else -> {
                        var refreshing by remember { mutableStateOf(false) }
                        val focus = LocalFocusManager.current
                        LaunchedEffect(list.isScrollInProgress) {
                            if (list.isScrollInProgress) {
                                focus.clearFocus()
                                swiped.row = null
                            }
                        }
                        PullToRefreshBox(refreshing, onRefresh = {
                            refreshing = true
                            scope.launch {
                                git.refresh(tree)
                                refreshing = false
                            }
                        }, Modifier.fillMaxSize()) {
                            val query = filter.text.toString().trim()
                            val matching = remember(changes.files, query) { filterFiles(changes.files, query) }
                            val lines = remember(matching, asTree, folded) { changeLines(changeRows(matching, asTree, folded.toSet())) }
                            LazyColumn(Modifier.fillMaxSize().backdrop(backdrop), list, PaddingValues(bottom = barRoom + 24.dp)) {
                                val head = changes.head
                                if (head != null) {
                                    item("title") { ChangesTitle("Changes", head.totals.files, head.totals.added, head.totals.removed) }
                                    item("branch") {
                                        BranchBar(git, tree, changes, enabled = online, onHistory, Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp))
                                    }
                                } else if (changes.loading) {
                                    item("reading") { Reading("Reading changes…", Modifier.padding(top = 24.dp)) }
                                }
                                changes.error?.let { error ->
                                    item("error") { ErrorRow(error, { git.dismissError(tree) }, Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp)) }
                                }
                                if (head != null && lines.isEmpty()) item("empty") {
                                    if (changes.files.isEmpty()) EmptyState("No changes", Modifier.padding(top = 70.dp, start = 32.dp, end = 32.dp), detail = "Edits in this worktree show up here.")
                                    else EmptyState("No matching files", Modifier.padding(top = 70.dp, start = 32.dp, end = 32.dp), detail = "Try a file or folder name.")
                                }
                                items(lines, key = { it.slot }, contentType = { it.row.javaClass }) { line ->
                                    Line(
                                        line, changes, matching.takeIf { query.isNotEmpty() }, asTree, online, selection, swiped, slides,
                                        onFold = { key ->
                                            slides = false
                                            folded = if (key in folded) folded - key else folded + key
                                        },
                                        onStage = ::stage,
                                        onStageAll = { section ->
                                            haptics.tap()
                                            slides = false
                                            git.launch { stageAll(tree, section) }
                                        },
                                        onDiscard = { discarding = it },
                                        onPick = { key -> selection = selection?.let { if (key in it) it - key else it + key } },
                                        onOpen = { file, section -> onDiff(file.path, if (section == ChangeSection.STAGED) DiffAt.Staged else DiffAt.Working) },
                                    )
                                }
                                if (changes.nextCursor != null) item("more") {
                                    LaunchedEffect(changes.nextCursor, changes.loading) {
                                        if (!changes.loading && changes.error == null) git.launch { loadMore(tree) }
                                    }
                                    Box(Modifier.fillMaxWidth().padding(vertical = 16.dp), Alignment.Center) { GradientSpinner(18.dp) }
                                }
                            }
                        }
                    }
                }
                if (!compares && changes.head != null) {
                    CompositionLocalProvider(LocalBackdrop provides backdrop) {
                        val bar = Modifier.align(Alignment.BottomCenter).onSizeChanged { barHeight = it.height }.imePadding()
                        val picks = selection
                        if (picks != null) SelectionBar(picks, online, ::toggleSelecting, ::stage, { discarding = it }, bar)
                        else composer.SaveableStateProvider(tree) { CommitComposer(git, tree, changes, enabled = online, bar) }
                    }
                }
            }
        }
    }

    discarding?.let { paths ->
        Confirm(GitText.discardTitle(paths), GitText.discardFacts(paths, changes.files), "Discard", {
            selection = selection?.let { emptyList() }
            haptics.warning()
            git.launch { discard(tree, paths) }
        }, { discarding = null })
    }
    if (choosing) ComparePicker(host, tree, changes.head?.base, picked, onPick = {
        picked = it
        if (it != null) comparing = true
    }, onDismiss = { choosing = false })
}

/** The bar's glass capsule: the filter, when there are files to filter, and the menu. */
@Composable
private fun Actions(finding: Boolean?, onFind: () -> Unit, sections: () -> List<MenuSection>) {
    var open by remember { mutableStateOf(false) }
    Row(Modifier.glass(CircleShape).padding(horizontal = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        if (finding != null) Box(Modifier.size(HitTarget).pressable(onClick = onFind), contentAlignment = Alignment.Center) {
            ZIcon(if (finding) R.drawable.ic_x else R.drawable.ic_search, size = 20.dp, label = if (finding) "Stop filtering" else "Filter files")
        }
        Box {
            Box(Modifier.size(HitTarget).pressable { open = !open }, contentAlignment = Alignment.Center) {
                ZIcon(R.drawable.ic_more, size = 20.dp, label = "Options")
            }
            ZMenu(open, { open = false }, if (open) sections() else emptyList())
        }
    }
}

@Composable
fun Reading(text: String, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
        GradientSpinner(16.dp)
        Text(text, style = Zoes.body, color = Zoes.colors.text3)
    }
}

@Composable
private fun LazyItemScope.Line(
    line: ChangeLine,
    changes: TreeChanges,
    /** The files a filter left, null without one. */
    filtered: List<GitFile>?,
    inTree: Boolean,
    online: Boolean,
    selection: List<String>?,
    swiped: SwipeOpen,
    slides: Boolean,
    onFold: (String) -> Unit,
    onStage: (List<String>, Boolean) -> Unit,
    onStageAll: (ChangeSection) -> Unit,
    onDiscard: (List<String>) -> Unit,
    onPick: (String) -> Unit,
    onOpen: (GitFile, ChangeSection) -> Unit,
) {
    // `snap` rather than null: a row whose place isn't tracked until the change that moves it slides in from off screen.
    val fade = if (slides) tween<Float>(340, easing = Motion.Push) else null
    val moving = Modifier.animateItem(fade, if (slides) tween(340, easing = Motion.Push) else snap(), fade)
    val grown = LocalDensity.current.fontScale.coerceAtLeast(1f)
    when (val row = line.row) {
        is ChangeRow.Header -> {
            val section = row.section
            val count = filtered?.count(section::holds) ?: changes.count(section)
            val bulk = changes.bulk
            val going = remember(bulk) { if (bulk == null) 0 else changes.count(bulk) }
            ChangeSectionHeader(
                section, count, row.folded, if (filtered == null) GitText.stageAll(section, bulk, going) else null,
                busy = changes.busy != null || bulk != null || !online, { onFold(section.name) }, { onStageAll(section) }, moving,
            )
        }
        is ChangeRow.Folder -> Box(moving.fillMaxWidth().height(44.dp * grown)) {
            FolderRow(row.label, row.depth, row.open, { onFold(row.key) })
            if (!line.first) RowSeparator(inset = if (inTree) FlatRow.margin else FlatRow.textInset)
        }
        is ChangeRow.File -> Box(moving) {
            FileLine(row, line.slot, (if (inTree) 52.dp else 68.dp) * grown, inTree, online, selection, swiped, onStage, onDiscard, onPick, onOpen)
            if (!line.first) RowSeparator(inset = if (inTree) FlatRow.margin else FlatRow.textInset)
        }
    }
}

@Composable
private fun FileLine(
    row: ChangeRow.File,
    slot: String,
    height: Dp,
    inTree: Boolean,
    online: Boolean,
    selection: List<String>?,
    swiped: SwipeOpen,
    onStage: (List<String>, Boolean) -> Unit,
    onDiscard: (List<String>) -> Unit,
    onPick: (String) -> Unit,
    onOpen: (GitFile, ChangeSection) -> Unit,
) {
    val colors = Zoes.colors
    val file = row.file
    val staged = row.section == ChangeSection.STAGED
    var menu by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val swipes = selection == null && online
    val flat = @Composable { modifier: Modifier ->
        FlatFileRow(file.path, file.status, file.added, file.removed, modifier, binary = file.binary == true, depth = row.depth, inTree = inTree)
    }
    SwipeRow(
        slot, swiped,
        leading = SwipeAction(if (staged) "Unstage" else "Stage", if (staged) STAGED_TINT else STAGE_TINT) { onStage(listOf(file.path), !staged) }.takeIf { swipes },
        trailing = SwipeAction("Discard", colors.redBar) { onDiscard(listOf(file.path)) }.takeIf { swipes && !staged },
    ) {
        if (selection != null) {
            val on = row.key in selection
            Row(
                Modifier.fillMaxWidth().height(height).rowPress { onPick(row.key) }.semantics { selected = on },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.padding(start = FlatRow.margin)) {
                    if (on) Box(Modifier.size(22.dp).background(colors.accent, CircleShape), Alignment.Center) { ZIcon(R.drawable.ic_check, tint = colors.bg, size = 14.dp) }
                    else Box(Modifier.size(22.dp).padding(1.dp).background(colors.line2, CircleShape).padding(1.5.dp).background(colors.bg, CircleShape))
                }
                flat(Modifier.weight(1f).padding(end = FlatRow.margin))
            }
        } else {
            Row(
                Modifier.fillMaxWidth().height(height).rowPress(onLongClick = { menu = true }) { onOpen(file, row.section) },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                flat(Modifier.weight(1f))
                StageTick(GitText.split(file.path).name, staged, online, { onStage(listOf(file.path), !staged) }, Modifier.size(TICK, height))
            }
        }
        if (menu) ZMenu(
            true, { menu = false },
            listOf(
                MenuSection(
                    listOfNotNull(
                        MenuItem(if (staged) "Unstage" else "Stage", if (staged) R.drawable.ic_minus else R.drawable.ic_plus) { onStage(listOf(file.path), !staged) }
                            .takeIf { online },
                        MenuItem("Discard Changes…", R.drawable.ic_discard, destructive = true) { onDiscard(listOf(file.path)) }.takeIf { online && !staged },
                        MenuItem("Copy Path", R.drawable.ic_copy) {
                            context.copy(file.path)
                        },
                    ),
                ),
            ),
        )
    }
}

private val STAGE_TINT = Color(0xFF3D3D3A)
private val STAGED_TINT = Color(0xFF5E5E59)
