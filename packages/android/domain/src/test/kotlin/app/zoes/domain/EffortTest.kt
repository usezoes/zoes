package app.zoes.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class EffortTest {
    @Test
    fun `a level takes the colour of its name wherever it stands`() {
        assertEquals(0x8497F4, EffortScale.color(0f, listOf("High", "Max")))
        assertEquals(0xBB9FEB, EffortScale.color(1f, listOf("High", "Max")))
    }

    @Test
    fun `a level the scale does not name takes the colour of its place`() {
        assertEquals(0xBB9FEB, EffortScale.color(2f, listOf("one", "two", "three")))
    }

    @Test
    fun `between two levels the colour is between theirs`() {
        assertEquals(0x799AE6, EffortScale.color(0.5f, listOf("Medium", "High")))
    }

    @Test
    fun `with no levels there is still a colour`() {
        assertEquals(0x70859C, EffortScale.color(0f, emptyList()))
    }
}
