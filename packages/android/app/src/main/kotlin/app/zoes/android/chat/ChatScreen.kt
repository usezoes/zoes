package app.zoes.android.chat

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import app.zoes.android.R
import app.zoes.android.chat.composer.ChatComposer
import app.zoes.android.chat.composer.ContextCard
import app.zoes.android.chat.composer.ContextRingButton
import app.zoes.android.chat.composer.hidesKeyboard
import app.zoes.android.chat.composer.restore
import app.zoes.android.design.ConnectionBanner
import app.zoes.android.design.HitTarget
import app.zoes.android.design.LocalBackdrop
import app.zoes.android.design.Motion
import app.zoes.android.design.RingSpinner
import app.zoes.android.design.RowHeight
import app.zoes.android.design.Space
import app.zoes.android.design.ZIcon
import app.zoes.android.design.Zoes
import app.zoes.android.design.fades
import app.zoes.android.design.reduceMotion
import app.zoes.android.design.rememberBackdrop
import app.zoes.android.pairing.EndedStrip
import app.zoes.android.shell.Route
import app.zoes.android.shell.newSessionAt
import app.zoes.chat.Adapter
import app.zoes.chat.Background
import app.zoes.chat.ChatTitle
import app.zoes.chat.Composer
import app.zoes.chat.ComposerMode
import app.zoes.chat.ContextMeter
import app.zoes.chat.GoalText
import app.zoes.chat.TurnRef
import app.zoes.chat.call
import app.zoes.chat.inBackground
import app.zoes.domain.SessionText
import app.zoes.stores.HostModel
import app.zoes.wire.Caps
import app.zoes.wire.Scope

/** A sheet on what the agent keeps at, opened from the header's menu. */
private enum class WorkSheet { GOAL, BACKGROUND }

