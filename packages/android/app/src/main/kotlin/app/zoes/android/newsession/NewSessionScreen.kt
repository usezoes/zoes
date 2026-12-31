package app.zoes.android.newsession

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.zoes.android.R
import app.zoes.android.chat.SentPrompt
import app.zoes.android.chat.composer.AttachPickers
import app.zoes.android.chat.composer.AttachmentStrip
import app.zoes.android.chat.composer.ConfirmFullAccess
import app.zoes.android.chat.composer.SuggestList
import app.zoes.android.chat.composer.above
import app.zoes.android.chat.composer.accessIcon
import app.zoes.android.chat.composer.rememberAttachPickers
import app.zoes.android.design.Banner
import app.zoes.android.design.ComposerBox
import app.zoes.android.design.DitherBackground
import app.zoes.android.design.HitTarget
import app.zoes.android.design.LocalBackdrop
import app.zoes.android.design.Mascot
import app.zoes.android.design.MenuItem
import app.zoes.android.design.MenuSection
import app.zoes.android.design.Motion
import app.zoes.android.design.TopBar
import app.zoes.android.design.ZIcon
import app.zoes.android.design.ZMenu
import app.zoes.android.design.Zoes
import app.zoes.android.design.backdrop
import app.zoes.android.design.card
import app.zoes.android.design.fades
import app.zoes.android.design.pressable
import app.zoes.android.design.reduceMotion
import app.zoes.android.design.rememberBackdrop
import app.zoes.android.design.rememberHaptics
import app.zoes.android.pairing.EndedStrip
import app.zoes.android.shell.Route
import app.zoes.chat.Adapter
import app.zoes.chat.Pick
import app.zoes.chat.pick
import app.zoes.chat.splitImages
import app.zoes.chat.suggestions
import app.zoes.chat.word
import app.zoes.domain.AccessPill
import app.zoes.domain.AgentName
import app.zoes.domain.Dither
import app.zoes.domain.NewSession
import app.zoes.stores.Attachment
import app.zoes.stores.Attachments
import app.zoes.stores.HostModel
import app.zoes.stores.Launch
import app.zoes.stores.failed
import app.zoes.stores.paths
import app.zoes.stores.uploading
import app.zoes.wire.Access
import app.zoes.wire.Caps
import app.zoes.wire.Project
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** How long a started session's chat may take to show its prompt before the screen becomes it anyway. */
private const val HANDOVER_MS = 20_000L

