package app.zoes.android.pairing

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.zoes.android.design.CircleButton
import app.zoes.android.design.RowHeight
import app.zoes.android.design.Zoes

/** A pairing screen's header: the way back, a title over the middle, and what the screen does at the end. */
@Composable
fun PairingBar(
    @DrawableRes icon: Int,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    title: String? = null,
    titleColor: Color = Zoes.colors.text,
    trailing: @Composable () -> Unit = {},
) {
    Box(modifier.fillMaxWidth().padding(horizontal = 12.dp).height(RowHeight.topBar)) {
        CircleButton(icon, label, onClick, Modifier.align(Alignment.CenterStart), size = 36.dp)
        if (title != null) Text(title, style = Zoes.headline, color = titleColor, modifier = Modifier.align(Alignment.Center).semantics { heading() })
        Box(Modifier.align(Alignment.CenterEnd)) { trailing() }
    }
}
