package app.zoes.android.files

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import app.zoes.android.R
import app.zoes.android.design.CircleButton
import app.zoes.android.design.TextInput
import app.zoes.android.design.ZIcon
import app.zoes.android.design.Zoes
import app.zoes.android.design.glass

/** Find in the file: the query, which match of how many, and the steps between them. */
@Composable
fun FindBar(query: TextFieldState, position: String, hasMatches: Boolean, step: (Int) -> Unit, modifier: Modifier = Modifier) {
    val colors = Zoes.colors
    val focus = remember { FocusRequester() }
    Row(
        modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.weight(1f).glass(CircleShape).heightIn(min = 44.dp).padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ZIcon(R.drawable.ic_search, tint = colors.text3, size = 16.dp)
            TextInput(
                query, "Find", "Find", Modifier.weight(1f).focusRequester(focus), style = Zoes.subheadline.copy(fontFamily = FontFamily.Monospace),
                singleLine = true, keyboard = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Search), onSubmit = { step(1) },
            )
            Text(position, style = Zoes.meta, color = colors.text2, maxLines = 1)
        }
        CircleButton(R.drawable.ic_chevron_up, "Previous Match", { step(-1) }, size = 44.dp, enabled = hasMatches)
        CircleButton(R.drawable.ic_chevron_down, "Next Match", { step(1) }, size = 44.dp, enabled = hasMatches)
    }
    LaunchedEffect(Unit) { focus.requestFocus() }
}
