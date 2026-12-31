package app.zoes.android.github

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.zoes.android.design.Zoes
import app.zoes.android.design.shimmer

/** The card's header drawn as bars, so the title down to the branch land where their bars were. */
@Composable
fun PrSkeleton(modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxSize().padding(start = 16.dp, end = 16.dp, top = 6.dp).shimmer().clearAndSetSemantics { contentDescription = "Loading pull request" },
    ) {
        Bar(240.dp, 26.dp)
        Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(22.dp).background(ink(), CircleShape))
            Bar(200.dp, 14.dp)
        }
        Column(Modifier.padding(top = 14.dp)) {
            listOf(110, 76, 170).forEach { value ->
                Row(Modifier.fillMaxWidth().height(38.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Bar(14.dp, 14.dp)
                    Box(Modifier.width(78.dp)) { Bar(52.dp, 12.dp) }
                    Bar(value.dp, 12.dp)
                }
            }
        }
        Column(Modifier.padding(top = 18.dp, start = 2.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Bar(320.dp, 14.dp)
            Bar(250.dp, 14.dp)
        }
    }
}

@Composable
private fun Bar(width: Dp, height: Dp) {
    Box(Modifier.size(width, height).background(ink(), RoundedCornerShape(3.dp)))
}

@Composable
private fun ink() = Zoes.colors.text.copy(alpha = 0.12f)
