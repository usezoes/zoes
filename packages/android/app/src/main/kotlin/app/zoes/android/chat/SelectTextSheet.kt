package app.zoes.android.chat

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.zoes.android.design.Detent
import app.zoes.android.design.Sheet
import app.zoes.android.design.SheetHeader
import app.zoes.android.design.Zoes

/** A reply's text to select in and copy from, as the chat's own can't be. */
@Composable
internal fun SelectTextSheet(text: String, onClosed: () -> Unit) {
    Sheet(onClosed, Detent.Large, fill = Zoes.colors.bg) { close ->
        SheetHeader("Select Text", close, cancel = "", action = "Done", onAction = close)
        SelectionContainer(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding()) {
            Text(text, Modifier.padding(horizontal = 17.dp, vertical = 16.dp), style = Zoes.body, color = Zoes.colors.text)
        }
    }
}
