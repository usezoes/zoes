package app.zoes.android.github

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zoes.android.design.AgentTile
import app.zoes.android.design.Zoes
import app.zoes.android.design.fades
import app.zoes.android.design.rememberHaptics

/** A small primary button that hands something to an agent, behind that agent's tile. */
@Composable
fun SendButton(title: String, provider: String?, onClick: () -> Unit, enabled: Boolean, modifier: Modifier = Modifier) {
    val haptics = rememberHaptics()
    val shape = RoundedCornerShape(16.dp)
    Row(
        modifier.fillMaxWidth().alpha(if (enabled) 1f else 0.45f).fades(enabled) {
            haptics.tap()
            onClick()
        }.background(Zoes.colors.text, shape).heightIn(min = 32.dp).padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (provider != null) AgentTile(provider, 16.dp)
        Text(title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Zoes.colors.textInverse, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