/** Sets a session up, then, once sent, looks like the chat it is about to be; that chat takes its place. */
@Composable
fun NewSessionScreen(first: HostModel, hosts: List<HostModel>, route: Route.NewSession, onBack: () -> Unit, onStarted: (hostId: String, agentId: String) -> Unit) {
    val colors = Zoes.colors
    var hostId by rememberSaveable { mutableStateOf(first.id) }
    val host = hosts.firstOrNull { it.id == hostId } ?: first
    val state by host.state.collectAsState()
    val launches by host.launches.all.collectAsState()
    val haptics = rememberHaptics()
    val focus = LocalFocusManager.current
    val prompt = rememberTextFieldState(route.prompt.orEmpty())
    val followUp = rememberTextFieldState(route.launch?.let(launches::get)?.followUp.orEmpty())
    var typing by remember { mutableStateOf(false) }
    var started by rememberSaveable { mutableStateOf(route.launch) }
    var rise by remember { mutableStateOf(0.dp) }
    var composerTop by remember { mutableStateOf(0.dp) }
    var discarding by remember { mutableStateOf(false) }
    val setup = rememberSetup(host, state, route)
    // Still shown while the chat takes this screen's place, after the launch itself is forgotten.
    var last by remember { mutableStateOf<Launch?>(null) }
    val launch = started?.let(launches::get) ?: last
    val images by host.picked.list.collectAsState()
    var refused by remember { mutableStateOf<String?>(null) }
    val drafted = launch == null && (prompt.text.isNotBlank() || images.isNotEmpty())

    // A session left while it started leaves its images behind; a rotation doesn't.
    var fresh by rememberSaveable { mutableStateOf(true) }
    LaunchedEffect(Unit) {
        if (fresh) hosts.forEach { it.picked.clear() }
        fresh = false
    }
    DisposableEffect(host) { onDispose { started?.let { host.launches.leave(it, followUp.text.toString()) } } }
    BackHandler(enabled = drafted) { discarding = true }
    LaunchedEffect(launch?.error != null) { if (launch?.error != null) haptics.warning() }
    LaunchedEffect(launch?.agentId) {
        val agentId = launch?.agentId ?: return@LaunchedEffect
        haptics.success()
        // The agent writes its prompt only once it's up; until then the chat would be blank where this shows it.
        withTimeoutOrNull(HANDOVER_MS) {
            combine(host.state, host.chat(agentId).state) { on, chat ->
                chat.loaded && (launch.plan.spec.prompt == null || chat.rows.isNotEmpty()) || on.requests.any { it.agentId == agentId }
            }.first { it }
        }
        host.picked.clear()
        host.composer(agentId).draft = followUp.text.toString()
        route.chat?.let { first.composer(it).startedNew(launch.plan.spec.prompt) }
        host.chat(agentId).opensOnPrompt = true
        host.chat(agentId).opensTyping = typing
        last = launch
        onStarted(host.id, agentId)
        host.launches.forget(started.orEmpty())
    }

    fun start() {
        val now = System.currentTimeMillis()
        val localName = NewSession.localName(state.locals.filter { it.project == setup.draft.project }.map { it.name })
        val plan = setup.draft.plan(prompt.text.toString(), setup.taken, NewSession.localId(now), localName, setup.neverAsks, images.paths)
        refused = if (plan.tooLong) "That prompt is too long to send" else null
        if (plan.tooLong) return
        focus.clearFocus()
        rise = composerTop
        started = host.launches.start(plan, setup.draft)
    }

    val backdrop = rememberBackdrop()
    Box(Modifier.fillMaxSize().background(colors.bg)) {
        Box(Modifier.fillMaxSize().backdrop(backdrop).background(colors.bg)) {
            AnimatedVisibility(launch == null, enter = fadeIn(Motion.easeOut(320)), exit = fadeOut(Motion.easeOut(320))) {
                Crossfade(setup.draft.provider, animationSpec = Motion.easeOut(320), label = "scene") { Scenery(it) }
            }
        }
        CompositionLocalProvider(LocalBackdrop provides backdrop) {
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()) {
                if (launch == null) TopBar("New session", onBack = { if (drafted) discarding = true else onBack() })
                else TopBar(launch.title, onBack, subtitle = launch.placeIn(setup.project))
                EndedStrip(host)
                Crossfade(launch != null, Modifier.weight(1f), Motion.easeOut(320), label = "sent") { sent ->
                    if (sent && launch != null) {
                        val text = launch.plan.spec.prompt
                        StartingThread(
                            launch, rise,
                            onEdit = {
                                setup.draft = (launch.draft ?: setup.draft).resumed(launch)
                                val (typed, paths) = splitImages(launch.plan.spec.prompt.orEmpty())
                                prompt.setTextAndPlaceCursorAtEnd(typed)
                                host.picked.attachLanded(paths)
                                host.launches.forget(started.orEmpty())
                                started = null
                            },
                            onRetry = { host.launches.retry(started.orEmpty()) },
                            sent = text?.let { { SentPrompt(it) } },
                        )
                    } else {
                        SetupForm(setup, host, hosts, prompted = prompt.text.isNotBlank(), onPickHost = {
                            if (it.id == host.id) return@SetupForm
                            refused = host.picked.move(it.picked)
                            setup.draft = setup.draft.picking("")
                            hostId = it.id
                        })
                    }
                }
                Column(
                    Modifier.align(Alignment.CenterHorizontally).widthIn(max = 744.dp).padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (launch == null) Note(setup, refused, host.credentials.machineName)
                    val density = LocalDensity.current
                    Composer(
                        if (launch == null) prompt else followUp, setup, host, starting = launch != null, onStart = ::start,
                        roomAbove = composerTop - with(density) { WindowInsets.statusBars.getTop(density).toDp() },
                        ready = launch == null && setup.ready && !images.uploading && !images.failed,
                        images = if (launch == null) images else emptyList(), picked = host.picked, onRefused = { refused = it },
                        modifier = Modifier.onFocusChanged { typing = it.hasFocus }.onGloballyPositioned { composerTop = with(density) { it.positionInRoot().y.toDp() } },
                    )
                }
            }
        }
    }
    if (discarding) DiscardDialog(onKeep = { discarding = false }, onDiscard = {
        discarding = false
        prompt.clearText()
        onBack()
    })
}

