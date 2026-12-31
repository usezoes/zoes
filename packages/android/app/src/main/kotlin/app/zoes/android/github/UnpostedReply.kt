package app.zoes.android.github

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.zoes.android.R
import app.zoes.android.design.HitTarget
import app.zoes.android.design.ZIcon
import app.zoes.android.design.Zoes
import app.zoes.android.design.card
import app.zoes.android.design.fades
import app.zoes.android.design.rememberHaptics

/** A reply that didn't post, under its thread: tap to retry, or edit or delete it. */
@Composable
fun UnpostedReply(text: String, online: Boolean, retry: () -> Unit, edit: () -> Unit, delete: () -> Unit, modifier: Modifier = Modifier) {
    val colors = Zoes.colors
    val haptics = rememberHaptics()
    Row(modifier.fillMaxWidth().card().padding(start = 12.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(
            Modifier.weight(1f).fades(online) {
                haptics.tap()
                retry()
            }.heightIn(min = HitTarget).padding(vertical = 8.dp).semantics(mergeDescendants = true) {},
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(text, style = Zoes.body, color = colors.text, maxLines = 4, overflow = TextOverflow.Ellipsis, modifier = Modifier.alpha(0.65f))
            Text("Not posted · Tap to retry", style = Zoes.meta, color = colors.red)
        }
        Box(Modifier.size(HitTarget).fades(onClick = edit), contentAlignment = Alignment.Center) { ZIcon(R.drawable.ic_pencil, tint = colors.text2, size = 18.dp, label = "Edit") }
        Box(Modifier.size(HitTarget).fades(onClick = delete), contentAlignment = Alignment.Center) { ZIcon(R.drawable.ic_trash, tint = colors.text2, size = 18.dp, label = "Delete") }
    }
}
