package app.zoes.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WorktreeNameTest {
    @Test
    fun `a name must be free and valid for git`() {
        val taken = setOf("main", "Foo", "fix/login")
        assertNull(WorktreeName.problem("fix-login_2.0", taken))
        for (used in listOf("main", "foo", "fix")) assertEquals(used, WorktreeName.TAKEN, WorktreeName.problem(used, taken))
        for (bad in listOf("", "fix login", "fix/login", "-x", ".x", "x.", "a..b", "x.lock", "tên", "HEAD")) {
            assertEquals(bad, WorktreeName.INVALID, WorktreeName.problem(bad, taken))
        }
    }

    @Test
    fun `a closed worktree's pushed branch keeps its name taken`() {
        val taken = WorktreeName.taken(listOf("main"), listOf("origin/calm-lynx"), listOf("brave-otter"))
        assertEquals(WorktreeName.TAKEN, WorktreeName.problem("calm-lynx", taken))
        assertTrue(WorktreeName.isTaken("brave-otter", taken))
        assertTrue(WorktreeName.isTaken("dark-mode", WorktreeName.taken(emptyList(), listOf("upstream/dark-mode"))))
        assertEquals(listOf("origin/a"), WorktreeName.openable(listOf("origin/a", "upstream/b")))
        val first = WorktreeName.freeName(0, emptySet())
        assertNotEquals(first, WorktreeName.freeName(0, WorktreeName.taken(emptyList(), listOf(first))))
    }

    @Test
    fun `an empty name falls back to a free one, and the seed wraps round`() {
        fun fresh(seed: Int) = WorktreeName.freeName(seed, emptySet())
        assertEquals(fresh(2), WorktreeName.freeName(0, setOf(fresh(0).uppercase(), "${fresh(1)}/x", "release/1.0")))
        assertEquals(fresh(0), fresh(WorktreeName.adjectives.size * WorktreeName.nouns.size))
        assertEquals("worktree-3", WorktreeName.unique("worktree", setOf("worktree", "worktree-2")))
    }

    @Test
    fun `a PR is a number, a hash number or a pull URL`() {
        val url = "https://github.com/acme/app/pull/123"
        for (ok in listOf("123", " #123 ", url, "$url/files", "$url?w=1", "$url#issuecomment-1")) assertEquals(ok, 123, WorktreeName.parsePR(ok))
        for (bad in listOf("", "#", "+5", "0", "abc", "https://github.com/acme/app/issues/123")) assertNull(bad, WorktreeName.parsePR(bad))
    }

    @Test
    fun `the branch list shows recent branches until a search reaches all and the remote's`() {
        val local = (0 until 25).map { "b$it" } + "fix/login"
        assertEquals(20, WorktreeName.listed(local, listOf("fix/logout"), " ").size)
        assertEquals(
            listOf(WorktreeName.Listed("fix/login", true), WorktreeName.Listed("fix/logout", false)),
            WorktreeName.listed(local, listOf("fix/logout"), "FIX/LOG"),
        )
    }

    @Test
    fun `the default base is main, else master, the current branch, else the newest`() {
        assertEquals("main", WorktreeName.defaultBase(listOf("feat", "fix", "main", "old"), current = "fix"))
        assertEquals("master", WorktreeName.defaultBase(listOf("feat", "fix", "master"), current = "fix"))
        assertEquals("fix", WorktreeName.defaultBase(listOf("feat", "fix"), current = "fix"))
        assertEquals("feat", WorktreeName.defaultBase(listOf("feat", "fix")))
        assertNull(WorktreeName.defaultBase(emptyList()))
    }

    @Test
    fun `an existing branch opens without its remote`() {
        assertEquals("fix/login", WorktreeName.withoutRemote("origin/fix/login"))
    }
}
