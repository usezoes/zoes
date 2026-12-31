package app.zoes.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PrLinkTest {
    @Test
    fun `a github pull request url names its owner, repo and number, whatever follows`() {
        assertEquals(PrLink("mingo", "zoes", 198), PrLink.of("https://github.com/mingo/zoes/pull/198/files?w=1"))
        assertEquals(7, PrLink.of("http://www.github.com/mingo/zoes/pull/7#discussion")?.number)
    }

    @Test
    fun `a link that isn't a github pull request is none`() {
        assertNull(PrLink.of("https://github.com/mingo/zoes/issues/198"))
        assertNull(PrLink.of("https://gitlab.com/mingo/zoes/pull/198"))
        assertNull(PrLink.of("github.com/mingo/zoes/pull/198"))
        assertNull(PrLink.of("https://github.com/mingo/zoes/pull/19a"))
        assertNull(PrLink.of("https://github.com//zoes/pull/1"))
    }

    @Test
    fun `the same pull request matches whatever the case of its names`() {
        val pr = PrLink("Mingo", "Zoes", 198)
        assertEquals(listOf(true, false), listOf(pr.same(PrLink("mingo", "zoes", 198)), pr.same(PrLink("mingo", "zoes", 199))))
    }
}
