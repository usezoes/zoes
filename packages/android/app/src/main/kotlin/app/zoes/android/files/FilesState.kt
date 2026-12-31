package app.zoes.android.files

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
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
import app.zoes.android.design.Mascot
import app.zoes.android.design.Mood
import app.zoes.android.design.ZIcon
import app.zoes.android.design.Zoes

/** Why a files screen shows nothing, centred: the mascot, or `icon` for what a file is that can't be shown. */
@Composable
fun FilesState(
    title: String,
    modifier: Modifier = Modifier,
    mood: Mood = Mood.WAITING,
    icon: Int? = null,
    detail: String? = null,
    action: String? = null,
    onAction: () -> Unit = {},
) {
    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(horizontal = 40.dp, vertical = 80.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (icon == null) Mascot(mood, 72.dp, Modifier.padding(bottom = 10.dp))
        else ZIcon(icon, tint = Zoes.colors.text3, size = 28.dp, modifier = Modifier.padding(bottom = 10.dp))
        Text(title, style = Zoes.headline, color = Zoes.colors.text, textAlign = TextAlign.Center)
        if (detail != null) Text(detail, style = Zoes.subheadline, color = Zoes.colors.text2, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 4.dp))
        if (action != null) ActionButton(action, onAction, Modifier.padding(top = 12.dp), kind = ActionKind.Secondary, size = ActionSize.Small)
    }
}
