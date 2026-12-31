package app.zoes.domain

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.TimeZone

class TimeTextTest {
    @Test
    fun `elapsed reads seconds, then minutes, then hours, then days`() {
        assertEquals(listOf("0s", "12s", "3m 4s", "1h 2m", "1d 3h"), listOf(-5L, 12, 184, 3_720, 97_200).map(TimeText::elapsed))
    }

    @Test
    fun `timestamps read 24-hour time in the reader's zone`() {
        fun at(zone: String) = TimeText.clock(1_782_920_700_000, TimeZone.getTimeZone(zone))
        assertEquals(listOf("15:45", "9:05"), listOf("GMT", "GMT-06:40").map(::at))
    }

    @Test
    fun `the launch clock reads minutes and padded seconds, and a step's time tenths of a second under a minute`() {
        assertEquals("0:00", TimeText.stopwatch(-3))
        assertEquals("0:09", TimeText.stopwatch(9))
        assertEquals("12:30", TimeText.stopwatch(750))
        assertEquals("0.4s", TimeText.took(0.44))
        assertEquals("59.9s", TimeText.took(59.9))
        assertEquals("rounds before it picks the form", "1:00", TimeText.took(59.96))
        assertEquals("1:15", TimeText.took(75.0))
    }

    @Test
    fun `ago reads now, minutes, hours, yesterday, then days, and nothing for no time`() {
        val now = 10 * 86_400_000L
        assertEquals("", TimeText.ago(0, now))
        assertEquals("now", TimeText.ago(now + 5_000, now))
        assertEquals("12m", TimeText.ago(now - 12 * 60_000, now))
        assertEquals("3h", TimeText.ago(now - 3 * 3_600_000, now))
        assertEquals("yesterday", TimeText.ago(now - 30 * 3_600_000, now))
        assertEquals("4d", TimeText.ago(now - 4 * 86_400_000, now))
    }
}
