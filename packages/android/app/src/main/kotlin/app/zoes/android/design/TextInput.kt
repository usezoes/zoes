package app.zoes.android.design

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle

/** A bare field with the hint it shows while empty; the frame around it is the caller's. `label` is read aloud. */
@Composable
fun TextInput(
    state: TextFieldState,
    hint: String,
    label: String,
    modifier: Modifier = Modifier,
    style: TextStyle = Zoes.body,
    enabled: Boolean = true,
    singleLine: Boolean = false,
    keyboard: KeyboardOptions = KeyboardOptions.Default,
    onSubmit: (() -> Unit)? = null,
) {
    val colors = Zoes.colors
    Box(modifier) {
        if (state.text.isEmpty()) Text(hint, style = style, color = colors.text3)
        BasicTextField(
            state = state,
            enabled = enabled,
            textStyle = style.copy(color = colors.text),
            cursorBrush = SolidColor(colors.accent),
            keyboardOptions = keyboard,
            onKeyboardAction = onSubmit?.let { submit -> KeyboardActionHandler { submit() } },
            lineLimits = if (singleLine) TextFieldLineLimits.SingleLine else TextFieldLineLimits.Default,
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = label },
        )
    }
}
