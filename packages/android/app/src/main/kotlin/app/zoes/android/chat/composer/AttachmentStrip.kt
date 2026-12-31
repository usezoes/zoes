package app.zoes.android.chat.composer

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.zoes.android.R
import app.zoes.android.design.Radius
import app.zoes.android.design.RingSpinner
import app.zoes.android.design.ZIcon
import app.zoes.android.design.Zoes
import app.zoes.android.design.fades
import app.zoes.stores.Attachment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val TILE = 56

/** The images a draft carries. `locked` while a send waits on them. */
@Composable
fun AttachmentStrip(images: List<Attachment>, locked: Boolean, onDetach: (String) -> Unit, onRetry: (String) -> Unit) {
    val colors = Zoes.colors
    Column(Modifier.padding(start = 12.dp, end = 12.dp, top = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            images.forEach { image ->
                Box {
                    Tile(image)
                    if (!locked) {
                        Box(Modifier.align(Alignment.TopEnd).fades { onDetach(image.id) }.padding(4.dp).size(20.dp).background(Color.Black.copy(alpha = 0.6f), CircleShape), Alignment.Center) {
                            ZIcon(R.drawable.ic_x, tint = Color.White, size = 11.dp, label = "Remove ${image.name}")
                        }
                    }
                }
            }
        }
        images.firstOrNull { it.failure != null }?.let { failed ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(failed.failure.orEmpty().ifEmpty { "This image didn't upload" }, style = Zoes.meta, color = colors.red, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Text("Retry", style = Zoes.meta, color = colors.text, modifier = Modifier.fades { onRetry(failed.id) }.padding(horizontal = 8.dp, vertical = 13.dp))
                if (!locked) Text("Remove", style = Zoes.meta, color = colors.text, modifier = Modifier.fades { onDetach(failed.id) }.padding(horizontal = 8.dp, vertical = 13.dp))
            }
        }
    }
}

@Composable
private fun Tile(image: Attachment) {
    val colors = Zoes.colors
    val shape = RoundedCornerShape(Radius.card)
    val picture by produceState<ImageBitmap?>(null, image.data) { value = withContext(Dispatchers.Default) { thumbnail(image.data) } }
    Box(Modifier.size(TILE.dp).clip(shape).background(colors.fill).border(1.dp, if (image.failure != null) colors.failed else colors.line, shape), Alignment.Center) {
        picture?.let { Image(it, contentDescription = image.name, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
            ?: ZIcon(R.drawable.ic_image, tint = colors.text3, label = image.name)
        if (image.failure != null) ZIcon(R.drawable.ic_warning, tint = colors.failed)
        else if (image.path == null) RingSpinner(20.dp, colors.text)
    }
}

/** Decoded small: a photo at its full size would take tens of megabytes. */
private fun thumbnail(data: ByteArray): ImageBitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(data, 0, data.size, bounds)
    val options = BitmapFactory.Options().apply { inSampleSize = (minOf(bounds.outWidth, bounds.outHeight) / (TILE * 3)).coerceAtLeast(1) }
    return BitmapFactory.decodeByteArray(data, 0, data.size, options)?.asImageBitmap()
}
