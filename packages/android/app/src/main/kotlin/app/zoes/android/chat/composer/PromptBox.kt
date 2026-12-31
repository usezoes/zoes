package app.zoes.android.chat.composer

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import app.zoes.android.R
import app.zoes.android.design.ComposerBox
import app.zoes.android.design.HitTarget
import app.zoes.android.design.Motion
import app.zoes.android.design.RowHeight
import app.zoes.android.design.ZIcon
import app.zoes.android.design.ZMenu
import app.zoes.android.design.Zoes
import app.zoes.android.design.fades
import app.zoes.android.design.rememberHaptics
import app.zoes.chat.Action
import app.zoes.chat.Adapter
import app.zoes.chat.AgentMap
import app.zoes.chat.Background
import app.zoes.chat.Call
import app.zoes.chat.CommandKind
import app.zoes.chat.Composer
import app.zoes.chat.LocalCommand
import app.zoes.chat.ModelPill
import app.zoes.chat.Pick
import app.zoes.chat.Queue
import app.zoes.chat.action
import app.zoes.chat.commandKind
import app.zoes.chat.inBackground
import app.zoes.chat.pick
import app.zoes.chat.prompt
import app.zoes.chat.slash
import app.zoes.chat.spawned
import app.zoes.chat.suggestions
import app.zoes.chat.touched
import app.zoes.chat.word
import app.zoes.domain.AccessPill
import app.zoes.stores.ComposerStore
import app.zoes.stores.HostModel
import app.zoes.stores.failed
import app.zoes.stores.paths
import app.zoes.stores.uploading
import app.zoes.wire.Access

/** What opens over the box. */
private enum class Overlay { MODEL, EFFORT, GOAL, BACKGROUND }

