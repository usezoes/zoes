package app.zoes.client

import app.zoes.wire.PairOk
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

class PairerTest {
    private val daemon = FakeDaemon()
    private val code = "q3xYq3xYq3xYq3xYq3xYq3"

    @After
    fun tearDown() = daemon.close()

    @Test
    fun `a good code is traded for a device token, as an android phone`() = runBlocking {
        withTimeout(10.seconds) {
            val result = async { Pairer.pair(daemon.host, code, "Pixel 9") }
            val peer = daemon.accept()
            val pair = peer.next()
            assertEquals("pair", pair.text("type"))
            assertEquals(code, pair.text("code"))
            assertEquals("Pixel 9", pair.text("name"))
            assertEquals("android", pair.text("platform"))
            peer.send("""{"type":"pair.ok","id":${pair["id"]},"deviceId":"d1","token":"tok"}""")
            assertEquals(PairingResult.Paired(PairOk("d1", "tok")), result.await())
        }
    }

    @Test
    fun `the machine's refusal says why the code didn't pair`() = runBlocking {
        withTimeout(10.seconds) {
            for ((wire, why) in listOf("pair_expired" to PairingFailure.Expired, "pair_used" to PairingFailure.Used, "pair_invalid" to PairingFailure.Invalid, "pair_locked" to PairingFailure.Locked, "rate_limited" to PairingFailure.RateLimited)) {
                val result = async { Pairer.pair(daemon.host, code, "Pixel 9") }
                val peer = daemon.accept()
                val pair = peer.next()
                peer.send("""{"type":"error","id":${pair["id"]},"message":"No","code":"$wire"}""")
                assertEquals(PairingResult.Refused(why), result.await())
            }
        }
    }

    @Test
    fun `a machine that never answers is unreachable once the wait is over`() = runBlocking {
        withTimeout(10.seconds) {
            val result = async { Pairer.pair(daemon.host, code, "Pixel 9", timeout = 100.milliseconds) }
            daemon.accept()
            assertEquals(PairingResult.Refused(PairingFailure.Unreachable), result.await())
        }
    }

    @Test
    fun `a host without a port is unreachable without dialing`() = runBlocking {
        assertEquals(PairingResult.Refused(PairingFailure.Unreachable), Pairer.pair("studio", code, "Pixel 9"))
    }
}
