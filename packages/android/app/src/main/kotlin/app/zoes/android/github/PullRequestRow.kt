package app.zoes.android.github

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.zoes.android.design.RowHeight
import app.zoes.android.design.Seal
import app.zoes.android.design.StatusMark
import app.zoes.android.design.Zoes
import app.zoes.android.design.rowPress
import app.zoes.domain.PullRequestText
import app.zoes.domain.PullRequestText.ChecksKind
import app.zoes.domain.Status
import app.zoes.wire.PrItem

@Composable
fun PullRequestRow(item: PrItem, onClick: () -> Unit) {
    val colors = Zoes.colors
    val status = PullRequestText.listStatus(item.state, item.checks)
    Row(
        Modifier.fillMaxWidth().rowPress(onClick = onClick).semantics(mergeDescendants = true) {}.heightIn(min = RowHeight.double).padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(28.dp), contentAlignment = Alignment.Center) { PrGlyphMark(item.state, item.draft) }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row {
                Text("#${item.number} · ", style = Zoes.meta, color = colors.text2)
                Text(item.tree.substringAfterLast('/'), style = Zoes.branch, color = colors.text2, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
            }
            Text(item.title, style = Zoes.rowTitle, color = colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
            when (status.kind) {
                ChecksKind.FAILED -> StatusMark(Status.FAILED, 12.dp)
                ChecksKind.WORKING -> StatusMark(Status.WORKING, 12.dp)
                ChecksKind.PASSED -> Seal(14.dp)
                null -> Unit
            }
            Text(status.text, style = Zoes.meta, color = colors.text3, maxLines = 1)
        }
    }
}
