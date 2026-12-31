package app.zoes.android.design

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** A confirmation from the bottom: what is about to happen, the one thing that does it, and Cancel. */
@Composable
fun ActionSheet(title: String, message: String, action: String, onAction: () -> Unit, onDismiss: () -> Unit) {
    val colors = Zoes.colors
    val shape = RoundedCornerShape(14.dp)
    Sheet(onDismiss, fill = Color.Transparent, grabber = false) { close ->
        Column(Modifier.navigationBarsPadding().padding(start = 8.dp, end = 8.dp, bottom = 8.dp), Arrangement.spacedBy(8.dp)) {
            Column(Modifier.fillMaxWidth().clip(shape).background(colors.menu), horizontalAlignment = Alignment.CenterHorizontally) {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), Arrangement.spacedBy(4.dp), Alignment.CenterHorizontally) {
                    Text(title, style = Zoes.meta.copy(fontWeight = FontWeight.SemiBold), color = colors.text2, textAlign = TextAlign.Center)
                    Text(message, style = Zoes.meta, color = colors.text2, textAlign = TextAlign.Center)
                }
                RowSeparator(inset = 0.dp)
                Choice(action, colors.red, FontWeight.Normal) {
                    close()
                    onAction()
                }
            }
            Box(Modifier.fillMaxWidth().clip(shape).background(colors.menu)) { Choice("Cancel", colors.accent, FontWeight.SemiBold, close) }
        }
    }
}

@Composable
private fun Choice(text: String, color: Color, weight: FontWeight, onClick: () -> Unit) {
    Box(Modifier.fillMaxWidth().heightIn(min = 57.dp).rowPress(onClick = onClick).padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
        Text(text, style = TextStyle(fontSize = 20.sp, fontWeight = weight), color = color, textAlign = TextAlign.Center)
    }
}
