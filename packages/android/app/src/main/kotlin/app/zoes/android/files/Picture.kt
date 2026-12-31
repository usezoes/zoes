package app.zoes.android.files

import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap

/** The longest side decoded; bigger images are downsampled so a 20 MB photo doesn't take 300 MB. */
private const val MAX_PIXELS = 4096

/** An image read from the machine, with its size in pixels; `bitmap` is null when the platform can't draw it. */
class Picture(val bitmap: ImageBitmap?, val width: Int, val height: Int) {
    companion object {
        /** Decodes base64 `data`; call it off the main thread. */
        fun of(data: String): Picture {
            val bytes = try {
                Base64.decode(data, Base64.DEFAULT)
            } catch (_: IllegalArgumentException) {
                return Picture(null, 0, 0)
            }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            val options = BitmapFactory.Options()
            options.inSampleSize = generateSequence(1) { it * 2 }.first { maxOf(bounds.outWidth, bounds.outHeight) / it <= MAX_PIXELS }
            val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)?.asImageBitmap()
            return Picture(bitmap, maxOf(bounds.outWidth, 0), maxOf(bounds.outHeight, 0))
        }
    }
}
