package app.zoes.client

import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class QrCodeTest {
    private val size = 300

    /** Rows padded to `stride`, as a camera hands its luminance plane over, the last one cut off at the picture's edge. */
    private fun picture(text: String, stride: Int): ByteArray {
        val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size)
        return ByteArray(stride * (size - 1) + size) { i ->
            val x = i % stride
            if (x < size && matrix.get(x, i / stride)) 0 else -1
        }
    }

    @Test
    fun `the pairing code is read from a padded camera plane`() {
        val link = "anywhere://pair?v=1&h=studio.tail1234.ts.net%3A4517&c=q3xYq3xYq3xYq3xYq3xY_-&n=MacBook+Pro"
        assertEquals(link, readQr(picture(link, 320), 320, size, size))
    }

    @Test
    fun `a picture with no code reads as nothing`() {
        assertNull(readQr(ByteArray(size * size) { -1 }, size, size, size))
    }
}
