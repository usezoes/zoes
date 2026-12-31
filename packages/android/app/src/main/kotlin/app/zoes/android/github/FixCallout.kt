package app.zoes.android.github

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.zoes.android.design.Zoes
import app.zoes.android.design.card
import app.zoes.domain.PullRequestText
import app.zoes.stores.ChatTarget

/** What there is to fix on the PR, with Send all to its agent; a phone that may only watch is told how to get it. */
@Composable
fun FixCallout(checks: Int, comments: Int, target: ChatTarget, send: (() -> Unit)?, canDrive: Boolean, machine: String, online: Boolean, modifier: Modifier = Modifier) {
    val colors = Zoes.colors
    val (title, detail) = PullRequestText.fixSummary(checks, comments)
    Column(modifier.fillMaxWidth().card().padding(14.dp)) {
        Text(title, style = Zoes.rowTitle, fontWeight = FontWeight.SemiBold, color = colors.text)
        Text(detail, style = Zoes.meta, color = colors.text2, modifier = Modifier.padding(top = 2.dp))
        if (send != null) SendButton(target.title("Send all to"), target.provider, send, online, Modifier.padding(top = 12.dp))
        if (!canDrive) {
            Text("This device can only watch on $machine. Pair it again to send prompts.", style = Zoes.meta, color = colors.text2, modifier = Modifier.padding(top = 8.dp))
        }
    }
}
