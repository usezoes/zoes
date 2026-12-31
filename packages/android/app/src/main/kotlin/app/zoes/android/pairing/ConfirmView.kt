package app.zoes.android.pairing

import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max
import androidx.compose.ui.unit.sp
import app.zoes.android.R
import app.zoes.android.design.DitherBackground
import app.zoes.android.design.GroupCard
import app.zoes.android.design.LaptopOutline
import app.zoes.android.design.Motion
import app.zoes.android.design.Progress
import app.zoes.android.design.ProgressButton
import app.zoes.android.design.RowIcon
import app.zoes.android.design.RowSeparator
import app.zoes.android.design.Zoes
import app.zoes.android.design.card
import app.zoes.client.PairingLink
import app.zoes.domain.Dither
import app.zoes.stores.PairingPhase
import app.zoes.stores.words

/** "Pair with <machine>?": what the phone will be able to do, the attempt, and why it failed. */
@Composable
fun ConfirmView(link: PairingLink, phase: PairingPhase, onBack: () -> Unit, onPair: () -> Unit) {
    val colors = Zoes.colors
    val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    Box(Modifier.fillMaxSize().background(colors.bg)) {
        if (!colors.dark) DitherBackground(Dither.confirm, Modifier.fillMaxWidth().height(300.dp))
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            PairingBar(R.drawable.ic_back, "Back", onBack, Modifier.padding(top = max(top, 54.dp)))
            Column(
                Modifier.weight(1f).verticalScroll(rememberScrollState()).widthIn(max = 560.dp).padding(start = 16.dp, end = 16.dp, top = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(Modifier.size(88.dp).card(24.dp).clearAndSetSemantics {}, contentAlignment = Alignment.Center) { LaptopOutline(48.dp) }
                Text(
                    "Pair with ${link.name}?", fontSize = 26.sp, lineHeight = 31.sp, fontWeight = FontWeight.SemiBold, color = colors.text,
                    textAlign = TextAlign.Center, modifier = Modifier.padding(top = 20.dp).semantics { heading() },
                )
                SelectionContainer(Modifier.padding(top = 6.dp)) {
                    Text(link.host, fontSize = 13.sp, fontWeight = FontWeight.Medium, fontFamily = FontFamily.Monospace, color = colors.text2, textAlign = TextAlign.Center)
                }
                GroupCard(Modifier.padding(top = 28.dp)) {
                    Point(R.drawable.ic_eye, "See sessions", "Chats, changes and files on this machine.")
                    RowSeparator()
                    Point(R.drawable.ic_hand, "Drive them", "Send prompts, answer permissions and start new sessions.")
                    RowSeparator()
                    Point(R.drawable.ic_shield_check, "Remove it any time", "On the machine, in Zoes → Settings → Phone.")
                }
                AnimatedContent(
                    (phase as? PairingPhase.Failed)?.why,
                    transitionSpec = {
                        fadeIn(Motion.snappy()) + slideInVertically(Motion.snappy()) { it } togetherWith fadeOut(Motion.snappy()) + slideOutVertically(Motion.snappy()) { it }
                    },
                    label = "failure",
                ) { why -> if (why != null) FailureCard(why.words(link.name), Modifier.padding(vertical = 16.dp)) else Box(Modifier.fillMaxWidth()) }
            }
            ProgressButton(
                when (phase) {
                    PairingPhase.Idle -> Progress.Ready("Pair")
                    PairingPhase.Pairing -> Progress.Waiting
                    PairingPhase.Paired -> Progress.Done("Paired")
                    is PairingPhase.Failed -> Progress.Ready("Try again")
                },
                onPair,
                Modifier.widthIn(max = 560.dp).padding(start = 16.dp, end = 16.dp, bottom = max(bottom, 44.dp)),
            )
        }
    }
}

@Composable
private fun Point(@DrawableRes icon: Int, title: String, detail: String) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp).semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RowIcon(icon)
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = Zoes.rowTitle, color = Zoes.colors.text)
            Text(detail, style = Zoes.meta, color = Zoes.colors.text2)
        }
    }
}