@Composable
fun ChatScreen(host: HostModel, agentId: String, onBack: () -> Unit, onOpen: (Route) -> Unit) {
    val colors = Zoes.colors
    val hostState by host.state.collectAsState()
    val store = remember(host, agentId) { host.chat(agentId) }
    val chat by store.state.collectAsState()
    val composer = remember(host, agentId) { host.composer(agentId) }
    val composerState = composer.state.collectAsState()
    val info by remember(composer) { derivedStateOf { composerState.value.info } }
    val draft = remember(composer) { TextFieldState(composer.draft) }
    val agent = hostState.agent(agentId)
    val asks = hostState.requests.filter { it.agentId == agentId }
    val provider = agent?.provider.orEmpty()
    val machine = host.credentials.machineName
    val focus = LocalFocusManager.current
    var details by remember { mutableStateOf<TurnDetails?>(null) }
    var map by remember { mutableStateOf(false) }
    var work by remember { mutableStateOf<WorkSheet?>(null) }
    val meter = agent?.let(ContextMeter::of)
    var context by remember { mutableStateOf(false) }
    val opensOnPrompt = remember(store) { store.opensOnPrompt }
    LaunchedEffect(store) { store.opensOnPrompt = false }
    LaunchedEffect(chat.sends, chat.steers) { focus.clearFocus() }
    Watching(host, agentId, hostState.online)
    val cwd = agent?.cwd
    val head = cwd?.let { tree -> remember(host, tree) { host.git.changes(tree) }.collectAsState().value.head }
    DisposableEffect(host, cwd) {
        if (cwd != null) host.git.show(cwd)
        onDispose { if (cwd != null) host.git.hide(cwd) }
    }

    val rows = rememberShownRows(remember(chat, provider, agent?.model, asks.isEmpty()) { RowSource(chat, provider, agent?.model, asking = asks.isNotEmpty()) })
    val showCall by rememberUpdatedState<(String) -> Unit> { id ->
        val turn = chat.transcript.turns.indexOfFirst { turn -> turn.blocks.any { it.call?.id == id } }
        TurnRef.of(chat.transcript, turn)?.let { details = TurnDetails(it, id) }
    }
    LaunchedEffect(store) {
        store.revealing?.let { showCall(it) }
        store.revealing = null
    }
    val onOpenAgent = { callId: String -> onOpen(Route.SubAgent(host.id, agentId, callId)) }
    val openAgent by rememberUpdatedState(onOpenAgent)
    val actions = remember(store) {
        RowActions(
            retry = { key -> store.retry(key)?.let { draft.restore(composer.takeBack(it)) } }, discard = store::discard, send = { store.send(it) }, showDetails = { details = TurnDetails(it) }, showCall = { showCall(it) },
            openAgent = { openAgent(it) },
        )
    }

    val tasks = remember(chat.transcript) { inBackground(chat.transcript) }
    val prompts = Composer.mode(mayPrompt = hostState.hello?.may(Scope.DRIVE) ?: true, asks = asks.isNotEmpty(), closed = hostState.loaded && agent == null) == ComposerMode.PROMPT
    val adapter = remember(provider, info) { Adapter(provider, info?.chat) }

    val backdrop = rememberBackdrop()
    ChatLinks(host, agentId, cwd, onOpen) {
        Box(Modifier.fillMaxSize().background(colors.bg).systemBarsPadding().imePadding()) {
            Column(Modifier.fillMaxSize()) {
                ChatHeader(agent?.let(SessionText::title) ?: "Chat", ChatTitle.subtitle(agent, chat.busy, machine), head?.let { ChatTitle.branch(it.branch, it.detached == true) } ?: agent?.branch, onBack) {
                    if (meter != null) ContextRingButton(meter, open = context, onClick = { context = !context })
                    if (cwd != null) {
                        ChatMenu(
                            host, agentId, cwd, head?.totals, github = hostState.hello?.has(Caps.GH) == true,
                            goal = agent.goal?.let(GoalText::state).takeIf { prompts }, tasks = if (prompts) tasks.size else 0,
                            onGoal = { work = WorkSheet.GOAL }, onTasks = { work = WorkSheet.BACKGROUND }, onOpen,
                        )
                    }
                }
                EndedStrip(host)
                ConnectionBanner(hostState, machine, host::retry, host::cancelRetry, Modifier.padding(horizontal = Space.l))
                Box(Modifier.weight(1f).fillMaxWidth().hidesKeyboard()) {
                    if (rows.chat.loaded || rows.items.isNotEmpty()) TranscriptList(rows, actions, store::loadOlder, opensOnPrompt, backdrop, Modifier.fillMaxSize())
                    else if (chat.problem != null) LoadFailed(store::load, Modifier.align(Alignment.Center))
                    else RingSpinner(16.dp, colors.text3, Modifier.align(Alignment.Center))
                }
                CompositionLocalProvider(LocalBackdrop provides backdrop) {
                    ChatComposer(
                        host, agentId, composer, draft, onBack, onShowAgents = { map = true },
                        onNew = { onOpen(newSessionAt(host, cwd, it.ifEmpty { null }, chat = agentId)) },
                    )
                }
            }
            if (meter != null) ContextOverlay(meter, context, onDismiss = { context = false })
        }
        details?.let { TurnSheet(chat.transcript, it, provider, agent?.cwd.orEmpty(), onOpenAgent, onClosed = { details = null }) }
        // An ask takes the composer's place, and a sheet would hide it.
        when (work) {
            WorkSheet.GOAL -> GoalSheet(agent?.goal.takeIf { prompts }, adapter.pausesGoal, onAct = { store.send("/goal $it") }, onClosed = { work = null })
            WorkSheet.BACKGROUND -> BackgroundSheet(
                if (prompts) tasks else emptyList(), stops = Background.stops(agent?.chatOnly == true, adapter.caps.interrupt, chat.busy, tasks), onStop = store::stopBackground,
                onShow = { call -> if (call.agent != null) onOpenAgent(call.id) else showCall(call.id) }, onClosed = { work = null },
            )
            null -> Unit
        }
        if (map) AgentMapSheet(chat.transcript, provider, agent?.let(SessionText::title).orEmpty(), onOpenAgent, onClosed = { map = false })
    }
}

/** Drops from the ring in the header; a touch anywhere closes it. */
@Composable
private fun BoxScope.ContextOverlay(meter: ContextMeter, open: Boolean, onDismiss: () -> Unit) {
    if (open) Box(Modifier.matchParentSize().padding(top = RowHeight.topBar).pointerInput(Unit) { awaitEachGesture { awaitFirstDown(); onDismiss() } })
    BackHandler(open, onDismiss)
    val still = reduceMotion()
    AnimatedVisibility(
        open, Modifier.align(Alignment.TopEnd).padding(top = RowHeight.topBar + Space.xs, end = Space.l),
        enter = if (still) fadeIn(Motion.easeOut(150)) else fadeIn(Motion.spring(0.25, 0.15)) + scaleIn(Motion.spring(0.25, 0.15), 0.92f, TransformOrigin(1f, 0f)),
        exit = if (still) fadeOut(Motion.easeOut(150)) else fadeOut(Motion.spring(0.25, 0.15)) + scaleOut(Motion.spring(0.25, 0.15), 0.92f, TransformOrigin(1f, 0f)),
    ) { ContextCard(meter) }
}

@Composable
private fun LoadFailed(onRetry: () -> Unit, modifier: Modifier) {
    Row(modifier.fades(onClick = onRetry).heightIn(min = HitTarget).padding(horizontal = Space.l), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        ZIcon(R.drawable.ic_reload, tint = Zoes.colors.text2, size = 15.dp)
        Text("Couldn't load · Retry", style = ChatFont.small, color = Zoes.colors.text2)
    }
}
