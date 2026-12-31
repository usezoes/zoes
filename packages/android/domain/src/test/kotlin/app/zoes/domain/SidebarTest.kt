package app.zoes.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SidebarPlacesTest {
    @Test
    fun `a scratch folder is one directly in Zoes' sessions folder`() {
        assertTrue(HomeList.isScratch("/home/a/.zoes/sessions/calm-otter"))
        assertTrue(HomeList.isScratch("/home/a/.anywhere/sessions/x"))
        assertFalse(HomeList.isScratch("/home/a/.zoes/sessions/"))
        assertFalse(HomeList.isScratch("/home/a/.zoes/sessions/x/y"))
        assertFalse(HomeList.isScratch("/home/a/sessions/x"))
    }

    @Test
    fun `a folder's worktree is the one holding it most closely`() {
        val trees = listOf("/a/foo", "/a/foo/.worktrees/fix")
        assertEquals("/a/foo/.worktrees/fix", Sidebar.worktreeOf("/a/foo/.worktrees/fix/src", trees))
        assertEquals("/a/foo", Sidebar.worktreeOf("/a/foo/src", trees))
        assertEquals(null, Sidebar.worktreeOf("/a/foobar", trees))
    }
}
