package app.zoes.android.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import app.zoes.android.chat.ChatScreen
import app.zoes.android.chat.SubAgentScreen
import app.zoes.android.design.Detent
import app.zoes.android.design.LocalToasts
import app.zoes.android.design.Sheet
import app.zoes.android.design.ToastHost
import app.zoes.android.design.Zoes
import app.zoes.android.design.rememberToasts
import app.zoes.android.files.FilePreviewScreen
import app.zoes.android.files.FileTreeScreen
import app.zoes.android.git.ChangesScreen
import app.zoes.android.git.CommitScreen
import app.zoes.android.git.DiffScreen
import app.zoes.android.git.HistoryScreen
import app.zoes.android.github.PullRequestScreen
import app.zoes.android.github.PullRequestsScreen
import app.zoes.android.github.ReviewThreadsScreen
import app.zoes.android.home.HomeScreen
import app.zoes.android.newsession.NewSessionScreen
import app.zoes.android.pairing.EndedActions
import app.zoes.android.pairing.LocalEndedActions
import app.zoes.android.pairing.PairingView
import app.zoes.android.settings.MachineScreen
import app.zoes.android.settings.SettingsScreen
import app.zoes.stores.AppModel
import app.zoes.stores.HostModel
import app.zoes.wire.DiffAt

/**
 * The one place a `Route` meets a screen. With no machine paired the app is its pairing flow, and pairing another is a
 * sheet over it; `incoming` is a pairing link the system handed over, shown once.
 */
@Composable
fun RootView(app: AppModel, incoming: String?, onIncomingShown: () -> Unit) {
    val nav = rememberNavigator()
    val toasts = rememberToasts()
    val hosts by app.hosts.collectAsState()
    val ended = remember(app, nav) {
        EndedActions(
            pairAgain = { nav.pairing = Route.Pair(knownHost = it.credentials.host, request = System.nanoTime()) },
            forget = {
                app.forget(it.id)
                nav.forget(it.id)
            },
            restart = { app.restart(it.id) },
        )
    }

    LaunchedEffect(incoming) {
        if (incoming != null) {
            nav.pairing = Route.Pair(incoming, request = System.nanoTime())
            onIncomingShown()
        }
    }
    CompositionLocalProvider(LocalToasts provides toasts, LocalEndedActions provides ended) {
        Box(Modifier.fillMaxSize().background(Zoes.colors.bg)) {
            if (hosts.isEmpty()) {
                LaunchedEffect(Unit) { nav.reset() }
                key(nav.pairing) {
                    PairingView(app, nav.pairing?.link, nav.pairing?.knownHost, intro = true, onPaired = { nav.pairing = null })
                }
            } else {
                Screens(app, nav)
                nav.pairing?.let { pairing ->
                    Sheet(onDismiss = { nav.pairing = null }, detent = Detent.Large, fill = Zoes.colors.bg, grabber = false) { close ->
                        key(pairing) { PairingView(app, pairing.link, pairing.knownHost, intro = false, onPaired = close) }
                    }
                }
            }
            ToastHost(Modifier.align(Alignment.BottomCenter).navigationBarsPadding())
        }
    }
}

