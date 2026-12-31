package app.zoes.android.git

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.zoes.android.design.ActionButton
import app.zoes.android.design.ActionKind
import app.zoes.android.design.ActionSize
import app.zoes.android.design.ZIcon
import app.zoes.android.design.Zoes

/** A git screen with nothing to draw: why, and a way to try again when there is one. */
@Composable
fun EmptyPane(title: String, @DrawableRes icon: Int, modifier: Modifier = Modifier, detail: String? = null, retry: (() -> Unit)? = null) {
    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(32.dp),
        verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        ZIcon(icon, tint = Zoes.colors.text3, size = 28.dp, modifier = Modifier.padding(bottom = 10.dp))
        Text(title, style = Zoes.headline, color = Zoes.colors.text, textAlign = TextAlign.Center)
        if (detail != null) Text(detail, style = Zoes.subheadline, color = Zoes.colors.text2, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 4.dp))
        if (retry != null) ActionButton("Try Again", retry, Modifier.padding(top = 12.dp), kind = ActionKind.Secondary, size = ActionSize.Small)
    }
}
