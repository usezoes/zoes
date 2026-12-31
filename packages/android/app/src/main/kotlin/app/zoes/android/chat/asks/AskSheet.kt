package app.zoes.android.chat.asks

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import app.zoes.chat.Wizard
import app.zoes.domain.AgentName
import app.zoes.stores.ComposerState
import app.zoes.stores.ComposerStore
import app.zoes.stores.HostState
import app.zoes.wire.Decision
import app.zoes.wire.PermissionRequest
import app.zoes.wire.Scope
import kotlinx.coroutines.delay

/** How long a reconnected machine has to send its open asks again. */
private const val RESENT_MS = 2000L

/** An ask in full, open until pocketd says it's resolved, so a failed answer keeps what was typed. */
@Composable
fun AskSheet(
    request: PermissionRequest,
    wizard: Wizard?,
    onWizard: (Wizard) -> Unit,
    host: HostState,
    composer: ComposerState,
    store: ComposerStore,
    machine: String,
    onClosed: () -> Unit,
) {
    val id = request.requestId
    val open = host.requests.any { it.requestId == id }
    // A reconnect drops the open asks until pocketd sends them again; its hello tells that from a resolved one.
    var askedBy by remember(id) { mutableStateOf(host.hello) }
    var gone by remember(id) { mutableStateOf(false) }
    LaunchedEffect(open, host.hello) {
        if (open) askedBy = host.hello
        else {
            if (askedBy !== host.hello) delay(RESENT_MS)
            gone = true
        }
    }
    val agent = host.agent(request.agentId)
    val ask = Ask(
        who = AgentName.who(agent?.provider.orEmpty()), machine = machine, answerable = host.hello?.may(Scope.APPROVE) ?: true, online = host.online,
        sent = composer.answering == id, notice = composer.notice, gone = gone,
    )
    if (wizard != null) {
        QuestionSheet(
            wizard, onWizard, ask,
            onSkip = { store.answer(id, Decision.DENY) },
            onSend = { store.answer(id, Decision.ALLOW, answers = it.answers()) },
            onClosed = onClosed,
        )
    } else {
        PermissionSheet(
            request, ask, agent,
            onAllow = { option -> store.answer(id, Decision.ALLOW, option = option) },
            onDeny = { message -> store.answer(id, Decision.DENY, message = message) },
            onClosed = onClosed,
        )
    }
}

/** What both kinds of ask say and are held back by. */
data class Ask(
    val who: String,
    val machine: String,
    /** This device may answer, rather than only read. */
    val answerable: Boolean,
    val online: Boolean,
    /** An answer is on its way. */
    val sent: Boolean,
    val notice: String?,
    val gone: Boolean,
)
