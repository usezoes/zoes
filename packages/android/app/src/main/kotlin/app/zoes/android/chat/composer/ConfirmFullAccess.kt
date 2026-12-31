package app.zoes.android.chat.composer

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import app.zoes.android.design.Zoes
import app.zoes.domain.AgentName

/** Asks before Full: on a phone, skipping every approval is a tap away. */
@Composable
fun ConfirmFullAccess(provider: String, onDone: () -> Unit, action: String = "Switch to Full", onConfirm: () -> Unit) {
    val colors = Zoes.colors
    AlertDialog(
        onDismissRequest = onDone,
        containerColor = colors.surface,
        title = { Text("Skip every approval?", style = Zoes.headline, color = colors.text) },
        text = { Text("${AgentName.who(provider)} will run commands and change files without asking.", style = Zoes.callout, color = colors.text2) },
        confirmButton = {
            TextButton(onClick = {
                onConfirm()
                onDone()
            }) { Text(action, style = Zoes.headline, color = colors.red) }
        },
        dismissButton = { TextButton(onClick = onDone) { Text("Cancel", style = Zoes.callout, color = colors.text) } },
    )
}
