package app.zoes.android.chat

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.zoes.android.R
import app.zoes.android.design.CircleButton
import app.zoes.android.design.Detent
import app.zoes.android.design.EmptyState
import app.zoes.android.design.Mood
import app.zoes.android.design.Sheet
import app.zoes.android.design.Zoes
import app.zoes.chat.Transcript
import app.zoes.chat.TurnRef
import app.zoes.chat.TurnWork

/** A reply whose details are open, and the call in it to bring into view. */
internal data class TurnDetails(val turn: TurnRef, val call: String? = null)

/** What the agent did in one reply. It follows its own reply as the chat streams, pages in or reconnects, never the newest. */
@Composable
internal fun TurnSheet(transcript: Transcript, details: TurnDetails, provider: String, cwd: String, onOpenAgent: (String) -> Unit, onClosed: () -> Unit) {
    val work = remember(transcript, details) { TurnWork.of(transcript, details.turn) }
    Sheet(onClosed, Detent.Part(0.85f), fill = Zoes.colors.bg) { close ->
        Box(Modifier.fillMaxWidth().padding(horizontal = 14.dp).heightIn(min = 52.dp)) {
            CircleButton(R.drawable.ic_x, "Close", close, Modifier.align(Alignment.CenterStart))
            Text("Activity", Modifier.align(Alignment.Center).semantics { heading() }, style = Zoes.headline, color = Zoes.colors.text)
        }
        if (work != null) {
            TurnActivity(work, provider, cwd, details.call) { call ->
                close()
                onOpenAgent(call)
            }
        } else {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { EmptyState("This turn isn’t in the chat any more", mood = Mood.STUCK) }
        }
    }
}
