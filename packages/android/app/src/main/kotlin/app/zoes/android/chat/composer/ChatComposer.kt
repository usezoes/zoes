package app.zoes.android.chat.composer

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zoes.android.chat.asks.AskSheet
import app.zoes.android.chat.asks.RequestCard
import app.zoes.android.design.HitTarget
import app.zoes.android.design.Motion
import app.zoes.android.design.Space
import app.zoes.android.design.Zoes
import app.zoes.android.design.composerCard
import app.zoes.android.design.fades
import app.zoes.chat.Call
import app.zoes.chat.Composer
import app.zoes.chat.ComposerMode
import app.zoes.chat.Wizard
import app.zoes.chat.questions
import app.zoes.domain.AgentName
import app.zoes.stores.ComposerStore
import app.zoes.stores.HostModel
import app.zoes.wire.PermissionRequest
import app.zoes.wire.Scope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

private const val DRAFT_SAVED_MS = 500L

/** Everything under a chat's transcript: the box, or the ask or note that stands in its place. */
@Composable
fun ChatComposer(
    host: HostModel, agentId: String, store: ComposerStore, draft: TextFieldState,
    onBack: () -> Unit, onShowTask: (Call) -> Unit, onShowAgents: () -> Unit, onNew: (prompt: String) -> Unit,
) {
    val hostState by host.state.collectAsState()
    val composer by store.state.collectAsState()
    val focus = LocalFocusManager.current
    val agent = hostState.agent(agentId)
    val asks = hostState.requests.filter { it.agentId == agentId }
    val machine = host.credentials.machineName
    var opened by remember { mutableStateOf<PermissionRequest?>(null) }
    var wizard by remember(store) { mutableStateOf(store.wizard) }
    fun answered(next: Pair<String, Wizard>?) {
        wizard = next
        store.wizard = next
    }

    DisposableEffect(store) { onDispose { store.draft = draft.text.toString() } }
    LaunchedEffect(store) {
        snapshotFlow { draft.text.toString() }.collectLatest {
            delay(DRAFT_SAVED_MS)
            store.draft = it
        }
    }
    val hello = hostState.hello
    LaunchedEffect(store, hostState.online, hello, agent?.provider) {
        if (hostState.online && hello != null && agent != null) store.open(agent.provider, hello)
    }

    val mode = Composer.mode(mayPrompt = hello?.may(Scope.DRIVE) ?: true, asks = asks.isNotEmpty(), closed = hostState.loaded && agent == null)
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 760.dp).padding(start = Space.l, end = Space.l, bottom = Space.s), verticalArrangement = Arrangement.spacedBy(Space.s)) {
            AnimatedContent(
                mode to asks.firstOrNull().takeIf { mode == ComposerMode.ASK },
                transitionSpec = { fadeIn(Motion.easeOut(200)) togetherWith fadeOut(Motion.easeOut(200)) using SizeTransform(clip = false) { _, _ -> Motion.easeOut(200) } },
                contentAlignment = Alignment.BottomCenter,
                contentKey = { (mode, ask) -> mode to ask?.requestId },
                label = "composer",
            ) { (mode, ask) ->
                when {
                    ask != null -> RequestCard(ask, AgentName.who(agent?.provider.orEmpty()), sent = composer.answering == ask.requestId) {
                        focus.clearFocus()
                        val id = ask.requestId
                        if (wizard?.first != id) answered(questions(ask).takeIf { it.isNotEmpty() }?.let { id to Wizard(it) })
                        opened = ask
                    }
                    mode == ComposerMode.WATCH_ONLY -> Note { Text(Composer.watchOnly(machine), style = Zoes.meta.copy(fontSize = 14.sp), color = Zoes.colors.text2, textAlign = TextAlign.Center) }
                    mode == ComposerMode.CLOSED -> Note { Closed(onBack) }
                    else -> PromptBox(host, agentId, store, draft, onShowTask, onShowAgents, onNew)
                }
            }
            composer.notice?.let {
                Text(
                    it, style = Zoes.meta.copy(fontSize = 12.sp, lineHeight = 16.sp), color = Zoes.colors.amber, textAlign = TextAlign.End, maxLines = 2,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth().padding(horizontal = Space.xs),
                )
            }
        }
    }
    opened?.let { ask ->
        AskSheet(ask, wizard?.second, onWizard = { answered(ask.requestId to it) }, hostState, composer, store, machine, onClosed = { opened = null })
    }
}

@Composable
private fun Note(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxWidth().composerCard().heightIn(min = 52.dp).padding(horizontal = Space.l), Alignment.Center) { content() }
}

@Composable
private fun Closed(onBack: () -> Unit) {
    val small = Zoes.meta.copy(fontSize = 14.sp)
    Column(Modifier.padding(top = Space.s), horizontalAlignment = Alignment.CenterHorizontally) {
        Text("This session was closed", style = small.copy(fontWeight = FontWeight.SemiBold), color = Zoes.colors.text2)
        Box(Modifier.heightIn(min = HitTarget).fades(onClick = onBack).padding(horizontal = Space.l), Alignment.Center) {
            Text("Go Back", style = small, color = Zoes.colors.accent)
        }
    }
}