/** The agent's own sky over the choices, and its glow under the composer. */
@Composable
private fun Scenery(provider: String) {
    val dark = Zoes.colors.dark
    Box(Modifier.fillMaxSize()) {
        DitherBackground(Dither.newSession(provider, dark), Modifier.fillMaxWidth().height(470.dp))
        DitherBackground(Dither.composerGlow(provider, dark), Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(300.dp))
    }
}

@Composable
private fun SetupForm(setup: Setup, host: HostModel, hosts: List<HostModel>, prompted: Boolean, onPickHost: (HostModel) -> Unit) {
    val typing = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val still = reduceMotion()
    val figure by animateDpAsState(if (typing) 0.dp else 96.dp, if (still) Motion.easeOut(0) else Motion.smooth(0.3), label = "figure")
    val shown by animateFloatAsState(if (typing) 0f else 1f, if (still) Motion.easeOut(0) else Motion.smooth(0.3), label = "shown")
    BoxWithConstraints(Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).heightIn(min = maxHeight).padding(horizontal = 24.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(Modifier.height(figure).clipToBounds().alpha(shown)) { Mascot(size = 76.dp) }
            Column(Modifier.widthIn(max = 372.dp), Arrangement.spacedBy(12.dp)) { SetupChoices(setup, host, hosts, typing, prompted, onPickHost) }
        }
    }
}

/** Why Start waits: on the machine first, then on the draft. */
@Composable
private fun Note(setup: Setup, refused: String?, machine: String) {
    val problem = setup.problem
    val draftProblem = setup.draftProblem ?: refused
    when {
        !setup.state.online -> Banner("$machine isn't connected. Start turns on when it's back.")
        problem != null -> Banner(problem, icon = R.drawable.ic_wifi_off, action = "Try Again", onAction = { setup.asked++ })
        setup.offered == null -> Banner("Loading agents from $machine…")
        draftProblem != null -> Box(Modifier.fillMaxWidth().card().heightIn(min = 40.dp).padding(horizontal = 12.dp, vertical = 8.dp), Alignment.CenterStart) {
            Text(draftProblem, style = Zoes.meta, color = Zoes.colors.red)
        }
    }
}

@Composable
private fun Composer(
    text: TextFieldState,
    setup: Setup,
    host: HostModel,
    starting: Boolean,
    roomAbove: Dp,
    ready: Boolean,
    images: List<Attachment>,
    picked: Attachments,
    onRefused: (String?) -> Unit,
    onStart: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Zoes.colors
    val haptics = rememberHaptics()
    val agent = AgentName.label(setup.draft.provider)
    var confirmingFull by remember { mutableStateOf(false) }
    var confirmingStart by remember { mutableStateOf(false) }
    val hint = if (starting) app.zoes.chat.Composer.PLACEHOLDER else "Message $agent"
    val pickers = rememberAttachPickers { name, read ->
        onRefused(null)
        picked.attach(name, onRefused, read)
    }
    Box {
        ComposerBox(
            text, hint, label = hint, modifier = modifier,
            plus = {
                PlusMenu(setup, pickers, enabled = !starting, onPick = {
                    if (AccessPill.confirms(it, setup.draft.access)) {
                        haptics.warning()
                        confirmingFull = true
                    } else {
                        setup.pickAccess(it)
                    }
                })
            },
            attached = {
                if (images.isNotEmpty()) AttachmentStrip(images, locked = false, onDetach = picked::detach, onRetry = picked::retry)
            },
            trailing = {
                Box(
                    Modifier.size(HitTarget).pressable(ready) {
                        if (setup.draft.confirmsStart(setup.neverAsks)) {
                            haptics.warning()
                            confirmingStart = true
                        } else {
                            haptics.tap()
                            onStart()
                        }
                    },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(Modifier.size(32.dp).background(if (ready) colors.text else colors.fill, CircleShape), Alignment.Center) {
                        ZIcon(R.drawable.ic_arrow_up, tint = if (ready) colors.textInverse else colors.text3, size = 17.dp, label = "Start")
                    }
                }
            },
        )
        if (!starting) SkillSuggestions(text, setup, host, roomAbove)
    }
    if (confirmingFull) ConfirmFullAccess(setup.draft.provider, onDone = { confirmingFull = false }) { setup.pickAccess(Access.FULL) }
    if (confirmingStart) ConfirmFullAccess(setup.draft.provider, onDone = { confirmingStart = false }, action = "Start with Full", onConfirm = onStart)
}

