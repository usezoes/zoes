package app.zoes.android.github

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import app.zoes.android.design.Zoes
import app.zoes.domain.PrTone

@Composable
fun PrTone.ink(): Color = when (this) {
    PrTone.SUCCESS -> Zoes.colors.green
    PrTone.FAILED -> Zoes.colors.red
    PrTone.WAITING -> Zoes.colors.amber
    PrTone.MERGED -> Zoes.colors.accent
    PrTone.MUTED -> Zoes.colors.text3
    PrTone.QUIET -> Zoes.colors.text2
}

@Composable
fun PrTone.wash(): Color = when (this) {
    PrTone.SUCCESS -> Zoes.colors.greenBackground
    PrTone.FAILED -> Zoes.colors.redBackground
    PrTone.WAITING -> Zoes.colors.amberBackground
    PrTone.MERGED -> Zoes.colors.accentBackground
    PrTone.MUTED, PrTone.QUIET -> Zoes.colors.fill
}
