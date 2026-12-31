package app.zoes.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OnboardingPagerTest {
    @Test
    fun `Continue walks the four slides, then stays on the last`() {
        var pager = OnboardingPager()
        assertEquals("Continue", pager.primaryTitle)
        repeat(3) { pager = pager.advance() }
        assertEquals(OnboardingSlide.PRIVATE_LINK, pager.slide)
        assertTrue(pager.isLast)
        assertEquals("Pair with your machine", pager.primaryTitle)
        assertEquals(pager, pager.advance())
    }

    @Test
    fun `Skip goes to the last slide`() {
        assertEquals(OnboardingSlide.PRIVATE_LINK, OnboardingPager().skip().slide)
    }

    @Test
    fun `a drag past 50 points turns the page, a shorter one stays, and neither leaves the slides`() {
        val first = OnboardingPager()
        assertEquals(OnboardingSlide.AGENTS, first.settle(-50f).slide)
        assertEquals(OnboardingSlide.NEEDS_YOU, first.settle(-51f).slide)
        assertEquals(OnboardingSlide.AGENTS, first.settle(-51f).settle(51f).slide)
        assertEquals(OnboardingSlide.AGENTS, first.settle(200f).slide)
        assertEquals(OnboardingSlide.PRIVATE_LINK, first.skip().settle(-200f).slide)
    }
}
