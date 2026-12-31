package app.zoes.android.github

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.zoes.android.design.Zoes
import app.zoes.domain.PrTone

@Composable
fun PrPill(text: String, tone: PrTone, modifier: Modifier = Modifier) {
    Box(modifier.background(tone.wash(), CircleShape).heightIn(min = 20.dp).padding(horizontal = 8.dp), contentAlignment = Alignment.Center) {
        Text(text, style = Zoes.meta, fontWeight = FontWeight.Medium, color = tone.ink(), maxLines = 1)
    }
}
