package app.zoes.android.design

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** One of the desktop's icons (`scripts/icons.py`), tinted. `label` is read aloud; null for decoration. */
@Composable
fun ZIcon(@DrawableRes id: Int, tint: Color = Zoes.colors.text, size: Dp = 20.dp, label: String? = null, modifier: Modifier = Modifier) {
    Icon(painterResource(id), contentDescription = label, tint = tint, modifier = modifier.size(size))
}
