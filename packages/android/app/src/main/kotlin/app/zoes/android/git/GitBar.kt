package app.zoes.android.git

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zoes.android.R
import app.zoes.android.design.CircleButton
import app.zoes.android.design.RowHeight
import app.zoes.android.design.ZIcon
import app.zoes.android.design.Zoes

/** A git screen's bar: Back, whatever names the screen in the middle, `side` clear of each end, and its actions. */
@Composable
fun GitBar(onBack: () -> Unit, modifier: Modifier = Modifier, side: Dp = 96.dp, trailing: @Composable () -> Unit = {}, title: @Composable () -> Unit = {}) {
    Box(modifier.fillMaxWidth().padding(horizontal = 12.dp).heightIn(min = RowHeight.topBar)) {
        CircleButton(R.drawable.ic_back, "Back", onBack, Modifier.align(Alignment.CenterStart))
        Box(Modifier.align(Alignment.Center).padding(horizontal = side)) { title() }
        Row(Modifier.align(Alignment.CenterEnd), verticalAlignment = Alignment.CenterVertically) { trailing() }
    }
}

@Composable
fun BarTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text, style = Zoes.headline, color = Zoes.colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis,
        modifier = modifier.semantics { heading() },
    )
}

/** A screen's title over the branch it is about. */
@Composable
fun BranchTitle(title: String, branch: String?) {
    val colors = Zoes.colors
    androidx.compose.foundation.layout.Column(Modifier.semantics(mergeDescendants = true) {}, horizontalAlignment = Alignment.CenterHorizontally) {
        BarTitle(title)
        if (branch != null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(5.dp)) {
                ZIcon(R.drawable.ic_branch, tint = colors.text2, size = 12.dp)
                Text(branch, fontSize = 12.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Normal, color = colors.text2, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
            }
        }
    }
}
