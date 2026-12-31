package app.zoes.android.design

import androidx.annotation.DrawableRes
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** A round floating control in a bar: back, settings, more. `ghost` draws its edge alone. */
@Composable
fun CircleButton(
    @DrawableRes icon: Int,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
    ghost: Boolean = false,
    enabled: Boolean = true,
) {
    Box(modifier.size(HitTarget).alpha(if (enabled) 1f else 0.35f).pressable(enabled, onClick = onClick), contentAlignment = Alignment.Center) {
        Box(
            Modifier.size(size).then(if (ghost) Modifier.border(1.dp, Zoes.colors.line, CircleShape) else Modifier.glass(CircleShape)),
            contentAlignment = Alignment.Center,
        ) { ZIcon(icon, size = 19.dp, label = label) }
    }
}
