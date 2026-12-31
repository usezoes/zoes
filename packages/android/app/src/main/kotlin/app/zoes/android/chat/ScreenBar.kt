package app.zoes.android.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.zoes.android.R
import app.zoes.android.design.CircleButton
import app.zoes.android.design.RowHeight
import app.zoes.android.design.Space

/** A pushed screen's bar: Back, what it is about in the room between, and its actions. */
@Composable
internal fun ScreenBar(onBack: () -> Unit, trailing: (@Composable RowScope.() -> Unit)? = null, middle: @Composable BoxScope.() -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 14.dp).heightIn(min = RowHeight.topBar),
        horizontalArrangement = Arrangement.spacedBy(Space.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircleButton(R.drawable.ic_back, "Back", onBack)
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center, content = middle)
        trailing?.invoke(this)
    }
}
