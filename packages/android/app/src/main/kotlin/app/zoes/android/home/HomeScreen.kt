package app.zoes.android.home

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zoes.android.R
import app.zoes.android.design.ConnectionBanner
import app.zoes.android.design.DitherBackground
import app.zoes.android.design.EmptyState
import app.zoes.android.design.HitTarget
import app.zoes.android.design.LocalBackdrop
import app.zoes.android.design.LocalToasts
import app.zoes.android.design.ProjectIcon
import app.zoes.android.design.RowSeparator
import app.zoes.android.design.ZIcon
import app.zoes.android.design.Zoes
import app.zoes.android.design.backdrop
import app.zoes.android.design.fades
import app.zoes.android.design.rememberBackdrop
import app.zoes.android.design.rememberHaptics
import app.zoes.android.design.rememberReachability
import app.zoes.android.pairing.EndedBackdrop
import app.zoes.android.pairing.EndedView
import app.zoes.client.DaemonError
import app.zoes.domain.Dither
import app.zoes.domain.HomeGroup
import app.zoes.domain.HomeRow
import app.zoes.domain.HomeScope
import app.zoes.domain.RECENT_SHOWN
import app.zoes.domain.homeGroups
import app.zoes.domain.scopeChoices
import app.zoes.stores.GitStore
import app.zoes.stores.HostModel
import app.zoes.stores.HostState
import app.zoes.stores.Reachability
import app.zoes.stores.startingRows
import app.zoes.wire.Caps
import app.zoes.wire.Scope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun HomeScreen(
    host: HostModel,
    hosts: List<HostModel>,
    onSelect: (String) -> Unit,
    onOpen: (String) -> Unit,
    onNew: (project: String?) -> Unit,
    onLaunch: (String) -> Unit,
    onPair: () -> Unit,
    onSettings: () -> Unit,
    onPullRequests: (project: String) -> Unit,
) {
    val colors = Zoes.colors
    val state by host.state.collectAsState()
    val reach = rememberReachability(state)
    // The list shows, connected or not: it was live here, or the user asked for what was saved.
    var showsSaved by rememberSaveable(host.id) { mutableStateOf(false) }
    LaunchedEffect(state.online) { if (state.online) showsSaved = true }

    Box(Modifier.fillMaxSize().background(colors.bg)) {
        if (reach.isFinal) EndedBackdrop(reach) else DitherBackground(Dither.home(colors.dark), Modifier.fillMaxWidth().height(420.dp))
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            HomeBar(host, hosts, onSelect, onPair, onSettings)
            when {
                reach.isFinal -> EndedView(host, reach)
                state.loaded && (state.online || showsSaved) -> Sessions(host, state, reach, onOpen, onNew, onLaunch, onPullRequests)
                else -> FirstLoad(host, state, onShowSaved = if (state.loaded) ({ showsSaved = true }) else null)
            }
        }
    }
}

@Composable
private fun Sessions(
    host: HostModel,
    state: HostState,
    reach: Reachability,
    onOpen: (String) -> Unit,
    onNew: (project: String?) -> Unit,
    onLaunch: (String) -> Unit,
    onPullRequests: (project: String) -> Unit,
) {
    val machine = host.credentials.machineName
    val search = rememberTextFieldState()
    val query = search.text.toString().trim()
    var project by rememberSaveable(host.id) { mutableStateOf<String?>(null) }
    var threads by rememberSaveable(host.id) { mutableStateOf(false) }
    val prefs = LocalContext.current.getSharedPreferences("home", Context.MODE_PRIVATE)
    var byProject by remember { mutableStateOf(prefs.getBoolean("byProject", false)) }
    var allRecent by rememberSaveable(host.id, project, threads, byProject) { mutableStateOf(false) }
    var closing by remember { mutableStateOf<HomeRow?>(null) }
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            delay(30_000)
            value = System.currentTimeMillis()
        }
    }
    val choices = remember(state.agents) { scopeChoices(state.agents) }
    val picked = if (threads) HomeScope.Threads else project?.let(HomeScope::Project) ?: HomeScope.All
    val scope = picked.takeIf { choices.any { choice -> choice.scope == it } } ?: HomeScope.All
    val scoped = state.projects.firstOrNull { it.name == (scope as? HomeScope.Project)?.name }?.path
    val launches by host.launches.all.collectAsState()
    val starting = remember(launches, state.projects) { startingRows(launches, state.projects) }
    val groups = remember(state.agents, state.requests, query, scope, now, byProject, starting) { homeGroups(state.agents, state.requests, query, scope, now, byProject, starting) }
    val stale = reach != Reachability.ONLINE && reach != Reachability.CONNECTING

    val refreshes = rememberCoroutineScope()
    val toasts = LocalToasts.current
    var refreshing by remember { mutableStateOf(false) }
    val backdrop = rememberBackdrop()
    val list = rememberLazyListState()
    val focus = LocalFocusManager.current
    LaunchedEffect(list.isScrollInProgress) { if (list.isScrollInProgress) focus.clearFocus() }

    PullToRefreshBox(refreshing, onRefresh = {
        refreshing = true
        refreshes.launch {
            try {
                host.refresh()
            } catch (e: DaemonError) {
                if (host.state.value.online) toasts.show("Couldn't refresh · ${e.message}")
            }
            refreshing = false
        }
    }, Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize().backdrop(backdrop), list, PaddingValues(bottom = 120.dp)) {
            item("title") {
                HomeTitle(scope, choices, byProject, onScope = {
                    threads = it == HomeScope.Threads
                    project = (it as? HomeScope.Project)?.name
                }, onGroup = {
                    byProject = it
                    prefs.edit().putBoolean("byProject", it).apply()
                }, onPullRequests = scoped?.takeIf { state.hello?.has(Caps.GH) == true }?.let { { onPullRequests(it) } })
            }
            item("link") { ConnectionBanner(state, machine, host::retry, host::cancelRetry, Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp)) }
            groups.forEach { group ->
                item("head-${group.kind}-${group.title}") { FlatHeader(group, Modifier.animateItem()) }
                itemsIndexed(group.starting, key = { _, row -> "launch-${row.id}" }) { i, row ->
                    Box(Modifier.animateItem()) {
                        LaunchingRow(row, onOpen = { onLaunch(row.id) }, onRetry = { host.launches.retry(row.id) }, onDismiss = { host.launches.forget(row.id) })
                        if (i > 0) RowSeparator(inset = FlatRow.textInset)
                    }
                }
                rows(
                    group, host.git, all = allRecent, stale = stale, onOpen = onOpen, onAll = { allRecent = true },
                    onClose = if (state.online && state.may(Scope.DRIVE)) ({ closing = it }) else null,
                    answer = if (state.may(Scope.APPROVE)) ({ id, decision -> host.resolve(id, decision) }) else null,
                )
            }
            if (groups.isEmpty()) item("empty") { Empty(searching = query.isNotEmpty(), noProjects = state.projects.isEmpty(), Modifier.padding(vertical = 32.dp)) }
        }
        CompositionLocalProvider(LocalBackdrop provides backdrop) {
            HomeDock(search, canStart = !stale && state.may(Scope.SPAWN), { onNew(scoped) }, Modifier.align(Alignment.BottomCenter))
        }
    }
    closing?.let { CloseDialog(host, it, onDone = { closing = null }) }
}

