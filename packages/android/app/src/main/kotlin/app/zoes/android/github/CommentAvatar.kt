package app.zoes.android.github

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import app.zoes.domain.PullRequestText

/** A login's initials on its colour; the name beside it is what is read out. */
@Composable
fun CommentAvatar(author: String, size: Dp, modifier: Modifier = Modifier) {
    Box(
        modifier.size(size).background(Color(0xFF000000 or PullRequestText.avatarColor(author).toLong()), CircleShape).clearAndSetSemantics {},
        contentAlignment = Alignment.Center,
    ) {
        val font = with(LocalDensity.current) { (size * 0.42f).toSp() }
        Text(PullRequestText.initials(author), fontSize = font, fontWeight = FontWeight.SemiBold, color = Color.White, maxLines = 1, lineHeight = font)
    }
}
