package app.zoes.android.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zoes.android.design.HitTarget
import app.zoes.android.design.Zoes

/** What the chat is about: its title over the branch it works on, or how it stands when it has none. */
@Composable
internal fun ChatHeader(title: String, subtitle: String, branch: String?, onBack: () -> Unit, trailing: @Composable RowScope.() -> Unit = { Spacer(Modifier.width(HitTarget)) }) {
    val colors = Zoes.colors
    ScreenBar(onBack, trailing) {
        Column(Modifier.semantics(mergeDescendants = true) { heading() }, Arrangement.spacedBy(2.dp), Alignment.CenterHorizontally) {
            Text(title, style = Zoes.headline, color = colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (branch.isNullOrEmpty()) Text(subtitle, style = Zoes.meta, color = colors.text2, maxLines = 1)
            else Text(
                branch, style = Zoes.branch.copy(fontSize = 12.sp, fontWeight = FontWeight.Normal), color = colors.text2, maxLines = 1,
                overflow = TextOverflow.MiddleEllipsis,
            )
        }
    }
}
