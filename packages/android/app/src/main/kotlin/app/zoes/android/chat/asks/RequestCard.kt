package app.zoes.android.chat.asks

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.zoes.android.R
import app.zoes.android.design.RingSpinner
import app.zoes.android.design.Space
import app.zoes.android.design.ZIcon
import app.zoes.android.design.Zoes
import app.zoes.android.design.composerCard
import app.zoes.android.design.pressable
import app.zoes.android.design.rememberHaptics
import app.zoes.chat.askCard
import app.zoes.chat.questions
import app.zoes.wire.PermissionRequest

/** What the agent waits on, in place of the composer. A tap only opens it; the answer is given in its sheet. */
@Composable
fun RequestCard(request: PermissionRequest, who: String, sent: Boolean, onOpen: () -> Unit) {
    val colors = Zoes.colors
    val haptics = rememberHaptics()
    val card = askCard(request, who)
    Row(
        Modifier.fillMaxWidth().pressable {
            haptics.tap()
            onOpen()
        }.composerCard().padding(start = 10.dp, end = Space.l, top = 9.dp, bottom = 9.dp),
        horizontalArrangement = Arrangement.spacedBy(Space.m),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RequestGlyph(if (questions(request).isEmpty()) R.drawable.ic_hand else R.drawable.ic_question, 38.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(card.title, style = Zoes.callout.copy(fontWeight = FontWeight.SemiBold), color = colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(card.detail, style = Zoes.meta, color = colors.text2, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (sent) RingSpinner(16.dp, colors.text2) else ZIcon(R.drawable.ic_chevron_right, tint = colors.text3, size = 16.dp)
    }
}

@Composable
fun RequestGlyph(@DrawableRes icon: Int, size: Dp) {
    Box(Modifier.size(size).background(Zoes.colors.amberBackground, RoundedCornerShape(size * 0.34f)), contentAlignment = Alignment.Center) {
        ZIcon(icon, tint = Zoes.colors.amber, size = size * 0.48f)
    }
}
