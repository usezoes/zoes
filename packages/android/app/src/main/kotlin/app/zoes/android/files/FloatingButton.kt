package app.zoes.android.files

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.zoes.android.design.ZIcon
import app.zoes.android.design.Zoes
import app.zoes.android.design.glass
import app.zoes.android.design.pressable

/** A control floating over the code: a glass circle, or a solid capsule for the bar's `primary`. */
@Composable
fun FloatingButton(icon: Int, label: String, onClick: () -> Unit, modifier: Modifier = Modifier, primary: Boolean = false) {
    val colors = Zoes.colors
    val ink = if (primary) colors.textInverse else colors.text
    Row(
        modifier.pressable(onClick = onClick).then(if (primary) Modifier.background(colors.text, CircleShape) else Modifier.glass(CircleShape))
            .heightIn(min = 50.dp).widthIn(min = 50.dp).padding(horizontal = if (primary) 16.dp else 0.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ZIcon(icon, tint = ink, size = 18.dp, label = label.takeUnless { primary })
        if (primary) Text(label, style = Zoes.callout, fontWeight = FontWeight.SemiBold, color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