@Composable
private fun Screens(app: AppModel, nav: Navigator) {
    val hosts by app.hosts.collectAsState()
    val selected by app.selected.collectAsState()
    val saved = rememberScreenStates(nav.stack.map(Route::encoded))
    val pairing = { nav.pairing = Route.Pair(request = System.nanoTime()) }
    val chats = nav.stack.filterIsInstance<Route.Chat>()
    LaunchedEffect(hosts, chats) { hosts.forEach { host -> host.keepChats(chats.filter { it.hostId == host.id }.map { it.agentId }.toSet()) } }

    StackHost(nav) { route ->
        saved.SaveableStateProvider(route.encoded()) {
            when (route) {
                is Route.Chat -> when (val on = app.host(route.hostId)) {
                    null -> LaunchedEffect(route) { nav.pop() }
                    // A machine dialed again is a new host, so the screen binds to it afresh.
                    else -> key(on) {
                        ChatScreen(on, route.agentId, onBack = { nav.pop() }, onOpen = nav::open)
                    }
                }
                is Route.SubAgent -> when (val on = app.host(route.hostId)) {
                    null -> LaunchedEffect(route) { nav.pop() }
                    else -> key(on) {
                        SubAgentScreen(
                            on, route.agentId, route.callId, onBack = { nav.pop() },
                            // The chat is on the stack under its sub-agents.
                            onShowInChat = {
                                on.chat(route.agentId).reveal(route.callId)
                                while (nav.top is Route.SubAgent) nav.pop()
                            },
                            onOpen = nav::open,
                        )
                    }
                }
                is Route.NewSession -> when (val on = app.host(route.hostId)) {
                    null -> LaunchedEffect(route) { nav.pop() }
                    else -> key(on) { NewSessionScreen(on, hosts, route, onBack = { nav.pop() }, onStarted = { hostId, agentId -> nav.replace(Route.Chat(hostId, agentId)) }) }
                }
                is Route.Machine -> when (val on = app.host(route.hostId)) {
                    null -> LaunchedEffect(route) { nav.pop() }
                    else -> MachineScreen(app, on, onBack = { nav.pop() }, onForgot = nav::forget)
                }
                Route.Settings -> SettingsScreen(app, onBack = { nav.pop() }, onMachine = { nav.push(Route.Machine(it)) }, onPair = pairing, onForgot = nav::forget)
                is Route.Changes -> when (val on = app.host(route.hostId)) {
                    null -> LaunchedEffect(route) { nav.pop() }
                    else -> ChangesScreen(
                        on, route.tree, onBack = { nav.pop() },
                        onHistory = { nav.push(Route.History(on.id, route.tree)) },
                        onDiff = { path, at -> nav.push(Route.Diff(on.id, route.tree, path, at, route.chat)) },
                    )
                }
                is Route.Diff -> when (val on = app.host(route.hostId)) {
                    null -> LaunchedEffect(route) { nav.pop() }
                    else -> DiffScreen(on, route.tree, route.path, route.at, route.chat, onBack = { nav.pop() }, onOpen = nav::open)
                }
                is Route.History -> when (val on = app.host(route.hostId)) {
                    null -> LaunchedEffect(route) { nav.pop() }
                    else -> HistoryScreen(on, route.tree, onBack = { nav.pop() }, onCommit = { nav.push(Route.Commit(on.id, route.tree, it)) })
                }
                is Route.Commit -> when (val on = app.host(route.hostId)) {
                    null -> LaunchedEffect(route) { nav.pop() }
                    else -> CommitScreen(
                        on, route.tree, route.sha, onBack = { nav.pop() },
                        onFile = { nav.push(Route.Diff(on.id, route.tree, it, DiffAt.Commit(route.sha))) },
                    )
                }
                is Route.PullRequest -> OnHost(app, nav, route, route.hostId) {
                    PullRequestScreen(it, route.tree, route.chat, onBack = { nav.pop() }, onOpen = nav::open)
                }
                is Route.ReviewThreads -> OnHost(app, nav, route, route.hostId) {
                    ReviewThreadsScreen(it, route.tree, route.chat, onBack = { nav.pop() }, onOpen = nav::open)
                }
                is Route.PullRequests -> OnHost(app, nav, route, route.hostId) {
                    PullRequestsScreen(it, route.project, onBack = { nav.pop() }, onOpen = nav::open)
                }
                is Route.Files -> OnHost(app, nav, route, route.hostId) {
                    FileTreeScreen(it, route.tree, route.dir, route.chat, onBack = { nav.pop() }, onOpen = nav::open)
                }
                is Route.File -> OnHost(app, nav, route, route.hostId) {
                    FilePreviewScreen(it, route.tree, route.path, route.line, route.chat, onBack = { nav.pop() }, onOpen = nav::open)
                }
                Route.Home, is Route.Pair -> app.host(selected)?.let { host ->
                    HomeScreen(
                        host, hosts,
                        onSelect = app::select,
                        onOpen = { nav.push(Route.Chat(host.id, it)) },
                        onNew = { nav.push(Route.NewSession(host.id, project = it)) },
                        onLaunch = { nav.push(Route.NewSession(host.id, project = host.launches.all.value[it]?.plan?.spec?.project, launch = it)) },
                        onPair = pairing,
                        onSettings = { nav.push(Route.Settings) },
                        onPullRequests = { nav.push(Route.PullRequests(host.id, it)) },
                    )
                }
            }
        }
    }
}

/** A screen of one machine, gone back from once that machine is forgotten. */
@Composable
private fun OnHost(app: AppModel, nav: Navigator, route: Route, hostId: String, content: @Composable (HostModel) -> Unit) {
    when (val on = app.host(hostId)) {
        null -> LaunchedEffect(route) { nav.pop() }
        else -> content(on)
    }
}
