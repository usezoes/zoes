package app.zoes.domain

import app.zoes.wire.Branch
import app.zoes.wire.BranchList
import app.zoes.wire.Project
import app.zoes.wire.Worktree
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NewSessionTest {
    @Test
    fun `a new session takes the machine's default access`() {
        assertEquals("edits", NewSession.access(machine = "edits", phoneMax = "full"))
    }

    @Test
    fun `with no default it starts on auto`() {
        assertEquals("auto", NewSession.access(machine = null, phoneMax = "full"))
        assertEquals("auto", NewSession.access(machine = "nonsense", phoneMax = "auto"))
    }

    @Test
    fun `it never starts on full by default`() {
        assertEquals("auto", NewSession.access(machine = "full", phoneMax = "full"))
    }

    @Test
    fun `it never passes what the machine lets a phone have`() {
        assertEquals("ask", NewSession.access(machine = "auto", phoneMax = "ask"))
        assertEquals("edits", NewSession.access(machine = null, phoneMax = "edits"))
        assertEquals("ask", NewSession.access(machine = "auto", phoneMax = "nonsense"))
    }

    private val tree = Worktree("fix", "/repo-fix", "fix-it", isMain = false)
    private val main = Worktree("repo", "/repo", "main", isMain = true)

    @Test
    fun `a new worktree branches off the project's own checkout, else its first, else its folder`() {
        assertEquals("/repo", NewSession.home(Project("/repo", "repo", listOf(tree, main))))
        assertEquals("/repo-fix", NewSession.home(Project("/repo", "repo", listOf(tree))))
        assertEquals("/repo", NewSession.home(Project("/repo", "repo", emptyList())))
    }

    @Test
    fun `until the branches are listed, the base is the one the project is on`() {
        val project = Project("/repo", "repo", listOf(tree, main.copy(branch = "dev")))
        assertEquals("dev", NewSession.defaultBase(project, null))
        assertNull(NewSession.defaultBase(project.copy(worktrees = listOf(tree)), null))
        assertEquals("main", NewSession.defaultBase(project, BranchList(listOf(Branch("dev"), Branch("main")), emptyList(), current = "dev")))
        assertEquals("live", NewSession.defaultBase(project, BranchList(listOf(Branch("dev"), Branch("live")), emptyList(), current = "live")))
    }

    @Test
    fun `a new worktree can't take a branch's name or another's folder`() {
        val taken = NewSession.taken(Project("/repo", "repo", listOf(tree, main)), BranchList(listOf(Branch("dev")), listOf(Branch("origin/live"))))
        for (name in listOf("dev", "live", "repo-fix")) assertTrue(name, WorktreeName.isTaken(name, taken))
        assertFalse(WorktreeName.isTaken("otter", taken))
    }

    @Test
    fun `a new Local takes the first free number`() {
        assertEquals("Local 1", NewSession.localName(emptyList()))
        assertEquals("Local 2", NewSession.localName(listOf("Local 1", "Local 3")))
    }
}
