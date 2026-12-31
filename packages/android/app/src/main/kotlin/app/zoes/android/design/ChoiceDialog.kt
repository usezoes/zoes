package app.zoes.android.design

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

class Choice(val title: String, val destructive: Boolean = false, val onClick: () -> Unit)

/** A title, maybe a line under it, and the things to do, over Cancel. */
@Composable
fun ChoiceDialog(title: String, onDismiss: () -> Unit, choices: List<Choice>, message: String? = null) {
    val colors = Zoes.colors
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.sheet,
        title = { Text(title, style = Zoes.headline, color = colors.text) },
        text = message?.let { { Text(it, style = Zoes.callout, color = colors.text2) } },
        confirmButton = {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
                choices.forEach { choice ->
                    TextButton(
                        onClick = {
                            onDismiss()
                            choice.onClick()
                        },
                        modifier = Modifier.heightIn(min = HitTarget),
                    ) { Text(choice.title, style = Zoes.headline, color = if (choice.destructive) colors.red else colors.text, textAlign = TextAlign.End) }
                }
                TextButton(onClick = onDismiss, modifier = Modifier.padding(top = 4.dp)) { Text("Cancel", style = Zoes.callout, color = colors.text2) }
            }
        },
    )
}
