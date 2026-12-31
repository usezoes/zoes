package app.zoes.android.github

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import app.zoes.android.design.Choice
import app.zoes.android.design.ChoiceDialog
import app.zoes.android.design.rememberHaptics
import app.zoes.android.shell.Route
import app.zoes.android.shell.newSessionAt
import app.zoes.stores.ChatSession
import app.zoes.stores.ChatTarget
import app.zoes.stores.HostModel
import app.zoes.stores.chatTarget

/** A PR's problems, worded for an agent, and what to mark as sent once one has them. */
class FixRequest(val prompt: String, val threads: List<String> = emptyList(), val checks: List<String> = emptyList(), val conflict: Boolean = false)

/**
 * Sends a PR's problems to the tree's chat and opens it: at once when one session can take them, else after the reader
 * picks. `opener` is the agent whose chat led here.
 */
@Composable
fun rememberSendFix(host: HostModel, tree: String, opener: String?, onOpen: (Route) -> Unit): (FixRequest) -> Unit {
    var asking by remember { mutableStateOf<Pair<FixRequest, List<ChatSession>>?>(null) }
    val haptics = rememberHaptics()
    fun send(fix: FixRequest, session: ChatSession) {
        if (!host.chat(session.id).send(fix.prompt)) {
            haptics.warning()
            host.github.fail(tree, "${session.title} can't take a prompt right now.")
            return
        }
        host.github.markSent(tree, fix.threads, fix.checks, fix.conflict)
        haptics.success()
        onOpen(Route.Chat(host.id, session.id))
    }
    asking?.let { (fix, sessions) ->
        ChoiceDialog("Send to", onDismiss = { asking = null }, choices = sessions.map { session -> Choice(session.title) { send(fix, session) } })
    }
    return { fix ->
        when (val target = host.state.value.chatTarget(tree, opener)) {
            is ChatTarget.One -> send(fix, target.session)
            is ChatTarget.Choose -> asking = fix to target.sessions
            ChatTarget.None -> onOpen(newSessionAt(host, tree, fix.prompt))
        }
    }
}
