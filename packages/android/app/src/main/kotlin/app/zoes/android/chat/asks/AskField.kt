package app.zoes.android.chat.asks

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.zoes.android.design.HitTarget
import app.zoes.android.design.ZIcon
import app.zoes.android.design.Zoes

/** Words for an answer: what to do instead, or something none of the options say. */
@Composable
fun AskField(state: TextFieldState, hint: String, radius: Dp, lines: Int, modifier: Modifier = Modifier, enabled: Boolean = true, @DrawableRes icon: Int? = null) {
    val colors = Zoes.colors
    val shape = RoundedCornerShape(radius)
    BasicTextField(
        state, modifier.fillMaxWidth().semantics { contentDescription = hint }, enabled = enabled, textStyle = Zoes.body.copy(color = colors.text),
        cursorBrush = SolidColor(colors.accent), lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = lines),
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        decorator = { field ->
            Row(
                Modifier.background(colors.surface, shape).border(1.dp, colors.line, shape).heightIn(min = HitTarget).padding(horizontal = 14.dp, vertical = 10.dp),
                Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
            ) {
                if (icon != null) ZIcon(icon, tint = colors.text3, size = 16.dp)
                Box(Modifier.weight(1f)) {
                    if (state.text.isEmpty()) Text(hint, style = Zoes.body, color = colors.text3, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    field()
                }
            }
        },
    )
}
