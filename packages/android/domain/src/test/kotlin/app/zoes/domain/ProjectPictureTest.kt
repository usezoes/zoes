package app.zoes.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProjectPictureTest {
    @Test
    fun `a name picks the picture iOS picks`() {
        // What the iOS app's `PixelIcon.stable` answers.
        assertEquals(listOf(6, 5, 2), listOf("zoes", "ferry", "Atlas").map { projectPicture(it, 8) })
    }

    @Test
    fun `a long name past 32 bits still lands on a picture`() {
        assertTrue(projectPicture("a very long project name — với dấu 🚀".repeat(20), 8) in 0..7)
    }
}
