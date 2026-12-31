package app.zoes.android.pairing

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.Dp
import app.zoes.android.design.DitherBackground
import app.zoes.android.design.Mascot
import app.zoes.android.design.Mood
import app.zoes.domain.Dither

/** The app's icon as a notification shows it: the mascot on its dither. */
@Composable
fun NotificationIcon(size: Dp, modifier: Modifier = Modifier) {
    Box(modifier.size(size).clip(RoundedCornerShape(size * 0.24f)), contentAlignment = Alignment.Center) {
        DitherBackground(Dither.notification, Modifier.fillMaxSize())
        Mascot(Mood.WAITING, size * (31f / 38), Modifier.wrapContentSize(unbounded = true))
    }
}
