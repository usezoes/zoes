package app.zoes.client

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PairingEntryTest {
    private val code = "q3xYq3xYq3xYq3xYq3xY_-"

    @Test
    fun `a scanned or pasted pair link is read whole, name included`() {
        val want = PairingLink("100.64.0.1:4517", code, "Studio")
        assertEquals(want, PairingEntry.link("  anywhere://pair?v=1&h=100.64.0.1%3A4517&c=$code&n=Studio\n"))
        assertEquals(want, PairingEntry.link("zoes://pair?v=1&h=100.64.0.1%3A4517&c=$code&n=Studio"))
    }

    @Test
    fun `the line pocketd pair prints gives its host and code`() {
        val line = "Scan with the phone's camera, or enter  100.64.0.1:4517  $code  Expires at 15:04."
        assertEquals(PairingLink("100.64.0.1:4517", code, "100.64.0.1:4517"), PairingEntry.link(line))
    }

    @Test
    fun `a pair link inside other text is found`() {
        assertEquals("127.0.0.1:4518", PairingEntry.link("Open anywhere://pair?v=1&h=127.0.0.1:4518&c=$code on your phone")?.host)
    }

    @Test
    fun `text without both a host and a code is no link`() {
        listOf("", "hello", code, "100.64.0.1:4517", "anywhere://pair?v=2&h=1.2.3.4:1&c=$code").forEach { assertNull(it, PairingEntry.link(it)) }
    }

    @Test
    fun `a typed address gets pocketd's port when it has none`() {
        mapOf(
            "100.64.0.1" to "100.64.0.1:4517",
            " mac.tail1234.ts.net " to "mac.tail1234.ts.net:4517",
            "100.64.0.1:4518" to "100.64.0.1:4518",
            "fd7a:115c:a1e0::1" to "[fd7a:115c:a1e0::1]:4517",
            "[fd7a:115c:a1e0::1]:4600" to "[fd7a:115c:a1e0::1]:4600",
        ).forEach { (typed, want) -> assertEquals(want, PairingEntry.address(typed)) }
    }

    @Test
    fun `a typed address or code that can't be right is refused`() {
        assertNull(PairingEntry.address(""))
        assertNull(PairingEntry.address("my mac"))
        assertNull(PairingEntry.link("100.64.0.1", "short"))
        assertEquals(PairingLink("100.64.0.1:4517", code, "100.64.0.1:4517"), PairingEntry.link("100.64.0.1", " $code "))
    }
}
