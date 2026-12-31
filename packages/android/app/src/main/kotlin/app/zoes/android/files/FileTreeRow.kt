package app.zoes.android.files

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zoes.android.R
import app.zoes.android.design.FileTypeIcon
import app.zoes.android.design.GradientSpinner
import app.zoes.android.design.HitTarget
import app.zoes.android.design.Motion
import app.zoes.android.design.ZIcon
import app.zoes.android.design.Zoes
import app.zoes.android.design.fades
import app.zoes.stores.FileRow
import app.zoes.stores.GitLetter

/** A file or folder in the tree; `count` is how many entries a listed folder holds. */
@Composable
fun FileTreeRow(row: FileRow, count: Int?, onClick: () -> Unit, onHold: () -> Unit, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    val colors = Zoes.colors
    val entry = row.entry
    val turn by animateFloatAsState(if (row.open) 90f else 0f, Motion.snappy(0.2), label = "chevron")
    Row(
        modifier.fillMaxWidth().combinedClickable(onClick = onClick, onLongClick = onHold)
            .semantics { if (entry.dir) stateDescription = if (row.open) "Expanded" else "Collapsed" }
            .heightIn(min = 40.dp).padding(start = 12.dp + 18.dp * row.depth, end = if (row.failure == null) 12.dp else 0.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(13.dp), contentAlignment = Alignment.Center) {
            if (entry.dir) ZIcon(R.drawable.ic_chevron_right, tint = colors.text3, size = 13.dp, modifier = Modifier.rotate(turn))
        }
        if (entry.dir) FolderIcon(row.open, 18.dp) else FileTypeIcon(entry.name, 18.dp)
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                entry.name, fontSize = 15.sp, fontWeight = if (entry.dir) FontWeight.Medium else FontWeight.Normal,
                color = if (entry.ignored == true) colors.text3 else colors.text, maxLines = 1, overflow = TextOverflow.MiddleEllipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (entry.link == true) ZIcon(R.drawable.ic_external, tint = colors.text3, size = 11.dp, label = "Link")
        }
        if (row.loading) GradientSpinner(10.dp)
        val letter = entry.git
        val failure = row.failure
        if (failure != null) {
            Text(failure, fontSize = 13.sp, color = colors.red, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 220.dp))
            Box(Modifier.size(HitTarget).fades(onClick = onRetry), contentAlignment = Alignment.Center) {
                ZIcon(R.drawable.ic_reload, tint = colors.accent, size = 16.dp, label = "Try Again")
            }
        } else if (count != null && letter == null) {
            Text("$count", fontSize = 13.sp, color = colors.text2)
        }
        if (letter != null) {
            Text(
                letter, fontSize = 13.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace, color = gitColor(letter),
                modifier = Modifier.semantics { stateDescription = GitLetter.word(letter) },
            )
        }
    }
}

@Composable
private fun gitColor(letter: String): Color = when (GitLetter.tone(letter)) {
    GitLetter.Tone.ADDED -> Zoes.colors.success
    GitLetter.Tone.LOST -> Zoes.colors.failed
    GitLetter.Tone.CHANGED -> Zoes.colors.waiting
}
