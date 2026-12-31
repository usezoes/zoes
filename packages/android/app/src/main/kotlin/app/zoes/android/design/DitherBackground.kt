package app.zoes.android.design

import android.graphics.Bitmap
import android.util.LruCache
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.IntSize
import app.zoes.domain.Dither
import kotlin.math.roundToInt

private data class DitherKey(val dither: Dither, val cols: Int, val rows: Int)

/** A handful of screens and sizes, each drawn once and stretched from then on. */
private val drawn = object : LruCache<DitherKey, ImageBitmap>(24) {
    override fun create(key: DitherKey): ImageBitmap =
        Bitmap.createBitmap(key.dither.pixels(key.cols, key.rows), key.cols, key.rows, Bitmap.Config.ARGB_8888).asImageBitmap()
}

@Composable
fun DitherBackground(dither: Dither, modifier: Modifier = Modifier) {
    Spacer(
        modifier.drawWithCache {
            val key = DitherKey(dither, dither.columns(size.width / density), dither.rows(size.height / density))
            val image = if (key.cols > 0 && key.rows > 0) drawn.get(key) else null
            onDrawBehind {
                if (image != null) drawImage(image, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()), filterQuality = FilterQuality.None)
            }
        },
    )
}
