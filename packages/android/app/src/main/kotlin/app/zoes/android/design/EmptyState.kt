package app.zoes.android.design

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/** A list or a screen with nothing in it: the mascot, what that means, and at most one thing to do about it. */
@Composable
fun EmptyState(title: String, modifier: Modifier = Modifier, mood: Mood = Mood.WAITING, detail: String? = null, action: String? = null, onAction: () -> Unit = {}) {
    Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Mascot(mood, 72.dp, Modifier.padding(bottom = 10.dp))
        Text(title, style = Zoes.headline, color = Zoes.colors.text, textAlign = TextAlign.Center)
        if (detail != null) Text(detail, style = Zoes.subheadline, color = Zoes.colors.text2, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 4.dp))
        if (action != null) ActionButton(action, onAction, Modifier.padding(top = 12.dp), kind = ActionKind.Secondary, size = ActionSize.Small)
    }
}
