package app.zoes.client

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PairingLinkTest {
    private val code = "q3xYq3xYq3xYq3xYq3xY_-"

    @Test
    fun `the machine's link gives its host, code and name`() {
        val link = PairingLink.parse("anywhere://pair?v=1&h=studio.tail1234.ts.net%3A4711&c=$code&n=Mingo%27s+Studio")
        assertEquals(PairingLink("studio.tail1234.ts.net:4711", code, "Mingo's Studio"), link)
    }

    @Test
    fun `the zoes scheme reads the same`() {
        assertEquals(PairingLink("100.101.102.103:4711", code, "100.101.102.103:4711"), PairingLink.parse("zoes://pair?v=1&h=100.101.102.103:4711&c=$code"))
    }

    @Test
    fun `a link of another version, scheme or shape is refused`() {
        assertNull(PairingLink.parse("zoes://pair?v=2&h=studio:4711&c=$code"))
        assertNull(PairingLink.parse("https://pair?v=1&h=studio:4711&c=$code"))
        assertNull(PairingLink.parse("zoes://pair?v=1&h=studio&c=$code"))
        assertNull(PairingLink.parse("zoes://pair?v=1&h=studio:4711&c=short"))
        assertNull(PairingLink.parse("zoes://pair?v=1&h=studio:4711&c=$code&n=%zz"))
    }

    @Test
    fun `a code is 22 url-safe base64 characters`() {
        assertTrue(PairingLink.isCode(code))
        assertFalse(PairingLink.isCode(code.dropLast(1)))
        assertFalse(PairingLink.isCode(code.dropLast(1) + "+"))
    }

    @Test
    fun `a host is a name or bracketed v6 with a port from 1 to 65535`() {
        assertTrue(PairingLink.isHost("studio.local:1"))
        assertTrue(PairingLink.isHost("[fd7a:115c:a1e0::1]:65535"))
        assertFalse(PairingLink.isHost("studio.local:0"))
        assertFalse(PairingLink.isHost("studio.local:65536"))
        assertFalse(PairingLink.isHost("studio local:4711"))
        assertFalse(PairingLink.isHost("[]:4711"))
        assertFalse(PairingLink.isHost("[1:2]:4711"))
        assertFalse(PairingLink.isHost("studio..local:4711"))
        assertFalse(PairingLink.isHost(":4711"))
    }
}
