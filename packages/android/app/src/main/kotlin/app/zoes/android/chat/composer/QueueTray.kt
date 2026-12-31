package app.zoes.android.chat.composer

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zoes.android.R
import app.zoes.android.design.Radius
import app.zoes.android.design.ZIcon
import app.zoes.android.design.Zoes
import app.zoes.android.design.fades
import app.zoes.chat.Queued
import app.zoes.chat.promptLine

class QueueActions(val resume: () -> Unit, val steer: (Int) -> Unit, val edit: (Int) -> Unit, val remove: (Int) -> Unit)

@Composable
fun QueueTray(queue: List<Queued>, paused: Boolean, canSteer: Boolean, on: QueueActions) {
    val colors = Zoes.colors
    val small = Zoes.meta.copy(fontSize = 14.sp)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.padding(horizontal = 8.dp).heightIn(min = 28.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            ZIcon(R.drawable.ic_queue, tint = colors.text2, size = 14.dp)
            Text(
                "${queue.size} queued · ${if (paused) "paused" else "send in order after this turn"}", style = small, color = colors.text2,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
            )
            if (paused) {
                Row(Modifier.fades(onClick = on.resume).padding(vertical = 4.dp), Arrangement.spacedBy(5.dp), Alignment.CenterVertically) {
                    ZIcon(R.drawable.ic_play, tint = colors.accent, size = 12.dp)
                    Text("Resume", style = small, color = colors.accent)
                }
            }
        }
        queue.forEach { send ->
            val row = RoundedCornerShape(10.dp)
            Row(
                Modifier.fillMaxWidth().background(colors.surface, row).border(1.dp, colors.line, row).padding(start = 8.dp, end = 2.dp).heightIn(min = 36.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(promptLine(send.text), style = small, color = colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                if (canSteer) {
                    Text(
                        "Steer", style = Zoes.meta.copy(fontWeight = FontWeight.SemiBold), color = colors.accent,
                        modifier = Modifier.fades { on.steer(send.key) }.padding(horizontal = 8.dp, vertical = 9.dp),
                    )
                }
                Box(Modifier.fades { on.edit(send.key) }.padding(horizontal = 6.dp, vertical = 11.dp)) { ZIcon(R.drawable.ic_pencil, tint = colors.text3, size = 14.dp, label = "Edit queued message") }
                Box(Modifier.fades { on.remove(send.key) }.padding(horizontal = 6.dp, vertical = 11.dp)) { ZIcon(R.drawable.ic_x, tint = colors.text3, size = 16.dp, label = "Remove queued message") }
            }
        }
    }
}
