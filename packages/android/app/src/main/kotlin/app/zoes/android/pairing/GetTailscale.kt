package app.zoes.android.pairing

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import app.zoes.android.design.Zoes
import app.zoes.android.design.fades
import app.zoes.android.design.tryOpen

const val TAILSCALE_PLAY = "https://play.google.com/store/apps/details?id=com.tailscale.ipn"

@Composable
fun GetTailscale(modifier: Modifier = Modifier) {
    val links = LocalUriHandler.current
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("No Tailscale yet?", style = Zoes.meta, color = Zoes.colors.text2)
        Text("Get Tailscale", style = Zoes.meta, color = Zoes.colors.accent, modifier = Modifier.fades { links.tryOpen(TAILSCALE_PLAY) })
    }
}
