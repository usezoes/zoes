package app.zoes.android.files

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import app.zoes.android.design.Choice
import app.zoes.android.design.ChoiceDialog
import app.zoes.android.design.Notice
import app.zoes.android.design.rememberHaptics
import app.zoes.android.shell.Route
import app.zoes.android.shell.newSessionAt
import app.zoes.stores.ChatSession
import app.zoes.stores.ChatTarget
import app.zoes.stores.FilesStore
import app.zoes.stores.HostModel
import app.zoes.stores.chatTarget
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.delay

/** A file or lines on their way to a chat's draft. */
sealed interface Handoff {
    data class Mention(val path: String) : Handoff

    /** `payload` is the path, the lines and their text. */
    data class Quote(val payload: String) : Handoff
}

/** Hands a file or lines to the session its screen targets; `notice` says where they went. */
class HandoffState(val hand: (Handoff) -> Unit, val notice: Notice?)

/** Asks which session when the tree has several. `opener` is the agent whose chat led here. */
@Composable
fun rememberHandoff(host: HostModel, tree: String, opener: String?, onOpen: (Route) -> Unit): HandoffState {
    var asking by remember { mutableStateOf<Pair<Handoff, List<ChatSession>>?>(null) }
    var notice by remember { mutableStateOf<Notice?>(null) }
    val haptics = rememberHaptics()
    fun send(what: Handoff, session: ChatSession) {
        val composer = host.composer(session.id)
        val piece = when (what) {
            is Handoff.Mention -> "@${what.path}"
            is Handoff.Quote -> what.payload
        }
        composer.draft = FilesStore.adding(composer.draft, piece)
        haptics.success()
        val done = if (what is Handoff.Mention) "Mentioned in ${session.title}" else "Added to ${session.agent}'s input"
        notice = Notice(Any(), done, "Go to chat") {
            notice = null
            onOpen(Route.Chat(host.id, session.id))
        }
    }
    asking?.let { (what, sessions) ->
        ChoiceDialog(
            if (what is Handoff.Quote) "Ask in" else "Mention in", onDismiss = { asking = null },
            choices = sessions.map { session -> Choice(session.title) { send(what, session) } },
        )
    }
    LaunchedEffect(notice) {
        if (notice == null) return@LaunchedEffect
        delay(2400.milliseconds)
        notice = null
    }
    return HandoffState(
        hand = { what ->
            when (val target = host.state.value.chatTarget(tree, opener)) {
                is ChatTarget.One -> send(what, target.session)
                is ChatTarget.Choose -> asking = what to target.sessions
                ChatTarget.None -> if (what is Handoff.Quote) onOpen(newSessionAt(host, tree, what.payload))
            }
        },
        notice,
    )
}
