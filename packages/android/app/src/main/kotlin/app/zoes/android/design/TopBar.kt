package app.zoes.android.design

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.zoes.android.R

/** A pushed screen's header: Back on the left, the title and what it is about in the middle, its actions on the right. */
@Composable
fun TopBar(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    close: Boolean = false,
    trailing: @Composable () -> Unit = {},
) {
    Box(modifier.fillMaxWidth().padding(horizontal = 12.dp).height(RowHeight.topBar)) {
        CircleButton(if (close) R.drawable.ic_x else R.drawable.ic_back, if (close) "Close" else "Back", onBack, Modifier.align(Alignment.CenterStart))
        Column(Modifier.align(Alignment.Center).padding(horizontal = 96.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(title, style = Zoes.headline, color = Zoes.colors.text, maxLines = 1, overflow = TextOverflow.MiddleEllipsis, modifier = Modifier.semantics { heading() })
            if (!subtitle.isNullOrEmpty()) {
                Text(subtitle, style = Zoes.meta, color = Zoes.colors.text2, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
            }
        }
        Row(Modifier.align(Alignment.CenterEnd)) { trailing() }
    }
}
