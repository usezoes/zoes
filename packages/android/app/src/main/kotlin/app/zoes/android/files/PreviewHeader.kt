package app.zoes.android.files

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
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
import app.zoes.android.design.CircleButton
import app.zoes.android.design.RowHeight
import app.zoes.android.design.Zoes

/** A file's header: its name and what it is between Back and as many as three actions. */
@Composable
fun PreviewHeader(title: String, subtitle: String?, onBack: () -> Unit, modifier: Modifier = Modifier, actions: @Composable RowScope.() -> Unit) {
    val colors = Zoes.colors
    Row(modifier.fillMaxWidth().padding(horizontal = 12.dp).heightIn(min = RowHeight.topBar), verticalAlignment = Alignment.CenterVertically) {
        CircleButton(R.drawable.ic_back, "Back", onBack)
        Column(Modifier.weight(1f).padding(horizontal = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(title, style = Zoes.headline, color = colors.text, maxLines = 1, overflow = TextOverflow.MiddleEllipsis, modifier = Modifier.semantics { heading() })
            if (!subtitle.isNullOrEmpty()) {
                Text(subtitle, style = Zoes.meta, color = colors.text2, maxLines = 1, softWrap = false, overflow = TextOverflow.StartEllipsis)
            }
        }
        actions()
    }
}
