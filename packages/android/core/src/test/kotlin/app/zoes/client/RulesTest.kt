package app.zoes.client

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RulesTest {
    @Test
    fun `loopback and the tailnet are dialed in the clear, the rest over tls`() {
        assertEquals("ws://127.0.0.1:4711", DaemonEndpoint.url("127.0.0.1:4711"))
        assertEquals("ws://100.64.0.1:4711", DaemonEndpoint.url("100.64.0.1:4711"))
        assertEquals("ws://studio.tail1234.ts.net:4711", DaemonEndpoint.url("studio.tail1234.ts.net:4711"))
        assertEquals("ws://[fd7a:115c:a1e0::1]:4711", DaemonEndpoint.url("[fd7a:115c:a1e0::1]:4711"))
        assertEquals("wss://100.128.0.1:4711", DaemonEndpoint.url("100.128.0.1:4711"))
        assertEquals("wss://100.064.0.1:4711", DaemonEndpoint.url("100.064.0.1:4711"))
        assertEquals("wss://192.168.1.4:4711", DaemonEndpoint.url("192.168.1.4:4711"))
        assertEquals("wss://example.com:443", DaemonEndpoint.url("example.com:443"))
        assertNull(DaemonEndpoint.url("studio"))
    }

    @Test
    fun `redial delays double up to the cap, in the upper half of each step`() {
        val backoff = Backoff(first = 0.25, cap = 1.0)
        assertEquals(listOf(0.25, 0.5, 1.0, 1.0), List(4) { backoff.next(random = 1.0) })
        backoff.reset()
        assertEquals(0.125, backoff.next(random = 0.0), 0.0)
    }

    @Test
    fun `a close says whether to pair again, update a side, or just redial`() {
        assertEquals(CloseOutcome.Revoked, CloseOutcome.final(4401, null))
        assertEquals(CloseOutcome.Revoked, CloseOutcome.final(null, "revoked"))
        assertEquals(CloseOutcome.UpdateApp, CloseOutcome.final(4426, null))
        assertEquals(CloseOutcome.UpdateApp, CloseOutcome.final(4426, "client_too_old"))
        assertEquals(CloseOutcome.UpdateMachine, CloseOutcome.final(4426, "server_too_old"))
        assertNull(CloseOutcome.final(1006, null))
        assertNull(CloseOutcome.final(null, "rate_limited"))
    }
}
