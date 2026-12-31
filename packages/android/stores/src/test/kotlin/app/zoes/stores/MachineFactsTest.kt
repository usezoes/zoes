package app.zoes.stores

import app.zoes.wire.Scope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MachineFactsTest {
    @Test
    fun `each phone scope reads as what it lets this phone do, granted or not`() {
        val grants = MachineFacts.grants(listOf(Scope.OBSERVE, Scope.DRIVE, Scope.APPROVE))
        assertEquals(listOf(Scope.OBSERVE, Scope.DRIVE, Scope.APPROVE, Scope.SPAWN), grants.map { it.scope })
        assertEquals(listOf(true, true, true, false), grants.map { it.allowed })
    }

    @Test
    fun `a machine too old to send scopes is taken to grant every phone scope`() {
        assertEquals(4, MachineFacts.grants(null).count { it.allowed })
        assertTrue(MachineFacts.grants(listOf(Scope.OWNER)).all { it.allowed })
    }

    @Test
    fun `a connected machine's status carries its version, and any other state stands alone`() {
        assertEquals("Connected · 0.1.13", MachineFacts.status(Reachability.ONLINE, "0.1.13"))
        assertEquals("Connected", MachineFacts.status(Reachability.ONLINE, null))
        assertEquals("Reconnecting…", MachineFacts.status(Reachability.RECONNECTING, "0.1.13"))
    }

    @Test
    fun `a machine whose link ended says why, removed or which side to update`() {
        assertEquals("Removed from Studio", Reachability.REVOKED.endedCopy("Studio").title)
        assertEquals("Update Zoes on Studio", Reachability.UPDATE_MACHINE.endedCopy("Studio").title)
        assertEquals("Update this app", Reachability.UPDATE_APP.endedCopy("Studio").title)
        assertEquals("Disconnected from Studio", Reachability.STOPPED.endedCopy("Studio").title)
    }
}
