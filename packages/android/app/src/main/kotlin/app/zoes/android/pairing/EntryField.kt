package app.zoes.android.pairing

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zoes.android.design.Radius
import app.zoes.android.design.Zoes

/** One line of an address or a code, ringed while it is being typed in. */
@Composable
fun EntryField(state: TextFieldState, prompt: String, label: String, mono: Boolean = false, onSubmit: (() -> Unit)? = null) {
    val colors = Zoes.colors
    var focused by remember { mutableStateOf(false) }
    val style = if (mono || state.text.isNotEmpty()) Zoes.subheadline.copy(fontFamily = FontFamily.Monospace) else Zoes.callout.copy(fontSize = 16.sp)
    BasicTextField(
        state,
        modifier = Modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused }.semantics { contentDescription = label },
        textStyle = style.copy(color = colors.text),
        cursorBrush = SolidColor(colors.accent),
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Next),
        onKeyboardAction = { perform -> onSubmit?.invoke() ?: perform() },
        lineLimits = TextFieldLineLimits.SingleLine,
        decorator = { field ->
            Box(
                Modifier.border(3.dp, if (focused) colors.fill else Color.Transparent, RoundedCornerShape(Radius.card + 2.dp)).padding(1.5.dp)
                    .background(colors.surface, RoundedCornerShape(Radius.card))
                    .border(1.dp, if (focused) colors.text else colors.line, RoundedCornerShape(Radius.card))
                    .height(44.dp).padding(horizontal = 12.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (state.text.isEmpty()) Text(prompt, style = style, color = colors.text3)
                field()
            }
        },
    )
}
