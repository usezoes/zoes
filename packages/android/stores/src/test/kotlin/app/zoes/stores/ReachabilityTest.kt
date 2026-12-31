package app.zoes.stores

import app.zoes.client.CloseOutcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReachabilityTest {
    @Test
    fun `a dropped link is quiet for 4 s, reconnecting until 30 s, then out of reach`() {
        val at = listOf(0L, 3_999, 4_000, 29_999, 30_000).map { Reachability.of(Link.Offline, it) }
        assertEquals(
            listOf(Reachability.CONNECTING, Reachability.CONNECTING, Reachability.RECONNECTING, Reachability.RECONNECTING, Reachability.UNREACHABLE), at,
        )
    }

    @Test
    fun `an ended link says why and stays ended`() {
        assertEquals(Reachability.REVOKED, Reachability.of(Link.Ended(CloseOutcome.Revoked), 60_000))
        assertEquals(Reachability.UPDATE_APP, Reachability.of(Link.Ended(CloseOutcome.UpdateApp), 0))
        assertTrue(Reachability.REVOKED.isFinal)
        assertFalse(Reachability.UNREACHABLE.isFinal)
    }

    @Test
    fun `the next change is the next mark, and there is none past the last`() {
        assertEquals(1_000L, Reachability.nextChange(3_000))
        assertEquals(26_000L, Reachability.nextChange(4_000))
        assertNull(Reachability.nextChange(30_000))
    }
}
