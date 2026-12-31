package app.zoes.android.design

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.zoes.android.R
import app.zoes.domain.projectPicture

private val PICTURES = listOf(
    R.drawable.pixel_alien, R.drawable.pixel_books, R.drawable.pixel_brain, R.drawable.pixel_coffee,
    R.drawable.pixel_diamond, R.drawable.pixel_lightning, R.drawable.pixel_palette, R.drawable.pixel_rocket,
)

/** The picture a project goes by, picked from its name as every Zoes client picks it. */
@Composable
fun ProjectIcon(name: String, size: Dp = 24.dp, modifier: Modifier = Modifier) {
    Image(painterResource(PICTURES[projectPicture(name, PICTURES.size)]), contentDescription = null, modifier = modifier.size(size))
}