private fun LazyListScope.rows(
    group: HomeGroup,
    git: GitStore,
    all: Boolean,
    stale: Boolean,
    onOpen: (String) -> Unit,
    onAll: () -> Unit,
    onClose: ((HomeRow) -> Unit)?,
    answer: (suspend (requestId: String, decision: String) -> Unit)?,
) {
    val cut = group.kind == HomeGroup.Kind.RECENT && !all && group.rows.size > RECENT_SHOWN
    itemsIndexed(if (cut) group.rows.take(RECENT_SHOWN) else group.rows, key = { _, row -> row.id }) { i, row ->
        Box(Modifier.animateItem()) {
            SwipeToClose(enabled = onClose != null, onClose = { onClose?.invoke(row) }) {
                SessionRow(row, git, stale, onOpen = { onOpen(row.id) }, answer = answer)
            }
            if (i > 0 || group.starting.isNotEmpty()) RowSeparator(inset = FlatRow.textInset)
        }
    }
    if (cut) {
        item("more") {
            Box(Modifier.fillMaxWidth().heightIn(min = HitTarget).fades(onClick = onAll), contentAlignment = Alignment.Center) {
                Text("Show all ${group.rows.size}", style = Zoes.subheadline, color = Zoes.colors.text2)
            }
        }
    }
}

@Composable
private fun FlatHeader(group: HomeGroup, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().padding(start = FlatRow.margin, end = FlatRow.margin, top = 26.dp, bottom = 6.dp).semantics(mergeDescendants = true) { heading() },
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        if (group.kind == HomeGroup.Kind.PROJECT) ProjectIcon(group.title, 16.dp, Modifier.align(Alignment.CenterVertically))
        Text(group.title, fontSize = 20.sp, lineHeight = 25.sp, fontWeight = FontWeight.SemiBold, color = Zoes.colors.text, modifier = Modifier.alignByBaseline())
        Text("${group.count}", style = Zoes.subheadline, color = Zoes.colors.text3, modifier = Modifier.alignByBaseline())
    }
}

@Composable
private fun Empty(searching: Boolean, noProjects: Boolean, modifier: Modifier = Modifier) {
    if (!searching && noProjects) return EmptyState("No projects yet", modifier, detail = "Add a project on your machine to start sessions here.")
    if (!searching) return EmptyState("No sessions yet", modifier, detail = "Start one with the button below.")
    Column(modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp), Alignment.CenterHorizontally) {
        ZIcon(R.drawable.ic_search, tint = Zoes.colors.text3, size = 26.dp, modifier = Modifier.padding(bottom = 6.dp))
        Text("No matching sessions", style = Zoes.headline, color = Zoes.colors.text)
        Text("Try a title, project, branch or agent.", style = Zoes.subheadline, color = Zoes.colors.text2, textAlign = TextAlign.Center)
    }
}

@Composable
private fun CloseDialog(host: HostModel, row: HomeRow, onDone: () -> Unit) {
    val colors = Zoes.colors
    val haptics = rememberHaptics()
    val toasts = LocalToasts.current
    val scope = rememberCoroutineScope()
    AlertDialog(
        onDismissRequest = onDone,
        containerColor = colors.surface,
        title = { Text("Close ${row.title}?", style = Zoes.headline, color = colors.text) },
        text = { Text("The agent and its terminal end.", style = Zoes.callout, color = colors.text2) },
        confirmButton = {
            TextButton(onClick = {
                scope.launch {
                    try {
                        host.close(row.id)
                    } catch (e: DaemonError) {
                        haptics.warning()
                        toasts.show(e.message ?: "The session didn't close")
                    }
                    onDone()
                }
            }) { Text("Close Session", style = Zoes.headline, color = colors.red) }
        },
        dismissButton = { TextButton(onClick = onDone) { Text("Cancel", style = Zoes.callout, color = colors.text) } },
    )
}
