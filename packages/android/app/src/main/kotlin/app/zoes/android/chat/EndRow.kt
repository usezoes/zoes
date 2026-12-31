package app.zoes.android.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.zoes.android.R
import app.zoes.android.design.Space
import app.zoes.android.design.ZIcon
import app.zoes.android.design.Zoes
import app.zoes.android.design.card
import app.zoes.chat.RowContent
import app.zoes.chat.TurnRef

@Composable
internal fun InterruptedRow(row: RowContent.Interrupted, onDetails: (TurnRef) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(row.text, style = ChatFont.fold, color = Zoes.colors.text2)
        row.details?.let { ViewDetails({ onDetails(it) }) }
    }
}

@Composable
internal fun ErrorRow(row: RowContent.Error, onDetails: (TurnRef) -> Unit) {
    val colors = Zoes.colors
    Column(verticalArrangement = Arrangement.spacedBy(Space.xs)) {
        Column(Modifier.fillMaxWidth().card().padding(Space.m), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(24.dp).background(colors.redBackground, RoundedCornerShape(7.dp)), contentAlignment = Alignment.Center) {
                    ZIcon(R.drawable.ic_warning, tint = colors.red, size = 14.dp)
                }
                Text("Error", Modifier.weight(1f), style = ChatFont.tool.copy(fontWeight = FontWeight.SemiBold), color = colors.text)
                CopyButton(row.text)
            }
            SelectionContainer { Text(row.text, style = ChatFont.tool, color = colors.text) }
        }
        row.details?.let { ViewDetails({ onDetails(it) }) }
    }
}

/** What to do with a reply once nothing works on in it, and how long it took. */
@Composable
internal fun FooterRow(row: RowContent.Footer, onDetails: (TurnRef) -> Unit, onRetry: (String) -> Unit) {
    var selecting by remember { mutableStateOf(false) }
    var fits by remember(row.stats) { mutableStateOf(true) }
    Row(horizontalArrangement = Arrangement.spacedBy(Space.xs), verticalAlignment = Alignment.CenterVertically) {
        row.details?.let { ViewDetails({ onDetails(it) }) }
        CopyButton(row.answer, "Copy answer")
        SmallButton(R.drawable.ic_text_select, "Select text", size = 17.dp) { selecting = true }
        row.retry?.let { SmallButton(R.drawable.ic_reload, "Retry this turn", onClick = { onRetry(it) }) }
        Text(
            row.stats, Modifier.weight(1f).alpha(if (fits) 1f else 0f), style = ChatFont.caption, color = Zoes.colors.text3, textAlign = TextAlign.End,
            maxLines = 1, softWrap = false, onTextLayout = { fits = !it.hasVisualOverflow },
        )
    }
    if (selecting) SelectTextSheet(row.answer, onClosed = { selecting = false })
}
