package app.zoes.android.git

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.zoes.android.R
import app.zoes.android.design.ZIcon
import app.zoes.android.design.Zoes
import app.zoes.android.design.typeOf

/** A file's type on a tile of its own colour, as a flat list's rows lead with it. */
@Composable
fun FileTile(path: String, size: Dp, modifier: Modifier = Modifier) {
    val colors = Zoes.colors
    val type = typeOf(path)
    // A type's colour alone is too dim to read on dark.
    val tint = type?.color?.let { if (colors.dark) lerp(it, Color.White, 0.45f) else it } ?: colors.text2
    val shape = RoundedCornerShape(size * 0.29f)
    Box(
        modifier.size(size).background(colors.surface, shape).background(tint.copy(alpha = 0.11f), shape)
            .border(1.dp, tint.copy(alpha = 0.2f), shape).clearAndSetSemantics {},
        contentAlignment = Alignment.Center,
    ) {
        if (type == null) ZIcon(R.drawable.ic_file, tint = tint, size = size * 0.46f)
        else {
            val points = with(LocalDensity.current) { (size * if (type.label.length > 2) 0.28f else 0.33f).toSp() }
            Text(type.label, fontSize = points, lineHeight = points, fontWeight = FontWeight.Bold, color = tint, maxLines = 1)
        }
    }
}
