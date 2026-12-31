package app.zoes.android.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.zoes.android.R
import app.zoes.android.design.HitTarget
import app.zoes.android.design.StatusMark
import app.zoes.android.design.ZIcon
import app.zoes.android.design.Zoes
import app.zoes.android.design.fades
import app.zoes.android.design.rowPress
import app.zoes.domain.StartingRow
import app.zoes.domain.Status

/** A session being started, listed where it will run until it does. */
@Composable
fun LaunchingRow(row: StartingRow, onOpen: () -> Unit, onRetry: () -> Unit, onDismiss: () -> Unit) {
    val colors = Zoes.colors
    Row(
        Modifier.fillMaxWidth().rowPress(onClick = onOpen).heightIn(min = 60.dp).padding(horizontal = FlatRow.margin, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(FlatRow.gap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(FlatRow.tile), Alignment.Center) { StatusMark(if (row.failed) Status.FAILED else Status.WORKING) }
        Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
            Text(row.title, style = Zoes.headline, color = colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(row.doing, style = Zoes.meta, color = if (row.failed) colors.red else colors.text2, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (row.failed) {
            Box(Modifier.heightIn(min = HitTarget).fades(onClick = onRetry), Alignment.Center) {
                Text("Try Again", style = Zoes.subheadline.copy(fontWeight = FontWeight.SemiBold), color = colors.accent)
            }
            Box(Modifier.size(HitTarget).fades(onClick = onDismiss), Alignment.Center) { ZIcon(R.drawable.ic_x, tint = colors.accent, size = 17.dp, label = "Dismiss") }
        }
    }
}
