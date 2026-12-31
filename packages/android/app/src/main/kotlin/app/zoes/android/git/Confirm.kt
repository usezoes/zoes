package app.zoes.android.git

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import app.zoes.android.design.Zoes

/** The question before something that can't be taken back. */
@Composable
fun Confirm(title: String, message: String, action: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val colors = Zoes.colors
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surface,
        title = { Text(title, style = Zoes.headline, color = colors.text) },
        text = { Text(message, style = Zoes.callout, color = colors.text2) },
        confirmButton = {
            TextButton(onClick = {
                onDismiss()
                onConfirm()
            }) { Text(action, style = Zoes.headline, color = colors.red) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", style = Zoes.callout, color = colors.text) } },
    )
}
