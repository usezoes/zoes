package app.zoes.android.pairing

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max
import androidx.compose.ui.unit.sp
import app.zoes.android.R
import app.zoes.android.design.ZIcon
import app.zoes.android.design.Zoes
import app.zoes.android.design.card
import app.zoes.android.design.fades
import app.zoes.android.design.rememberHaptics
import app.zoes.android.design.rowPress
import app.zoes.client.PairingEntry
import app.zoes.client.PairingLink
import kotlinx.coroutines.launch

/** The machine's address and code, typed or pasted. `onPaste` says whether what was copied held a pairing code. */
@Composable
fun EnterCodeView(knownHost: String, onBack: () -> Unit, onPaste: (String) -> Boolean, onNext: (PairingLink) -> Unit) {
    val colors = Zoes.colors
    val haptics = rememberHaptics()
    val context = LocalContext.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val host = rememberTextFieldState(knownHost)
    val code = rememberTextFieldState()
    var pasteFound by remember { mutableStateOf(true) }
    val link = PairingEntry.link(host.text.toString(), code.text.toString())
    fun next() {
        if (link == null) return
        haptics.tap()
        onNext(link)
    }
    val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()

    Column(Modifier.fillMaxSize().background(colors.bg).imePadding()) {
        PairingBar(R.drawable.ic_back, "Back", onBack, Modifier.padding(top = max(top, 54.dp))) {
            Text(
                "Next", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = if (link == null) colors.text2 else colors.text,
                modifier = Modifier.alpha(if (link == null) 0.5f else 1f).fades(link != null, onClick = ::next).padding(horizontal = 8.dp, vertical = 12.dp),
            )
        }
        Text(
            "Enter code instead", fontSize = 28.sp, lineHeight = 34.sp, fontWeight = FontWeight.Bold, color = colors.text,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp).semantics { heading() },
        )
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 24.dp, bottom = 16.dp)) {
            Label("Machine address")
            EntryField(host, "100.101.102.103", "Machine address", mono = true)
            Caption("The machine’s Tailscale address or name. Port ${PairingEntry.DEFAULT_PORT} is added if you leave it out.")
            Label("Code", Modifier.padding(top = 24.dp))
            EntryField(code, "22 letters and digits", "Code", onSubmit = ::next)
            Caption("Your machine shows it under the QR code.")
            Row(
                Modifier.padding(top = 24.dp).fillMaxWidth().card().rowPress {
                    scope.launch {
                        val copied = clipboard.getClipEntry()?.clipData?.getItemAt(0)?.coerceToText(context)?.toString()
                        pasteFound = copied != null && onPaste(copied)
                    }
                }.height(44.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ZIcon(R.drawable.ic_paperclip, size = 16.dp)
                Text("Paste", style = Zoes.rowTitle, color = colors.text)
            }
            Caption(
                if (pasteFound) "Paste the pairing link or the line pocketd pair prints." else "There’s no pairing code in what you copied.",
                wrong = !pasteFound,
            )
        }
    }
}

@Composable
private fun Label(text: String, modifier: Modifier = Modifier) {
    Text(text, style = Zoes.groupHeader, color = Zoes.colors.text2, modifier = modifier.padding(start = 4.dp, end = 4.dp, bottom = 8.dp))
}

@Composable
private fun Caption(text: String, wrong: Boolean = false) {
    Text(text, style = Zoes.meta, color = if (wrong) Zoes.colors.red else Zoes.colors.text2, modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 8.dp))
}
