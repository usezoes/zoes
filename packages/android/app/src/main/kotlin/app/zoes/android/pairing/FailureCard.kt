package app.zoes.android.pairing

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.zoes.android.R
import app.zoes.android.design.Radius
import app.zoes.android.design.ZIcon
import app.zoes.android.design.Zoes
import app.zoes.android.design.fades
import app.zoes.android.design.tryOpen
import app.zoes.stores.PairingCopy

/** Why pairing failed and what to try, with Tailscale's Play Store page when the machine can't be reached. */
@Composable
fun FailureCard(copy: PairingCopy, modifier: Modifier = Modifier) {
    val colors = Zoes.colors
    val links = LocalUriHandler.current
    Column(
        modifier.fillMaxWidth().background(colors.redBackground, RoundedCornerShape(Radius.card)).padding(16.dp).semantics(mergeDescendants = true) {},
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            ZIcon(R.drawable.ic_warning, tint = colors.red, size = 18.dp)
            Text(copy.title, style = Zoes.headline, color = colors.red)
        }
        Text(copy.message, style = Zoes.body, color = colors.text)
        if (copy.suggestsTailscale) {
            Row(
                Modifier.fades { links.tryOpen(TAILSCALE_PLAY) },
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ZIcon(R.drawable.ic_external, tint = colors.accent, size = 18.dp)
                Text("Tailscale in the Play Store", style = Zoes.body, color = colors.accent)
            }
        }
    }
}
