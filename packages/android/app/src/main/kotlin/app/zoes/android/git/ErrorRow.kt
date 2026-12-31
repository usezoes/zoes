package app.zoes.android.git

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.zoes.android.R
import app.zoes.android.design.HitTarget
import app.zoes.android.design.ZIcon
import app.zoes.android.design.Zoes
import app.zoes.android.design.card
import app.zoes.android.design.fades

@Composable
fun ErrorRow(message: String, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    val colors = Zoes.colors
    Row(modifier.fillMaxWidth().card().padding(start = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
        ZIcon(R.drawable.ic_warning, tint = colors.red, size = 18.dp, modifier = Modifier.padding(top = 13.dp))
        SelectionContainer(Modifier.weight(1f).padding(vertical = 10.dp)) { Text(message, style = Zoes.body, color = colors.red) }
        Box(Modifier.size(HitTarget).fades(onClick = onDismiss), contentAlignment = Alignment.Center) {
            ZIcon(R.drawable.ic_x, tint = colors.accent, size = 16.dp, label = "Dismiss")
        }
    }
}
