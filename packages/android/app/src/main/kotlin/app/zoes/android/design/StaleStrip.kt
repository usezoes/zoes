package app.zoes.android.design

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.zoes.android.R
import java.text.DateFormat
import java.util.Date

/** Across a screen whose machine is offline: what it shows is as of `asOf`, in ms. It stays readable, its writes off. Its tint is the caller's. */
@Composable
fun StaleStrip(machine: String, asOf: Long?, modifier: Modifier = Modifier) {
    val colors = Zoes.colors
    Row(
        modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        ZIcon(R.drawable.ic_wifi_off, tint = colors.amber, size = 14.dp)
        val at = asOf?.let { " · as of ${DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(it))}" }.orEmpty()
        Text("$machine is offline$at", style = Zoes.meta, fontWeight = FontWeight.Medium, color = colors.amber, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
