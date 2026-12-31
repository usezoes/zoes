package app.zoes.android.files

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.zoes.android.R
import app.zoes.android.design.Zoes
import app.zoes.android.design.rememberHaptics
import app.zoes.stores.CodeQuote
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.delay

/** What to do with picked lines: drop them, copy them, or ask an agent about them. */
@Composable
fun PickBar(quote: CodeQuote, ask: ((CodeQuote) -> Unit)?, close: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val haptics = rememberHaptics()
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (!copied) return@LaunchedEffect
        delay(2400.milliseconds)
        copied = false
    }
    val bg = Zoes.colors.bg
    Row(
        modifier.fillMaxWidth().background(Brush.verticalGradient(0f to Color.Transparent, 0.7f to bg, 1f to bg))
            .navigationBarsPadding().padding(start = 16.dp, end = 16.dp, top = 24.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        FloatingButton(R.drawable.ic_x, "Clear selection", close)
        FloatingButton(
            if (copied) R.drawable.ic_check else R.drawable.ic_copy, if (copied) "Copied" else "Copy",
            {
                context.copy(quote.plain)
                haptics.success()
                copied = true
            },
        )
        if (ask == null) Spacer(Modifier.weight(1f)) else {
            FloatingButton(
                R.drawable.ic_quote, "Ask about ${quote.title.lowercase()}",
                {
                    ask(quote)
                    close()
                },
                Modifier.weight(1f), primary = true,
            )
        }
    }
}
