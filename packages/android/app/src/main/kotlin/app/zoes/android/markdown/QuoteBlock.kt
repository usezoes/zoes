package app.zoes.android.markdown

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.dp
import app.zoes.android.design.Zoes
import app.zoes.markdown.MdBlock

@Composable
internal fun QuoteBlock(quote: MdBlock.Quote, ink: Ink) {
    val accent = Zoes.colors.accent
    Blocks(
        quote.blocks,
        ink,
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(topEnd = 6.dp, bottomEnd = 6.dp))
            .drawBehind {
                drawRect(accent.copy(alpha = 0.05f))
                drawRect(accent.copy(alpha = 0.6f), size = Size(2.dp.toPx(), size.height))
            }
            .padding(start = 12.dp, end = 10.dp, top = 6.dp, bottom = 6.dp),
        gap = (ink.style.gap / 2).scaled(),
    )
}
