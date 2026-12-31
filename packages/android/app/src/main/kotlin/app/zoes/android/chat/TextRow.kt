package app.zoes.android.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import app.zoes.android.R
import app.zoes.android.design.ZIcon
import app.zoes.android.design.Zoes
import app.zoes.android.markdown.Markdown
import app.zoes.android.markdown.StreamFade
import app.zoes.chat.Reveal
import app.zoes.chat.RowContent

/** One markdown block of the agent's text, let out word by word while it streams; a plan's first block gets a header. */
@Composable
internal fun TextRow(row: RowContent.Text, reveal: Reveal?) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (row.planHeader) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                ZIcon(R.drawable.ic_list_checks, tint = Zoes.colors.text2, size = 14.dp)
                Text("Plan", style = ChatFont.fold, color = Zoes.colors.text2)
            }
        }
        if (reveal != null && reveal.reaches(row.offset + row.text.length)) Revealing(row, reveal) else Markdown(row.text)
    }
}

@Composable
private fun Revealing(row: RowContent.Text, reveal: Reveal) {
    val now = remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(reveal) {
        do {
            withFrameNanos {}
            now.longValue = System.currentTimeMillis()
        } while (reveal.moving(now.longValue))
    }
    val shown by remember(row, reveal) { derivedStateOf { row.text.take(reveal.cut(row.text, now.longValue, row.offset)) } }
    val fade = remember(row, reveal) { StreamFade { if (reveal.past(row.offset + row.text.length, now.longValue)) null else reveal.pace(now.longValue) } }
    Markdown(shown, fade = fade)
}
