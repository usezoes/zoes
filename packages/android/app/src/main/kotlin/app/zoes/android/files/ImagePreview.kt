package app.zoes.android.files

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import app.zoes.android.R
import app.zoes.android.design.GroupCard
import app.zoes.android.design.GroupRow
import app.zoes.android.design.Motion
import app.zoes.android.design.RowIcon
import app.zoes.android.design.RowSeparator
import app.zoes.android.design.Zoes
import app.zoes.stores.ImageFacts
import app.zoes.wire.FsRead

private const val MAX_SCALE = 6f

/** An image to zoom, over what is known of it. */
@Composable
fun ImagePreview(bitmap: ImageBitmap, name: String, read: FsRead, modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        PictureCard(360.dp) { Zoomable(bitmap, name) }
        GroupCard {
            ImageFacts.format(read.mime)?.let {
                Fact("Format", R.drawable.ic_image, it)
                RowSeparator(inset = 12.dp)
            }
            Fact("Last changed", R.drawable.ic_clock, ImageFacts.changed(read.mtime, System.currentTimeMillis()))
        }
    }
}

@Composable
private fun Fact(title: String, icon: Int, value: String) {
    GroupRow(title, leading = { RowIcon(icon) }) { Text(value, style = Zoes.body, color = Zoes.colors.text2) }
}

/** Pinch to zoom, drag once zoomed, tap twice to jump in and out. */
@Composable
private fun Zoomable(bitmap: ImageBitmap, name: String) {
    var scale by remember(bitmap) { mutableFloatStateOf(1f) }
    var offset by remember(bitmap) { mutableStateOf(Offset.Zero) }
    val pinch = rememberTransformableState { _, zoom, pan, _ ->
        scale = (scale * zoom).coerceIn(1f, MAX_SCALE)
        offset = if (scale == 1f) Offset.Zero else offset + pan
    }
    val shown by animateFloatAsState(scale, Motion.spring(0.3), label = "zoom")
    Image(
        bitmap, contentDescription = name, contentScale = ContentScale.Fit,
        modifier = Modifier.fillMaxSize()
            .pointerInput(bitmap) {
                detectTapGestures(onDoubleTap = {
                    scale = if (scale > 1f) 1f else 2.5f
                    offset = Offset.Zero
                })
            }
            // Unzoomed, one finger still scrolls the page.
            .transformable(pinch, canPan = { scale > 1f })
            .graphicsLayer {
                scaleX = shown
                scaleY = shown
                translationX = offset.x
                translationY = offset.y
            },
    )
}
