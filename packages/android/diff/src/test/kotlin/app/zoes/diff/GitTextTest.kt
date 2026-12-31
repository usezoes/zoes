package app.zoes.diff

import app.zoes.wire.FileStatus
import app.zoes.wire.GitFile
import app.zoes.wire.GitStatus
import app.zoes.wire.GitTotals
import app.zoes.wire.LogTips
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GitTextTest {
    private val utc = ZoneId.of("UTC")
    private val now = 1_792_832_400L
    private val status = GitStatus(
        "/tree", "rev", ahead = 2, behind = 0, totals = GitTotals(1, 0, 0, 0), files = emptyList(), commits = emptyList(),
        branch = "calm-otter", upstream = "origin/calm-otter", base = "main", unpushed = 2,
    )

    @Test
    fun `ages read as minutes, hours, yesterday, days, then a date`() {
        fun age(ago: Long) = GitText.age(now - ago, now, utc)
        assertEquals(listOf("now", "5m", "3h", "Yesterday", "2d"), listOf(30L, 300L, 3 * 3_600L, 30 * 3_600L, 2 * 86_400L).map(::age))
        assertEquals("1 Jan 1970", GitText.age(0, now, utc))
    }

    @Test
    fun `a commit reads as today, yesterday or its day`() {
        assertEquals("Today, 08:00", GitText.committedAt(now - 3_600, now, utc))
        assertEquals("Yesterday, 09:00", GitText.committedAt(now - 86_400, now, utc))
        assertEquals("19 Oct, 09:00", GitText.committedAt(now - 86_400 * 5, now, utc))
    }

    @Test
    fun `push counts unpushed commits and publishes a branch without upstream`() {
        assertEquals("Push 2", GitText.push(status))
        assertNull(GitText.push(status.copy(unpushed = 0)))
        assertEquals("Publish Branch", GitText.push(status.copy(unpushed = null)))
        assertNull(GitText.push(status.copy(branch = null, detached = true, unpushed = null)))
    }

    @Test
    fun `the branch bar names the branch or says there is none`() {
        assertEquals("calm-otter", GitText.branchName(status))
        assertEquals("Detached HEAD", GitText.branchName(status.copy(detached = true)))
        assertEquals("No branch", GitText.branchName(status.copy(branch = null)))
    }

    @Test
    fun `pull counts what the upstream has and hides when there is nothing`() {
        assertEquals("Pull", GitText.pull(status))
        assertEquals("Pull 12", GitText.pull(status.copy(unpulled = 12)))
        assertNull(GitText.pull(status.copy(unpulled = 0)))
        assertNull(GitText.pull(status.copy(upstream = null)))
    }

    @Test
    fun `the force push confirm names the branch, what it replaces and the remote`() {
        assertNull(GitText.forcePush(status, null))
        assertEquals(GitText.Confirm("Force push calm-otter?", "Replaces 1 commit on origin."), GitText.forcePush(status, 1))
        assertEquals("Replaces 4 commits on fork.", GitText.forcePush(status.copy(upstream = "fork/team/calm-otter"), 4)?.message)
    }

    @Test
    fun `stage all says how many only while it runs`() {
        assertEquals("Stage all", GitText.stageAll(ChangeSection.CHANGES, null, 0))
        assertEquals("Unstage all", GitText.stageAll(ChangeSection.STAGED, null, 0))
        assertEquals("Staging ${GitText.count(1200)}…", GitText.stageAll(ChangeSection.CHANGES, ChangeSection.CHANGES, 1200))
        assertEquals("Unstage all", GitText.stageAll(ChangeSection.STAGED, ChangeSection.CHANGES, 1200))
    }

    @Test
    fun `the discard confirm names one file or counts them, and says untracked ones get deleted`() {
        fun file(path: String, status: String) = GitFile(path, status, staged = false, unstaged = true)
        val files = listOf(file("a.swift", FileStatus.MODIFIED), file("src/b.swift", FileStatus.UNTRACKED), file("c.swift", FileStatus.UNTRACKED))
        assertEquals("Discard changes to b.swift?", GitText.discardTitle(listOf("src/b.swift")))
        assertEquals("Discard changes to 2 files?", GitText.discardTitle(listOf("a.swift", "c.swift")))
        assertEquals("Unstaged edits can't be restored", GitText.discardFacts(listOf("a.swift"), files))
        assertEquals("Unstaged edits can't be restored\nDeletes 1 untracked file", GitText.discardFacts(listOf("a.swift", "src/b.swift"), files))
        assertEquals("Unstaged edits can't be restored\nDeletes 2 untracked files", GitText.discardFacts(listOf("src/b.swift", "c.swift"), files))
    }

    @Test
    fun `the change menu counts changes, then shows where it is`() {
        assertEquals("42 changes", GitText.position(null, 42))
        assertEquals("1 change", GitText.position(null, 1))
        assertEquals("3 of 42", GitText.position(2, 42))
    }

    @Test
    fun `a path splits into name and folder`() {
        assertEquals(GitText.Path("c.swift", "a/b"), GitText.split("a/b/c.swift"))
        assertEquals(GitText.Path("README.md", ""), GitText.split("README.md"))
    }

    @Test
    fun `a row says what happened to a file and where it is`() {
        assertEquals("src", GitText.detail("src/a.ts", FileStatus.MODIFIED, inTree = false))
        assertEquals("Project root", GitText.detail("package.json", FileStatus.MODIFIED, inTree = false))
        assertEquals("New · src", GitText.detail("src/a.ts", FileStatus.UNTRACKED, inTree = false))
        assertEquals("Deleted", GitText.detail("src/a.ts", FileStatus.DELETED, inTree = true))
        assertEquals("", GitText.detail("src/a.ts", FileStatus.MODIFIED, inTree = true))
    }

    @Test
    fun `a new file counts only added lines, and a deleted one only removed`() {
        assertEquals(ShownCounts(added = true, removed = false), ShownCounts(FileStatus.ADDED))
        assertEquals(ShownCounts(added = true, removed = false), ShownCounts(FileStatus.UNTRACKED))
        assertEquals(ShownCounts(added = false, removed = true), ShownCounts(FileStatus.DELETED))
        assertEquals(ShownCounts(added = true, removed = true), ShownCounts(FileStatus.MODIFIED))
        assertEquals(ShownCounts(added = true, removed = true), ShownCounts(null))
    }

    @Test
    fun `tips label the commits they point at by name`() {
        val tips = LogTips(head = "h", branch = "calm-otter", upstream = "u", base = "h")
        assertEquals(listOf("calm-otter", "main"), tipLabels("h", tips, status).map { it.name })
        assertEquals(listOf("origin/calm-otter"), tipLabels("u", tips, status).map { it.name })
        assertEquals(emptyList<TipLabel>(), tipLabels("x", tips, status))
    }
}
