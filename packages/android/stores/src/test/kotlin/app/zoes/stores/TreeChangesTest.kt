package app.zoes.stores

import app.zoes.diff.ChangeSection
import app.zoes.wire.CommitFile
import app.zoes.wire.CompareTotals
import app.zoes.wire.FileStatus
import app.zoes.wire.GitCompare
import app.zoes.wire.GitFile
import app.zoes.wire.GitLog
import app.zoes.wire.GitStatus
import app.zoes.wire.GitTotals
import app.zoes.wire.LogCommit
import app.zoes.wire.LogTips
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TreeChangesTest {
    private fun file(i: Int) = GitFile("f$i", FileStatus.MODIFIED, staged = i % 3 == 0, unstaged = i % 3 != 0, added = 1, removed = 0)

    private fun page(from: Int, to: Int, of: Int = 1200, rev: String = "r1", unstaged: Int? = null) = GitStatus(
        "/t", rev, ahead = 0, behind = 0, totals = GitTotals(of, of, 0, staged = (0 until of).count { it % 3 == 0 }, unstaged = unstaged),
        files = (from until to).map(::file), commits = emptyList(), nextCursor = to.takeIf { it < of },
    )

    private val empty = TreeChanges()

    @Test
    fun `later pages extend the list while the rev holds`() {
        val first = empty.take(listOf(page(0, 500)), generation = 0)
        assertFalse(first.complete)
        assertEquals(first, first.extend(page(500, 1000, rev = "other"), cursor = 500, generation = 0))
        assertEquals(first, first.extend(page(1000, 1200), cursor = 1000, generation = 0))
        val all = first.extend(page(500, 1000), 500, 0).extend(page(1000, 1200), 1000, 0)
        assertEquals((0 until 1200).map(::file), all.files)
        assertTrue(all.complete)
    }

    @Test
    fun `a section's count comes from the totals, not from the pages here`() {
        assertEquals(900, empty.take(listOf(page(0, 500, unstaged = 900)), 0).count(ChangeSection.CHANGES))
        assertEquals(400, empty.take(listOf(page(0, 500)), 0).count(ChangeSection.STAGED))
        assertEquals("an older pocketd doesn't count them", 333, empty.take(listOf(page(0, 500)), 0).count(ChangeSection.CHANGES))
    }

    @Test
    fun `staging moves files between the sections and their counts at once`() {
        val held = empty.take(listOf(page(0, 6, of = 6, unstaged = 4)), 0)
        val flipped = held.flip(held.paths(ChangeSection.CHANGES), staged = true)
        assertEquals(6 to 0, flipped.count(ChangeSection.STAGED) to flipped.count(ChangeSection.CHANGES))
        assertTrue(flipped.paths(ChangeSection.CHANGES).isEmpty())
    }

    @Test
    fun `a read that started before a stage can't undo it`() {
        val held = empty.take(listOf(page(0, 6, of = 6)), 0)
        val flipped = held.flip(listOf("f1"), staged = true)
        assertEquals(flipped, flipped.take(listOf(page(0, 6, of = 6)), held.generation))
        assertFalse(flipped.take(listOf(page(0, 6, of = 6)), flipped.generation).files[1].staged)
    }

    @Test
    fun `commit all follows the desktop and defaults on for an older pocketd`() {
        val held = empty.take(listOf(page(0, 1, of = 1)), 0)
        assertTrue(held.commitAll)
        assertFalse(held.copy(head = held.head?.copy(commitAll = false)).commitAll)
    }

    @Test
    fun `push replaces upstream commits only when the desktop allows it and both sides moved`() {
        fun replaces(allowed: Boolean?, unpushed: Int?, unpulled: Int?) =
            empty.take(listOf(page(0, 1, of = 1).copy(forceWithLease = allowed, unpushed = unpushed, unpulled = unpulled)), 0).forceReplaces
        assertEquals(2, replaces(true, 1, 2))
        assertNull(replaces(null, 1, 2))
        assertNull(replaces(true, 0, 2))
        assertNull(replaces(true, 1, 0))
        assertNull(replaces(true, null, null))
    }

    private val tips = LogTips(head = "c0")
    private val commits = (0 until 100).map { LogCommit("c$it", listOf("c${it + 1}"), "me", 0, "s") }

    @Test
    fun `history pages continue the graph, and moved tips start it over`() {
        val both = TreeHistory().take(GitLog(tips, commits.take(50), more = true), 0).take(GitLog(tips, commits.drop(50), more = false), 50)
        assertEquals(100 to 100, both.commits.size to both.graph.rows.size)
        assertFalse(both.more)
        val moved = both.take(GitLog(LogTips(head = "new"), commits.take(50), more = true), 100)
        assertTrue(moved.commits.isEmpty() && moved.more)
        assertEquals("new", moved.tips.head)
    }

    @Test
    fun `a fresh first page keeps the ones here while the tips hold`() {
        val both = TreeHistory().take(GitLog(tips, commits.take(50), more = true), 0).take(GitLog(tips, commits.drop(50), more = false), 50)
        assertEquals(both, both.takeFirst(GitLog(tips, commits.take(50), more = true)))
        assertEquals(50, both.takeFirst(GitLog(LogTips(head = "new"), commits.take(50), more = true)).commits.size)
    }

    @Test
    fun `a compare drops a reply to a read that a newer one overtook`() {
        val files = (0 until 3).map { CommitFile("f$it", FileStatus.MODIFIED) }
        fun page(files: List<CommitFile>, next: Int? = null) = GitCompare("/t", "main", CompareTotals(3, 3, 0), files, next)
        val first = TreeCompare(generation = 1).take(page(files.take(2), next = 2), cursor = 0, generation = 1)
        assertEquals(first, first.take(page(files), cursor = 0, generation = 0))
        assertEquals(first, first.take(page(files.drop(2)), cursor = 5, generation = 1))
        assertEquals(files, first.take(page(files.drop(2)), cursor = 2, generation = 1).files)
    }
}
