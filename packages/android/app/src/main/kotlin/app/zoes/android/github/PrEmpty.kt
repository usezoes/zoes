package app.zoes.android.github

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
import app.zoes.android.design.Zoes

/** Why a PR screen shows nothing else. It scrolls, so a pull still refreshes it. */
@Composable
fun PrEmpty(title: String, modifier: Modifier = Modifier, mood: Mood = Mood.WAITING, detail: String? = null, action: String? = null, onAction: () -> Unit = {}) {
    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(start = 40.dp, end = 40.dp, top = 120.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Mascot(mood, 112.dp)
        Text(title, style = Zoes.headline, color = Zoes.colors.text, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 8.dp))
        if (detail != null) Text(detail, style = Zoes.subheadline, color = Zoes.colors.text2, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 6.dp))
        if (action != null) ActionButton(action, onAction, Modifier.padding(top = 12.dp), kind = ActionKind.Secondary, size = ActionSize.Small)
    }
}
