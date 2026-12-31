package app.zoes.stores

import app.zoes.wire.CheckRun
import app.zoes.wire.CommitRef
import app.zoes.wire.GhState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PullRequestDecisionsTest {
    @Test
    fun `a branch with no commits over its base has nothing to open`() {
        assertFalse(NewPr("fix", "main", ahead = 0).hasCommits)
        assertTrue(NewPr("fix", "main", ahead = 2).hasCommits)
        assertTrue(NewPr("fix", "main", ahead = null).hasCommits)
    }

    @Test
    fun `a new PR's line names its branch into its base, and there is none without a branch`() {
        assertEquals("fix → main · 2 commits ahead", NewPr("fix", "origin/main", 2, listOf(CommitRef("a", "s"))).line)
        val detached = NewPr(null, "main")
        assertNull(detached.line)
        assertFalse(detached.offered)
    }

    @Test
    fun `a thread reads as replied once someone else answers`() {
        assertEquals(ThreadState.OPEN, ThreadState.of(thread("a", authors = listOf("mira"))))
        assertEquals(ThreadState.OPEN, ThreadState.of(thread("a", authors = listOf("mira", "mira"))))
        assertEquals(ThreadState.REPLIED, ThreadState.of(thread("a")))
        assertEquals(ThreadState.RESOLVED, ThreadState.of(thread("a", resolved = true)))
        assertEquals(ThreadState.SENT, ThreadState.of(thread("a"), sent = true))
        assertEquals(ThreadState.RESOLVED, ThreadState.of(thread("a", resolved = true), sent = true))
    }

    @Test
    fun `what can still be sent is each failed check and open thread the agent isn't fixing`() {
        val p = samplePr(
            threads = listOf(thread("1", authors = listOf("mira")), thread("2"), thread("3", resolved = true), thread("4", authors = listOf("kai"))),
        ).copy(runs = listOf(CheckRun("a", "failed"), CheckRun("b", "passed"), CheckRun("c", "failed")))
        val (checks, threads) = ThreadGroups.unsent(p, null)
        assertEquals(listOf("a", "c"), checks.map { it.name })
        assertEquals(listOf("1", "4"), threads.map { it.id })
        val (left, open) = ThreadGroups.unsent(p, SentFixes("aaa", threads = setOf("1"), checks = setOf("a")))
        assertEquals(listOf("c"), left.map { it.name })
        assertEquals(listOf("4"), open.map { it.id })
    }

    @Test
    fun `threads group by file in the order each file first comes, unresolved only by default`() {
        val threads = listOf(
            thread("1", path = "b.rs"), thread("2", path = "a.rs", resolved = true), thread("3", path = "a.rs"),
            thread("4", path = "b.rs", outdated = true),
        )
        val open = ThreadGroups.group(threads, ThreadFilter())
        assertEquals(listOf("b.rs", "a.rs"), open.map { it.path })
        assertEquals(listOf(listOf("1", "4"), listOf("3")), open.map { g -> g.threads.map { it.id } })
        assertEquals(listOf(listOf("1", "4"), listOf("2", "3")), ThreadGroups.group(threads, ThreadFilter(resolved = true)).map { g -> g.threads.map { it.id } })
        assertEquals(listOf(listOf("1"), listOf("3")), ThreadGroups.group(threads, ThreadFilter(outdated = false)).map { g -> g.threads.map { it.id } })
        assertEquals(3, ThreadGroups.unresolved(threads))
        assertEquals("Reply to mira…", ThreadGroups.replyPrompt(thread("a")))
    }

    @Test
    fun `a PR with no threads has no review comments yet`() {
        assertEquals(NoThreads.NoComments, ThreadGroups.empty(emptyList(), ThreadFilter()))
    }

    @Test
    fun `unresolved threads hidden only for being outdated are counted, never called resolved`() {
        val threads = listOf(thread("1", outdated = true), thread("2", outdated = true), thread("3", resolved = true))
        assertEquals(NoThreads.OutdatedHidden(2), ThreadGroups.empty(threads, ThreadFilter(outdated = false)))
        assertNull(ThreadGroups.empty(threads, ThreadFilter(resolved = true, outdated = false)))
        assertNull(ThreadGroups.empty(threads, ThreadFilter()))
    }

    @Test
    fun `all resolved only when none is unresolved`() {
        val threads = listOf(thread("1", resolved = true), thread("2", resolved = true, outdated = true))
        assertEquals(NoThreads.AllResolved, ThreadGroups.empty(threads, ThreadFilter(outdated = false)))
        assertNull(ThreadGroups.empty(threads, ThreadFilter(resolved = true)))
    }

    @Test
    fun `only gh saying there is none shows No pull request, and so offers Create PR`() {
        assertEquals(PullRequestPhase.None, PullRequestPhase.of(false, null, loaded = true, error = null))
        assertEquals(PullRequestPhase.Unreachable, PullRequestPhase.of(false, GhState.FAILED, loaded = true, error = null))
        assertEquals(PullRequestPhase.NoRemote, PullRequestPhase.of(false, GhState.NO_REMOTE, loaded = true, error = null))
        assertEquals(PullRequestPhase.Unreachable, PullRequestPhase.of(false, "somethingNew", loaded = true, error = null))
    }

    @Test
    fun `gh missing or signed out each say so, and a PR shows whatever else is wrong`() {
        assertEquals(PullRequestPhase.GhMissing, PullRequestPhase.of(false, GhState.MISSING, loaded = true, error = null))
        assertEquals(PullRequestPhase.GhSignedOut, PullRequestPhase.of(false, GhState.SIGNED_OUT, loaded = true, error = null))
        assertEquals(PullRequestPhase.Card, PullRequestPhase.of(true, GhState.FAILED, loaded = true, error = "x"))
    }

    @Test
    fun `before any answer, a failed ask shows its reason and otherwise it loads`() {
        assertEquals(PullRequestPhase.Failed("Not connected"), PullRequestPhase.of(false, null, loaded = false, error = "Not connected"))
        assertEquals(PullRequestPhase.Loading, PullRequestPhase.of(false, null, loaded = false, error = null))
    }

    @Test
    fun `what was sent to the agent is fixing until the PR shows it done or its head moves`() {
        val sent = SentFixes.adding(null, samplePr(), listOf("1"), listOf("test"), false)
        val both = SentFixes.adding(sent, samplePr(), emptyList(), emptyList(), true)
        assertEquals(2, both.items)
        // The PR merges cleanly, so the conflict is done once sent.
        assertEquals(sent, both.left(samplePr()))
        assertEquals(emptySet<String>(), sent.left(samplePr().resolving("1", true))?.threads)
        assertNull(sent.left(samplePr(head = "bbb")))
        assertEquals(setOf("2"), SentFixes.adding(sent, samplePr(head = "bbb"), listOf("2"), emptyList(), false).threads)
    }

    @Test
    fun `a sent check is fixed once every run of it passed or skipped, and a sent conflict once the PR merges cleanly`() {
        val sent = SentFixes("aaa", checks = setOf("test", "build", "gone"), conflict = true)
        val left = sent.left(samplePr().copy(mergeable = "CONFLICTING"))
        assertEquals(setOf("test", "gone"), left?.checks)
        assertEquals(true, left?.conflict)
        assertNull(SentFixes("x").left(samplePr()))
    }

    @Test
    fun `each failed check and review thread goes to the agent numbered, with its log and code`() {
        val commented = thread("1", authors = listOf("mira", "bo"))
        assertEquals(
            "Fix what holds back PR #12 (https://github.com/acme/app/pull/12):\n\n" +
                "1. The check \"test\" failed. Its log: https://ci/1\n\n" +
                "2. A review comment on src/a.rs:42:\n```\n-c\n+d\n e\n```\nmira: said\nbo: said\n\n" +
                "Then commit and push.",
            FixPrompt.fix(samplePr(), listOf(CheckRun("test", "failed", "https://ci/1")), listOf(commented)),
        )
        assertTrue(FixPrompt.fix(samplePr(), listOf(CheckRun("lint", "failed")), emptyList()).contains("1. The check \"lint\" failed.\n"))
    }

    @Test
    fun `the conflict prompt merges origin's copy of the base`() {
        val want = "Merge origin/main into this branch and resolve the conflicts, then push."
        assertEquals(want, FixPrompt.conflict("main"))
        assertEquals(want, FixPrompt.conflict("origin/main"))
    }

    @Test
    fun `a hunk tail skips its header, and a thread's place is its path and line`() {
        assertEquals(listOf("+a"), FixPrompt.hunkTail("@@ -1 +1 @@\n+a"))
        assertEquals(listOf("-c", "+d", " e"), FixPrompt.hunkTail("@@ -1,4 +1,4 @@\n a\n b\n-c\n+d\n e"))
        assertEquals(emptyList<String>(), FixPrompt.hunkTail(""))
        assertEquals(emptyList<String>(), FixPrompt.hunkTail(null))
        assertEquals("src/a.rs:42", FixPrompt.place(thread("a")))
        assertEquals("src/a.rs", FixPrompt.place(thread("a").copy(line = null)))
    }

    @Test
    fun `a hunk's lines are numbered back from the thread's line on its side, skipping the lines it isn't on`() {
        val hunk = listOf(" a", "+b", "-c", "+d")
        val new = HunkLines.numbered(hunk, 10, left = false)
        assertEquals(listOf(8, 9, null, 10), new.map { it.number })
        assertEquals(hunk, new.map { it.text })
        assertEquals(listOf(9, null, 10, null), HunkLines.numbered(hunk, 10, left = true).map { it.number })
        assertEquals(listOf(null, null, null, null), HunkLines.numbered(hunk, null, left = false).map { it.number })
    }

    @Test
    fun `a folded comment reads as plain words, without markdown's marks`() {
        assertEquals("This retries forever, say at 5. one two", ThreadGroups.preview("This retries **forever**, say at `5`.\n\n- *one*\n- [two](https://example.com)"))
    }
}
