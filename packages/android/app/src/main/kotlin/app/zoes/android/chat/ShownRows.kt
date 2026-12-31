package app.zoes.android.chat

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import app.zoes.chat.PendingSend
import app.zoes.chat.Reveal
import app.zoes.chat.RowBuilder
import app.zoes.chat.RowItem
import app.zoes.chat.streamIn
import app.zoes.chat.textLengths
import app.zoes.stores.ChatState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.withContext

/** What the rows are made from. */
internal data class RowSource(val chat: ChatState, val provider: String, val model: String?, val asking: Boolean)

/** The rows the list draws, and how far each streaming message is let out. */
@Immutable
internal class ShownRows(val source: RowSource, was: ShownRows?) {
    val chat get() = source.chat
    val items: List<RowItem>
    val reveals: Map<String, Reveal>
    private val lengths = textLengths(chat.transcript)

    init {
        val now = System.currentTimeMillis()
        // Only what comes after the first page was written while it was watched.
        reveals = if (was == null || !was.chat.loaded) emptyMap() else streamIn(was.reveals, was.lengths, chat.transcript, now)
        items = RowBuilder(
            chat.transcript, chat.rows, chat.ids, chat.outgoing.map { PendingSend(it.key, it.text, it.failure != null) }, source.provider, source.model, source.asking,
            chat.stopping, now,
        ).items()
    }
}

/** Reads the whole chat, so past the first time it runs off the main thread, and only on the latest of a burst. */
@Composable
internal fun rememberShownRows(source: RowSource): ShownRows {
    val latest by rememberUpdatedState(source)
    var shown by remember { mutableStateOf(ShownRows(source, null)) }
    LaunchedEffect(Unit) {
        snapshotFlow { latest }.conflate().collect { next ->
            val was = shown
            if (next !== was.source) shown = withContext(Dispatchers.Default) { ShownRows(next, was) }
        }
    }
    return shown
}
