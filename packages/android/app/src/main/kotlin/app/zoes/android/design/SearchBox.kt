package app.zoes.android.design

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import app.zoes.android.R

/** A search or filter field. `floating` draws it as glass, for one over a list. */
@Composable
fun SearchBox(query: TextFieldState, hint: String, modifier: Modifier = Modifier, floating: Boolean = false, onSubmit: (() -> Unit)? = null) {
    val face = if (floating) Modifier.floating(CircleShape).glass(CircleShape) else Modifier.card()
    Row(
        modifier.fillMaxWidth().then(face).heightIn(min = if (floating) 50.dp else 44.dp).padding(start = if (floating) 16.dp else 12.dp, end = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ZIcon(R.drawable.ic_search, tint = Zoes.colors.text3, size = 17.dp)
        TextInput(query, hint, hint, Modifier.weight(1f), singleLine = true, keyboard = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Search), onSubmit = onSubmit)
        if (query.text.isNotEmpty()) {
            Box(Modifier.size(HitTarget).fades { query.clearText() }, contentAlignment = Alignment.Center) {
                ZIcon(R.drawable.ic_circle_x, tint = Zoes.colors.text3, size = 18.dp, label = "Clear")
            }
        }
    }
}
