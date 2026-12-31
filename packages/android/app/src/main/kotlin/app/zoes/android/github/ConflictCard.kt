package app.zoes.android.github

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zoes.android.design.DotMatrix
import app.zoes.android.design.Dots
import app.zoes.android.design.Zoes
import app.zoes.android.design.card
import app.zoes.stores.ChatTarget

/** The PR can't merge until its branch and its base agree; the agent in the worktree can resolve it. `resolve` null without one. */
@Composable
fun ConflictCard(base: String, target: ChatTarget, resolve: (() -> Unit)?, enabled: Boolean, modifier: Modifier = Modifier) {
    val colors = Zoes.colors
    Column(modifier.fillMaxWidth().card().padding(14.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(16.dp), contentAlignment = Alignment.Center) { DotMatrix(Dots.CROSS, colors.red, 12.dp) }
            val title = buildAnnotatedString {
                append("Conflicts with ")
                withStyle(SpanStyle(fontFamily = FontFamily.Monospace, fontSize = 15.sp)) { append(base) }
            }
            Text(title, style = Zoes.rowTitle, fontWeight = FontWeight.SemiBold, color = colors.text)
        }
        Text(
            "Both branches changed the same code. GitHub can't merge until it's resolved.",
            style = Zoes.callout.copy(fontSize = 13.sp), color = colors.text2, modifier = Modifier.padding(top = 2.dp),
        )
        if (resolve != null) SendButton(target.title("Resolve with"), target.provider, resolve, enabled, Modifier.padding(top = 12.dp))
    }
}
