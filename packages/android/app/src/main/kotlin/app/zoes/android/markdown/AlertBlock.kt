package app.zoes.android.markdown

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.zoes.android.R
import app.zoes.android.design.ZIcon
import app.zoes.android.design.Zoes
import app.zoes.markdown.MdAlertKind
import app.zoes.markdown.MdBlock

@Composable
internal fun AlertBlock(alert: MdBlock.Alert, ink: Ink) {
    val accent = Color(0xFF000000.toInt() or alert.kind.rgb)
    val gap = (ink.style.gap / 2).scaled()
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .background(Zoes.colors.fill2)
            .drawBehind { drawRect(accent, size = Size(4.dp.toPx(), size.height)) }
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .semantics(mergeDescendants = true) {},
        verticalArrangement = Arrangement.spacedBy(gap),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.height(ink.style.line.scaled()), contentAlignment = Alignment.Center) {
                ZIcon(icon(alert.kind), tint = accent, size = (ink.style.body * 1.1f).scaled())
            }
            InlineText(alert.title, ink.copy(fade = null), weight = FontWeight.SemiBold, color = accent)
        }
        if (alert.body.isNotEmpty()) Blocks(alert.body, ink, gap = gap)
    }
}

@DrawableRes
private fun icon(kind: MdAlertKind): Int = when (kind) {
    MdAlertKind.NOTE -> R.drawable.ic_info
    MdAlertKind.TIP -> R.drawable.ic_bulb
    MdAlertKind.IMPORTANT -> R.drawable.ic_comment
    MdAlertKind.WARNING, MdAlertKind.CAUTION -> R.drawable.ic_warning
}
