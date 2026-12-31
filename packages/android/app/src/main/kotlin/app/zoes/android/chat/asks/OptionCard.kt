package app.zoes.android.chat.asks

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.zoes.android.R
import app.zoes.android.design.Motion
import app.zoes.android.design.Radius
import app.zoes.android.design.Space
import app.zoes.android.design.ZIcon
import app.zoes.android.design.Zoes
import app.zoes.android.design.fades
import app.zoes.chat.Choice

@Composable
fun OptionCard(choice: Choice, multi: Boolean, picked: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val colors = Zoes.colors
    val shape = RoundedCornerShape(Radius.popover)
    Row(
        Modifier.fillMaxWidth().semantics { selected = picked }.fades(enabled, if (multi) Role.Checkbox else Role.RadioButton, onClick)
            .background(if (picked) colors.accentBackground else colors.surface, shape)
            .border(if (picked) 1.3.dp else 1.dp, if (picked) colors.accent else colors.line, shape)
            .heightIn(min = 56.dp).padding(horizontal = 14.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(Space.m),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Mark(multi, picked)
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(choice.label, style = Zoes.rowTitle, color = colors.text)
            if (choice.description.isNotEmpty()) Text(choice.description, style = Zoes.meta, color = colors.text2)
        }
    }
}

@Composable
private fun Mark(multi: Boolean, picked: Boolean) {
    val colors = Zoes.colors
    val shape = RoundedCornerShape(if (multi) 7.dp else 11.dp)
    val fill by animateColorAsState(if (picked) colors.accent else colors.accent.copy(alpha = 0f), Motion.easeOut(120), label = "fill")
    val edge by animateColorAsState(if (picked) Color.Transparent else colors.text3.copy(alpha = 0.6f), Motion.easeOut(120), label = "edge")
    val check by animateFloatAsState(if (picked) 1f else 0f, Motion.easeOut(120), label = "check")
    Box(Modifier.size(22.dp).background(fill, shape).border(1.5.dp, edge, shape), contentAlignment = Alignment.Center) {
        ZIcon(R.drawable.ic_check, tint = colors.textInverse, size = 14.dp, modifier = Modifier.alpha(check))
    }
}