/** The box a prompt is typed in, with what opens from it. */
@Composable
fun PromptBox(host: HostModel, agentId: String, store: ComposerStore, draft: TextFieldState, onShowTask: (Call) -> Unit, onShowAgents: () -> Unit, onNew: (prompt: String) -> Unit) {
    val hostState by host.state.collectAsState()
    val chatStore = remember(host, agentId) { host.chat(agentId) }
    val chat by chatStore.state.collectAsState()
    val composer by store.state.collectAsState()
    val images by store.images.list.collectAsState()
    val agent = hostState.agent(agentId)
    val provider = agent?.provider.orEmpty()
    val adapter = remember(provider, composer.info) { Adapter(provider, composer.info?.chat) }
    val haptics = rememberHaptics()
    val density = LocalDensity.current

    val text = draft.text.toString()
    val cursor = draft.selection.max
    val expansion = remember { mutableStateOf(false) }
    var expanded by expansion
    var overlay by remember { mutableStateOf<Overlay?>(null) }
    var confirmingFull by remember { mutableStateOf(false) }
    // The draft the suggest list was closed on; it opens again once the draft changes.
    var closedOn by remember { mutableStateOf<String?>(null) }
    // A send waiting for its images, and whether it goes in the queue.
    var armed by remember { mutableStateOf<Boolean?>(null) }
    var sentAt by remember { mutableStateOf<Long?>(null) }

    val models = ModelPill.offered(provider, composer.models)
    val running = agent?.let { ModelPill.running(it, models) }
    val efforts = ModelPill.efforts(running, composer.info)

    val asksCommands = word(text, cursor, '/') != null
    val filesFor = word(text, cursor, '@')?.second
    LaunchedEffect(asksCommands) { if (asksCommands) store.listCommands() }
    LaunchedEffect(filesFor, agent?.cwd) { if (filesFor != null && agent != null) store.search(agent.cwd, filesFor) }
    val list = remember(text, cursor, adapter, composer.commands, composer.files, expanded, closedOn) {
        if (expanded || closedOn == text) null
        else suggestions(text, cursor, adapter, composer.commands, composer.files, if (filesFor == null) emptyList() else touched(chat.transcript, agent?.cwd.orEmpty()))
    }

    fun edit(text: String, cursor: Int) = draft.edit {
        replace(0, length, text)
        selection = TextRange(cursor)
    }

    fun run(local: LocalCommand, arg: String) = when (local) {
        LocalCommand.MODEL -> when {
            arg.isNotEmpty() -> store.set(model = arg)
            models.isEmpty() -> store.say(Composer.noChoices("/model", provider))
            else -> overlay = Overlay.MODEL
        }
        LocalCommand.EFFORT -> when {
            arg.isNotEmpty() -> store.set(effort = arg)
            efforts.isEmpty() -> store.say(Composer.noChoices("/effort", provider))
            else -> overlay = Overlay.EFFORT
        }
        LocalCommand.COMPACT -> if (arg.isEmpty()) store.compact() else store.say(Composer.compactTakesNoInstructions(provider))
        LocalCommand.NEW -> onNew(arg)
    }

    fun send(later: Boolean) {
        if (!hostState.online || agent == null || images.failed) return
        if (chat.busy && !adapter.caps.sendWhileWorking) return
        if (images.uploading) {
            armed = later
            return
        }
        val typed = draft.text.toString()
        val said = prompt(typed, images.paths)
        if (said.isEmpty()) return
        val command = slash(typed)
        val kind = command?.let { (name, arg) -> commandKind(adapter, composer.commands, name, arg) }
        if (kind == CommandKind.Unsupported) return store.say(Composer.terminalOnly("/${command.first}", provider, agent.chatOnly == true))
        // The draft stays, so backing out of the new session loses nothing.
        if (kind == CommandKind.Local(LocalCommand.NEW)) {
            store.say(null)
            return onNew(command.second)
        }
        store.sent()
        draft.clearText()
        sentAt = System.currentTimeMillis()
        if (kind is CommandKind.Local) run(kind.local, command.second) else chatStore.send(said, later)
    }

    fun choose(row: Int) {
        val open = list ?: return
        when (val picked = pick(open, row, text, cursor, adapter)) {
            is Pick.Draft -> edit(picked.text, picked.cursor)
            is Pick.Run -> {
                if (picked.local != LocalCommand.NEW) draft.clearText()
                run(picked.local, picked.arg)
            }
        }
    }

    LaunchedEffect(armed, images) {
        val later = armed ?: return@LaunchedEffect
        if (images.uploading) return@LaunchedEffect
        armed = null
        send(later)
    }
    LaunchedEffect(expanded) { if (expanded) overlay = null }
    LaunchedEffect(overlay, armed) { if (overlay != null || armed != null) expanded = false }

    val tasks = remember(chat.transcript) { inBackground(chat.transcript) }
    val agents = remember(chat.transcript) { AgentMap.running(spawned(chat.transcript)) }
    val showsTasks = overlay == Overlay.BACKGROUND && tasks.isNotEmpty()

    val focus = remember { FocusRequester() }
    LaunchedEffect(chatStore) {
        if (chatStore.opensTyping) focus.requestFocus()
        chatStore.opensTyping = false
    }

    // Where the box stands in the window, and how tall it is unexpanded: what is over it is the room its lists and its expanded text have.
    var bottom by remember { mutableIntStateOf(0) }
    var collapsed by remember { mutableIntStateOf(0) }
    val top = WindowInsets.statusBars.getTop(density)
    val room = with(density) { (bottom - collapsed - top).toDp() } - 6.dp
    val rows = Composer.rows(with(density) { (bottom - top).toDp() }.value)

    Column {
        AnimatedVisibility(
            chat.queue.isNotEmpty() || showsTasks,
            enter = fadeIn(Motion.easeOut(200)) + expandVertically(Motion.easeOut(200), expandFrom = Alignment.Top),
            exit = fadeOut(Motion.easeOut(200)) + shrinkVertically(Motion.easeOut(200), shrinkTowards = Alignment.Top),
        ) {
            Trays {
                if (chat.queue.isNotEmpty()) {
                    QueueTray(
                        chat.queue, chat.paused, canSteer = chat.busy && hostState.online && adapter.caps.sendWhileWorking,
                        QueueActions(
                            resume = chatStore::resume,
                            steer = chatStore::steer,
                            edit = { key -> chatStore.unqueue(key)?.let { draft.restore(store.takeBack(it)) } },
                            remove = { chatStore.unqueue(it) },
                        ),
                    )
                }
                if (showsTasks) {
                    BackgroundTray(
                        tasks, stops = Background.stops(agent?.chatOnly == true, adapter.caps.interrupt, chat.busy, tasks), onStop = chatStore::stopBackground,
                        onShow = onShowTask, onHide = { overlay = null },
                    )
                }
            }
        }
        Box(
            Modifier.onGloballyPositioned {
                bottom = (it.positionInRoot().y + it.size.height).toInt()
                if (!expanded) collapsed = it.size.height
            },
        ) {
            val empty = text.isBlank() && images.isEmpty()
            val act = action(chat.busy, chat.stopping, empty)
            val ghost = act == Action.STEER && adapter.caps.interrupt
            val queues = act == Action.STEER && armed == null
            ComposerBox(
                draft, hint = Composer.placeholder(chat.busy, chat.stopping), label = "Message", enabled = armed == null, maxRows = rows,
                headroom = if (armed != null) 0.dp else (room - RowHeight.topBar).coerceAtLeast(0.dp),
                trailingWidth = HitTarget + (if (ghost) 36.dp else 0.dp) + (if (queues) 24.dp else 0.dp) + (if (act == Action.QUEUE) 40.dp else 0.dp),
                expansion = expansion,
                field = Modifier.focusRequester(focus).onFocusChanged { if (!it.isFocused) closedOn = draft.text.toString() },
                keyboard = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                plus = {
                    var open by remember { mutableStateOf(false) }
                    val pickers = rememberAttachPickers { name, read ->
                        store.images.attach(name, onRefused = {
                            // The send waited on this image too, so whether it goes without is the user's to say.
                            armed = null
                            store.say(it)
                        }, read)
                    }
                    Box(Modifier.heightIn(min = HitTarget)) {
                        PlusButton(enabled = armed == null) { open = !open }
                        if (agent != null) {
                            ZMenu(
                                open, { open = false },
                                plusMenu(
                                    agent, composer, hello = hostState.hello,
                                    PlusActions(
                                        photos = pickers.photos,
                                        files = pickers.files,
                                        model = { store.set(model = it) },
                                        effort = { overlay = Overlay.EFFORT },
                                        option = { id, value -> store.set(options = mapOf(id to value)) },
                                        access = {
                                            if (AccessPill.confirms(it, agent.access.orEmpty())) {
                                                haptics.warning()
                                                confirmingFull = true
                                            } else {
                                                store.set(access = it)
                                            }
                                        },
                                    ),
                                ),
                            )
                        }
                    }
                },
                attached = {
                    fun toggle(which: Overlay) { overlay = which.takeIf { overlay != it } }
                    Chips(
                        agent?.goal, overlay == Overlay.GOAL, { toggle(Overlay.GOAL) }, tasks.size, showsTasks, { toggle(Overlay.BACKGROUND) }, agents, onShowAgents,
                    )
                    if (images.isNotEmpty()) AttachmentStrip(images, locked = armed != null, onDetach = store.images::detach, onRetry = store.images::retry)
                },
                trailing = {
                    Row(Modifier.heightIn(min = HitTarget), verticalAlignment = Alignment.CenterVertically) {
                        if (ghost) GhostStop(hostState.online, chatStore::interrupt)
                        SendButton(act, empty, hostState.online && adapter.allows(act) || act == Action.STOPPING, armed != null, onQueue = if (queues) ({ send(later = true) }) else null) {
                            when {
                                armed != null -> armed = null
                                act == Action.STOP -> if (!Composer.guardsStop(sentAt, System.currentTimeMillis())) chatStore.interrupt()
                                else -> send(later = false)
                            }
                        }
                    }
                },
            )
            list?.let { SuggestList(it, onPick = ::choose, Modifier.above(room)) }
            Popup(overlay.takeIf { it != Overlay.BACKGROUND }, room, onDismiss = { overlay = null }) {
                when (it) {
                    Overlay.GOAL -> agent?.goal?.let { goal ->
                        GoalPopover(goal, adapter.pausesGoal) { verb ->
                            overlay = null
                            chatStore.send("/goal $verb")
                        }
                    }
                    Overlay.BACKGROUND -> Unit
                    Overlay.MODEL -> ModelPopover(provider, models, running) { value -> store.set(model = value) }
                    Overlay.EFFORT -> EffortPopover(provider, efforts, agent?.effort?.ifEmpty { null } ?: running?.defaultEffort) { value -> store.set(effort = value) }
                }
            }
        }
    }
    BackHandler(expanded) { expanded = false }
    BackHandler(list != null) { closedOn = text }
    BackHandler(overlay != null) { overlay = null }
    if (confirmingFull) ConfirmFullAccess(provider, onDone = { confirmingFull = false }) { store.set(access = Access.FULL) }
}

@Composable
private fun PlusButton(enabled: Boolean, onClick: () -> Unit) {
    val haptics = rememberHaptics()
    Box(
        Modifier.size(HitTarget).alpha(if (enabled) 1f else 0.35f).fades(enabled) {
            haptics.tap()
            onClick()
        },
        contentAlignment = Alignment.Center,
    ) { ZIcon(R.drawable.ic_plus, tint = Zoes.colors.text2, size = 20.dp, label = "Attachments and settings") }
}

/** Puts a prompt's text back in the box, under what's typed. */
internal fun TextFieldState.restore(sent: String) = setTextAndPlaceCursorAtEnd(Queue.editing(text.toString(), sent))
