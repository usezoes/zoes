package app.zoes.diff

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FileStepsTest {
    private val files = listOf("a", "b", "c")

    @Test
    fun `stepping files stops at the ends, and a staged file gives way to the next`() {
        assertEquals("c", FileSteps.step("b", 1, files))
        assertNull(FileSteps.step("c", 1, files))
        assertNull(FileSteps.step("x", 1, files))
        assertEquals("c", FileSteps.after("b", files))
        assertEquals("b", FileSteps.after("c", files))
        assertNull(FileSteps.after("a", listOf("a")))
    }

    @Test
    fun `the stepper goes round past either end when there is another file`() {
        assertEquals("c", FileSteps.cycle("a", -1, files))
        assertEquals("a", FileSteps.cycle("c", 1, files))
        assertEquals("c", FileSteps.cycle("b", 1, files))
        assertNull(FileSteps.cycle("a", -1, listOf("a")))
        assertNull(FileSteps.cycle("x", 1, files))
    }

    @Test
    fun `the file menu lists only the files around the one shown`() {
        val many = (0 until 1000).map(Int::toString)
        assertEquals(listOf("498", "499", "500", "501", "502"), FileSteps.near(500, many, reach = 2))
        assertEquals(listOf("0", "1", "2"), FileSteps.near(0, many, reach = 2))
        assertEquals(listOf("997", "998", "999"), FileSteps.near(999, many, reach = 2))
    }

    @Test
    fun `stepping changes starts at either end and stops at the ends`() {
        assertEquals(0, ChangeStep.step(null, 1, 3))
        assertEquals(2, ChangeStep.step(null, -1, 3))
        assertNull(ChangeStep.step(2, 1, 3))
        assertNull(ChangeStep.step(0, -1, 3))
        assertNull(ChangeStep.step(null, 1, 0))
    }

    @Test
    fun `a reloaded diff with fewer changes keeps the stepped change within them`() {
        assertEquals(2, ChangeStep.kept(5, 3))
        assertEquals(1, ChangeStep.kept(1, 3))
        assertNull(ChangeStep.kept(1, 0))
        assertNull(ChangeStep.kept(null, 3))
    }
}
