package app.zoes.android.design

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** A strip over a screen about its machine's link. With no `icon` it is working on it. */
@Composable
fun Banner(text: String, modifier: Modifier = Modifier, @DrawableRes icon: Int? = null, action: String? = null, onAction: () -> Unit = {}) {
    val colors = Zoes.colors
    Row(
        modifier.fillMaxWidth().card().heightIn(min = 40.dp).padding(start = 12.dp, end = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon == null) GradientSpinner(9.dp) else ZIcon(icon, tint = colors.text2, size = 15.dp)
        Text(
            text, fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium, color = colors.text, maxLines = 2, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(vertical = 8.dp),
        )
        if (action != null) {
            Box(
                Modifier.fades(onClick = onAction).padding(vertical = 8.dp).height(28.dp).background(colors.surface, CircleShape)
                    .border(1.dp, colors.line, CircleShape).padding(horizontal = 12.dp),
                contentAlignment = Alignment.Center,
            ) { Text(action, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = colors.text) }
        }
    }
}
