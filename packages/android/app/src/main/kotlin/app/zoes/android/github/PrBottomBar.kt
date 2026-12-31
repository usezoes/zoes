package app.zoes.android.github

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.zoes.android.design.Radius
import app.zoes.android.design.floating
import app.zoes.android.design.glass

/** The glass tray a PR screen's one action sits on. */
@Composable
fun PrBottomBar(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Box(modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
        val shape = RoundedCornerShape(Radius.composer)
        Column(
            Modifier.widthIn(max = 560.dp).fillMaxWidth().floating(shape).glass(shape).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp), content = content,
        )
    }
}
