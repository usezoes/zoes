package app.zoes.android.github

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import app.zoes.android.design.Zoes

@Composable
fun PrErrorDialog(why: String, onDismiss: () -> Unit) {
    val colors = Zoes.colors
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.sheet,
        title = { Text("Pull request", style = Zoes.headline, color = colors.text) },
        text = { Text(why, style = Zoes.callout, color = colors.text2) },
        confirmButton = { TextButton(onClick = onDismiss) { Text("OK", style = Zoes.headline, color = colors.text) } },
    )
}
