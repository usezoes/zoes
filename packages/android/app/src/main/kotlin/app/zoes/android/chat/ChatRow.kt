package app.zoes.android.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.zoes.android.R
import app.zoes.android.chat.asks.QuestionMarker
import app.zoes.android.design.AgentTile
import app.zoes.android.design.Space
import app.zoes.android.design.ZIcon
import app.zoes.android.design.Zoes
import app.zoes.android.design.card
import app.zoes.android.design.shimmer
import app.zoes.chat.Reveal
import app.zoes.chat.RowContent
import app.zoes.chat.TurnRef

/** What a row asks of the chat when tapped. */
@Stable
internal class RowActions(
    val retry: (pending: Int) -> Unit,
    val discard: (pending: Int) -> Unit,
    /** Sends a turn's prompt again. */
    val send: (prompt: String) -> Unit,
    val showDetails: (TurnRef) -> Unit,
    /** Opens the details of the reply holding a call, at that call. */
    val showCall: (id: String) -> Unit,
    val openAgent: (callId: String) -> Unit,
)

/** One row of the transcript. `waiting` says under a send when the agent reads it. */
@Composable
internal fun ChatRow(row: RowContent, provider: String, reveal: Reveal?, waiting: String?, on: RowActions) {
    when (row) {
        is RowContent.Prompt -> PromptBubble(row)
        is RowContent.Speaker -> Speaker(row.who, provider)
        is RowContent.Failed -> Column { row.calls.forEach { call -> call.agent?.let { SubAgentRow(call, it, provider) { on.openAgent(call.id) } } } }
        is RowContent.Notice -> NoticeRow(row.label, row.call?.let { { on.showCall(it) } })
        is RowContent.Note -> NoteRow(row.text, row.error)
        is RowContent.Tasks -> TasksCard(row.todos)
        is RowContent.Text -> TextRow(row, reveal)
        is RowContent.Question -> QuestionMarker(row.asked)
        is RowContent.Page -> PageRow(row.title)
        is RowContent.Compacted -> CompactedRow(row.auto)
        is RowContent.Interrupted -> InterruptedRow(row, on.showDetails)
        is RowContent.Error -> ErrorRow(row, on.showDetails)
        is RowContent.Footer -> FooterRow(row, on.showDetails, on.send)
        is RowContent.Working -> WorkingRow(row, onOpen = { row.details?.let(on.showDetails) })
        RowContent.Sending -> Text("Sending…", Modifier.padding(top = 6.dp).shimmer(), style = ChatFont.fold, color = Zoes.colors.text2)
        is RowContent.Pending -> PendingBubble(row.send, waiting, onRetry = { on.retry(row.send.key) }, onDiscard = { on.discard(row.send.key) })
    }
}

/** Who a reply is from, over it. */
@Composable
private fun Speaker(who: String, provider: String) {
    Row(Modifier.semantics(mergeDescendants = true) { heading() }, Arrangement.spacedBy(Space.s), Alignment.CenterVertically) {
        AgentTile(provider, 22.dp)
        Text(who, style = Zoes.groupHeader, color = Zoes.colors.text)
    }
}

/** A page the agent showed, which this app can't draw. */
@Composable
private fun PageRow(title: String) {
    Row(Modifier.fillMaxWidth().card().padding(Space.m), Arrangement.spacedBy(Space.m), Alignment.CenterVertically) {
        ZIcon(R.drawable.ic_globe, tint = Zoes.colors.text2, size = 18.dp)
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("Showed $title", style = ChatFont.tool, color = Zoes.colors.text)
            Text("Open it on the machine to see the page.", style = ChatFont.caption, color = Zoes.colors.text2)
        }
    }
}
