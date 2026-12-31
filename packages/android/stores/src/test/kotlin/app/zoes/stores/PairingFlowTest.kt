package app.zoes.stores

import app.zoes.client.PairingFailure
import app.zoes.client.PairingLink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PairingFlowTest {
    private val code = "q3xYq3xYq3xYq3xYq3xY_-"

    @Test
    fun `a pair link opens straight at the confirm screen, and a revoked machine's host at the code entry`() {
        val link = "anywhere://pair?v=1&h=127.0.0.1%3A4517&c=$code&n=Studio"
        assertEquals(listOf(PairingStep.Confirm(PairingLink("127.0.0.1:4517", code, "Studio"))), PairingFlow.start(link, null).path)
        assertEquals(listOf(PairingStep.Enter), PairingFlow.start(null, "100.64.0.1:4517").path)
        assertEquals(emptyList<PairingStep>(), PairingFlow.start(null, null).path)
        assertEquals(emptyList<PairingStep>(), PairingFlow.start("zoes://pair?v=2", null).path)
    }

    @Test
    fun `scanning a second code replaces the confirm screen instead of stacking another`() {
        val first = PairingFlow(listOf(PairingStep.Scan)).open("100.64.0.1:4517 $code")!!
        assertNull(first.open("not a code"))
        val second = first.copy(phase = PairingPhase.Failed(PairingFailure.Invalid)).open("100.64.0.2:4517 $code")!!
        assertEquals(listOf(PairingStep.Scan, PairingStep.Confirm(PairingLink("100.64.0.2:4517", code, "100.64.0.2:4517"))), second.path)
        assertEquals(PairingPhase.Idle, second.phase)
    }

    @Test
    fun `only an unreachable machine points at Tailscale`() {
        val all = listOf(
            PairingFailure.Expired, PairingFailure.Used, PairingFailure.Invalid, PairingFailure.Locked, PairingFailure.RateLimited,
            PairingFailure.Unreachable, PairingFailure.UpdateMachine, PairingFailure.UpdateApp, PairingFailure.Failed("x"),
        )
        assertEquals(listOf(PairingFailure.Unreachable), all.filter { it.words("Studio").suggestsTailscale })
        assertEquals("Can't reach Studio", PairingFailure.Unreachable.words("Studio").title)
        assertEquals("This code doesn't match", PairingFailure.Invalid.words("Studio").title)
    }

    @Test
    fun `a failure the phone doesn't know shows what the machine said`() {
        assertEquals("Make a new code.", PairingFailure.Failed("Make a new code.").words("M").message)
    }
}
