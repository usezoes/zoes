package app.zoes.stores

import app.zoes.client.Credentials
import app.zoes.client.FakeDaemon
import java.io.InputStream
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AttachmentsTest {
    private val daemon = FakeDaemon()
    private val scope = CoroutineScope(Dispatchers.Default.limitedParallelism(1))
    private val images = HostModel(Credentials(daemon.host, "tok", "d1", "studio", "android-test"), scope, OkHttpClient()).picked

    @After
    fun tearDown() {
        scope.cancel()
        daemon.close()
    }

    @Test
    fun `picking the machine already picked keeps its images`() {
        images.attachLanded(listOf("/up/a.png"))
        images.move(images)
        assertEquals(listOf("/up/a.png"), images.list.value.paths)
    }

    @Test
    fun `an endless image is read only until it's too large to send`() {
        val endless = object : InputStream() {
            override fun read() = 0

            override fun read(b: ByteArray, off: Int, len: Int) = len
        }
        val read = readImage(endless)
        assertEquals("That image is over 20 MB", refusal("a.png", read.size))
        assertTrue(read.size < 21 * 1024 * 1024)
        assertArrayEquals(byteArrayOf(1, 2, 3), readImage(byteArrayOf(1, 2, 3).inputStream()))
    }

    @Test
    fun `an image being read holds the send, and one that can't be read goes with its reason`() = runBlocking {
        val bytes = CompletableDeferred<ByteArray?>()
        val refused = CompletableDeferred<String>()
        images.attach("a.png", { refused.complete(it) }) { bytes.await() }
        assertTrue(images.list.value.uploading)
        bytes.complete(null)
        assertEquals("Couldn't read that image", refused.await())
        assertTrue(images.list.value.isEmpty())
    }

    @Test
    fun `another machine is told of images only the first one has`() {
        val other = HostModel(Credentials(daemon.host, "tok", "d2", "other", "android-test"), scope, OkHttpClient()).picked
        images.attachLanded(listOf("/up/a.png"))
        assertEquals("Attach the images again: they're on the other machine only", images.move(other))
        assertTrue(other.list.value.isEmpty())
    }
}