@Composable
private fun SkillSuggestions(draft: TextFieldState, setup: Setup, host: HostModel, roomAbove: Dp) {
    val provider = setup.draft.provider
    val project = setup.draft.project
    val lists by host.skills.lists.collectAsState()
    val adapter = remember(provider, setup.info) { Adapter(provider, setup.info?.chat) }
    val text = draft.text.toString()
    val cursor = draft.selection.max
    var closedOn by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(text) { if (closedOn != text) closedOn = null }
    val asks = setup.state.online && word(text, cursor, '/') != null && project.isNotEmpty() && setup.state.hello?.has(Caps.SKILLS) == true
    LaunchedEffect(host, asks, provider, project) { if (asks) host.skills.list(provider, project) }
    val listed = lists[provider to project].orEmpty()
    val list = remember(text, cursor, adapter, listed, closedOn) {
        if (closedOn == text) null else suggestions(text, cursor, adapter, listed, emptyList(), emptyList(), launching = true)
    } ?: return
    SuggestList(list, onPick = { row ->
        val picked = pick(list, row, text, cursor, adapter)
        if (picked is Pick.Draft) draft.edit {
            replace(0, length, picked.text)
            selection = TextRange(picked.cursor)
        }
    }, Modifier.above(roomAbove))
    BackHandler { closedOn = text }
}

@Composable
private fun PlusMenu(setup: Setup, pickers: AttachPickers, enabled: Boolean, onPick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val access = setup.draft.access(setup.neverAsks)
    val choices = AccessPill.choices.map { MenuItem(it.label, accessIcon(it.value), it.hint, checked = it.value == access) { onPick(it.value) } }
    val attach = listOf(MenuItem("Photo Library", R.drawable.ic_image, onClick = pickers.photos), MenuItem("Choose File", R.drawable.ic_file, onClick = pickers.files))
    // An agent that never asks before a tool has only Full, so nothing to pick.
    val item = MenuItem("Access", accessIcon(access), value = AccessPill.label(access), enabled = !setup.neverAsks, submenu = listOf(MenuSection(choices)).takeIf { !setup.neverAsks })
    Box {
        Box(Modifier.size(HitTarget).alpha(if (enabled) 1f else 0.35f).fades(enabled) { open = !open }, Alignment.Center) {
            ZIcon(R.drawable.ic_plus, size = 20.dp, label = "Attachments and access")
        }
        ZMenu(open, { open = false }, listOf(MenuSection(attach.takeIf { setup.state.hello?.has(Caps.FILES) == true }.orEmpty()), MenuSection(listOf(item))))
    }
}

@Composable
private fun DiscardDialog(onKeep: () -> Unit, onDiscard: () -> Unit) {
    val colors = Zoes.colors
    AlertDialog(
        onDismissRequest = onKeep,
        containerColor = colors.surface,
        title = { Text("Discard this draft?", style = Zoes.headline, color = colors.text) },
        confirmButton = { TextButton(onClick = onDiscard) { Text("Discard", style = Zoes.headline, color = colors.red) } },
        dismissButton = { TextButton(onClick = onKeep) { Text("Keep Editing", style = Zoes.callout, color = colors.text) } },
    )
}
