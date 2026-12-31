package app.zoes.domain

import app.zoes.domain.PullRequestText.ChecksKind
import app.zoes.domain.PullRequestText.MergeStatus
import app.zoes.domain.PullRequestText.MergeStatus.Mark
import app.zoes.wire.CheckRun
import app.zoes.wire.Checks
import app.zoes.wire.CommitRef
import app.zoes.wire.Gate
import app.zoes.wire.PullRequest
import app.zoes.wire.Review
import app.zoes.wire.ReviewThread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private fun pr(gate: String = Gate.READY, base: String = "main") = PullRequest(
    number = 12, title = "t", url = "https://github.com/acme/app/pull/12", state = "OPEN", draft = false, base = base, head = "aaa",
    checks = Checks(0, 0, 0), runs = emptyList(), reviews = emptyList(), requested = emptyList(), mergeable = "MERGEABLE",
    gate = gate, threads = emptyList(),
)

private fun thread(id: String, resolved: Boolean = false) =
    ReviewThread(id = id, path = "src/a.rs", line = 42, outdated = false, resolved = resolved, comments = emptyList())

class PullRequestTextTest {
    @Test
    fun `a PR is offered only for a branch off its base`() {
        assertTrue(PullRequestText.offersCreate("fix", "main"))
        assertFalse(PullRequestText.offersCreate("fix", null))
        assertFalse(PullRequestText.offersCreate("main", "origin/main"))
        assertFalse(PullRequestText.offersCreate(null, "origin/main"))
        assertEquals("main", PullRequestText.baseBranch("origin/main"))
        assertEquals("develop", PullRequestText.baseBranch("develop"))
    }

    @Test
    fun `the merge row says what holds it back`() {
        assertEquals("No conflicts with main", PullRequestText.gate(Gate.READY, "main"))
        assertEquals("Conflicts with main", PullRequestText.gate(Gate.CONFLICTS, "main"))
        assertEquals("Checks in progress", PullRequestText.gate(Gate.CHECKS_RUNNING, "main"))
        assertEquals("Checking for conflicts…", PullRequestText.gate(Gate.CHECKING, "main"))
        assertEquals("Needs an approving review", PullRequestText.gate(Gate.REVIEW_REQUIRED, "main"))
        assertEquals("A branch rule holds the merge", PullRequestText.gate(Gate.BLOCKED, "main"))
        assertEquals("Drafts can't be merged", PullRequestText.gate(Gate.DRAFT, "main"))
        assertEquals("", PullRequestText.gate(Gate.DONE, "main"))
    }

    @Test
    fun `the merge button's status says what holds it back, in the mark and tone that fit`() {
        fun status(gate: String) = PullRequestText.mergeStatus(pr(gate), null, null)
        assertEquals(MergeStatus(Mark.WORKING, PrTone.QUIET, "Checks in progress"), status(Gate.CHECKS_RUNNING))
        assertEquals(MergeStatus(Mark.WORKING, PrTone.QUIET, "Checking for conflicts with ", "main", "…"), status(Gate.CHECKING))
        assertEquals(MergeStatus(Mark.FAILED, PrTone.FAILED, "Conflicts with ", "main"), status(Gate.CONFLICTS))
        assertEquals(MergeStatus(Mark.WAITING, PrTone.WAITING, "Needs an approving review"), status(Gate.REVIEW_REQUIRED))
        assertEquals(PrTone.WAITING, status(Gate.CHANGES_REQUESTED)?.tone)
        assertEquals(PrTone.WAITING, status(Gate.BLOCKED)?.tone)
        assertEquals("develop", PullRequestText.mergeStatus(pr(Gate.CONFLICTS, "origin/develop"), null, null)?.code)
    }

    @Test
    fun `a failed merge, then the agent resolving, come before the gate`() {
        val conflicts = pr(Gate.CONFLICTS)
        assertEquals(
            MergeStatus(Mark.WORKING, PrTone.QUIET, "Claude is resolving the conflict"),
            PullRequestText.mergeStatus(conflicts, null, "Claude is resolving the conflict"),
        )
        assertEquals(
            MergeStatus(Mark.FAILED, PrTone.FAILED, "Couldn't merge: main moved. Try again."),
            PullRequestText.mergeStatus(conflicts, "main moved", "Claude is resolving the conflict"),
        )
    }

    @Test
    fun `a ready PR, a failed check and a draft need no status, as the screen already says so`() {
        for (gate in listOf(Gate.READY, Gate.CHECKS_FAILED, Gate.DRAFT, Gate.DONE)) {
            assertNull(gate, PullRequestText.mergeStatus(pr(gate), null, null))
        }
    }

    @Test
    fun `a merge failure reads as one line from gh's first, ending the sentence once`() {
        assertEquals("Couldn't merge: main moved while merging. Try again.", PullRequestText.mergeFailure("main moved while merging"))
        assertEquals(
            "Couldn't merge: Pull request is not mergeable. Try again.",
            PullRequestText.mergeFailure("Pull request is not mergeable.\nSee https://docs.github.com"),
        )
        assertEquals("Couldn't merge. Try again.", PullRequestText.mergeFailure("  \n"))
    }

    @Test
    fun `every check is listed, the failed ones first and the rest as gh gave them`() {
        val runs = listOf("a" to "passed", "b" to "pending", "c" to "failed", "d" to "skipped", "e" to "failed").map { CheckRun(it.first, it.second) }
        assertEquals(listOf("c", "e", "a", "b", "d"), PullRequestText.orderedChecks(pr().copy(runs = runs)).map { it.name })
    }

    @Test
    fun `the Checks row says how many are running, failed and passed, worst first`() {
        assertEquals("1 running, 2 passed", PullRequestText.checksSummary(Checks(passed = 2, failed = 0, pending = 1), 3))
        assertEquals("1 failed, 1 running, 2 passed", PullRequestText.checksSummary(Checks(passed = 2, failed = 1, pending = 1), 4))
        assertEquals("3 passed", PullRequestText.checksSummary(Checks(passed = 3, failed = 0, pending = 0), 3))
        assertNull(PullRequestText.checksSummary(Checks(0, 0, 0), 0))
        assertEquals("1 passed, 2 skipped", PullRequestText.checksSummary(Checks(passed = 1, failed = 0, pending = 0), 3))
    }

    @Test
    fun `the Status row calls an open PR ready for review, a draft a draft, and a finished one what it is`() {
        assertEquals("Ready for review", PullRequestText.statusLabel("OPEN", false))
        assertEquals("Draft", PullRequestText.statusLabel("OPEN", true))
        assertEquals("Merged", PullRequestText.statusLabel("MERGED", false))
        assertEquals("Closed", PullRequestText.statusLabel("CLOSED", false))
    }

    @Test
    fun `the byline names the repository by its name and says how long ago the PR was opened`() {
        val url = "https://github.com/acme/ferry/pull/128"
        assertEquals("ferry#128", PullRequestText.reference(url, 128))
        assertEquals("https://github.com/acme/ferry/blob/abc/docs/a.md#L3", PullRequestText.blob(url, "abc", "docs/a.md", 3))
        assertEquals("https://github.com/acme/ferry/issues/212", PullRequestText.blob(url, "abc", "/acme/ferry/issues/212", null))
        assertEquals("https://github.com/acme/ferry/blob/abc/docs/FAQ%23v2.md", PullRequestText.blob(url, "abc", "docs/FAQ#v2.md", null))
        assertEquals("43m ago", PullRequestText.opened(1_000_000L - 43 * 60, 1_000_000))
        assertEquals("3h ago", PullRequestText.opened(1_000_000L - 3 * 3600, 1_000_000))
        assertEquals("just now", PullRequestText.opened(1_000_000, 1_000_000))
        assertEquals("yesterday", PullRequestText.opened(1_000_000L - 30 * 3600, 1_000_000))
        assertNull(PullRequestText.opened(null, 1_000_000))
    }

    @Test
    fun `a reviewer is listed once, whether they reviewed, were asked, or both`() {
        val p = pr().copy(reviews = listOf(Review("rina", "APPROVED"), Review("bo", "COMMENTED")), requested = listOf("bo", "jo"))
        assertEquals(listOf("rina", "bo", "jo"), PullRequestText.reviewers(p))
        assertEquals(emptyList<String>(), PullRequestText.reviewers(pr()))
    }

    @Test
    fun `the comments row counts what is unresolved`() {
        assertEquals("None yet", PullRequestText.commentsValue(emptyList()))
        assertEquals("2 unresolved", PullRequestText.commentsValue(listOf(thread("1"), thread("2", true), thread("3"))))
        assertEquals("All resolved", PullRequestText.commentsValue(listOf(thread("1", true))))
    }

    @Test
    fun `a list row ends with how its checks stand, the worst first, merged ones saying so`() {
        val rows = listOf(
            PullRequestText.listStatus("OPEN", Checks(passed = 3, failed = 1, pending = 2)),
            PullRequestText.listStatus("OPEN", Checks(passed = 2, failed = 0, pending = 1)),
            PullRequestText.listStatus("OPEN", Checks(passed = 3, failed = 0, pending = 0)),
            PullRequestText.listStatus("MERGED", Checks(passed = 3, failed = 0, pending = 0)),
            PullRequestText.listStatus("OPEN", Checks(passed = 0, failed = 0, pending = 0)),
        )
        assertEquals(listOf(ChecksKind.FAILED, ChecksKind.WORKING, ChecksKind.PASSED, ChecksKind.PASSED, null), rows.map { it.kind })
        assertEquals(listOf("1 failed", "2 of 3", "3 passed", "Merged · 3 passed", "No checks"), rows.map { it.text })
    }

    @Test
    fun `a PR's icon shows its state as GitHub does, whatever its checks`() {
        assertEquals(PrTone.SUCCESS, PullRequestText.glyph("OPEN", false).second)
        assertEquals(PrTone.MUTED, PullRequestText.glyph("OPEN", true).second)
        assertEquals(PrTone.MERGED, PullRequestText.glyph("MERGED", false).second)
        assertEquals(PrTone.FAILED, PullRequestText.glyph("CLOSED", false).second)
    }

    @Test
    fun `a PR's badge names its state as GitHub's does, a draft only while open`() {
        assertEquals("Open", PullRequestText.stateLabel("OPEN", false))
        assertEquals("Draft", PullRequestText.stateLabel("OPEN", true))
        assertEquals("Merged", PullRequestText.stateLabel("MERGED", true))
        assertEquals("Closed", PullRequestText.stateLabel("CLOSED", false))
    }

    @Test
    fun `without an agent the PR is titled by its first commit and lists them all`() {
        assertEquals("Fix the race" to "", PullRequestText.fromCommits(listOf(CommitRef("a", "Fix the race"))))
        assertEquals(
            "Fix the race" to "- Fix the race\n- Add a test",
            PullRequestText.fromCommits(listOf(CommitRef("b", "Add a test"), CommitRef("a", "Fix the race"))),
        )
    }

    @Test
    fun `a new PR's top line names its branch into its base and how far ahead it is`() {
        assertEquals("fix → main · 3 commits ahead", PullRequestText.headLine("fix", "origin/main", 3))
        assertEquals("fix → main · 1 commit ahead", PullRequestText.headLine("fix", "main", 1))
        assertEquals("fix → develop", PullRequestText.headLine("fix", "develop", null))
    }

    @Test
    fun `a merge method is remembered for the PR's repository`() {
        assertEquals("acme/app", PullRequestText.repo("https://github.com/acme/app/pull/12"))
        assertNull(PullRequestText.repo("not a url"))
    }

    @Test
    fun `a reply names the gh account it posts as, and the Mac it posts from`() {
        assertEquals("Posts to GitHub as @me from Studio", PullRequestText.postsAs("me", "Studio"))
        assertEquals("Posts to GitHub as Studio's gh account", PullRequestText.postsAs(null, "Studio"))
    }

    @Test
    fun `gh's problems say what to run on which Mac`() {
        assertEquals("GitHub CLI isn't signed in" to "On Studio, run gh auth login.", PullRequestText.ghProblem(false, "Studio"))
        assertEquals("On Studio, run brew install gh, then gh auth login.", PullRequestText.ghProblem(true, "Studio").second)
    }

    @Test
    fun `the callout counts what there is to fix`() {
        assertEquals("3 things to fix" to "1 failed check · 2 review comments", PullRequestText.fixSummary(1, 2))
        assertEquals("1 thing to fix" to "1 review comment", PullRequestText.fixSummary(0, 1))
        assertEquals("Claude is resolving the conflict", PullRequestText.resolving("Claude"))
    }

    @Test
    fun `the create button says draft when it makes one, and what gh does while it works`() {
        assertEquals("Create PR", PullRequestText.createLabel(false, null))
        assertEquals("Create draft PR", PullRequestText.createLabel(true, null))
        assertEquals("Creating draft PR…", PullRequestText.createLabel(true, "Creating draft PR…"))
    }

    @Test
    fun `a check says how it stands in a word`() {
        assertEquals(listOf("Failed", "Running", "Skipped", "Passed"), listOf("failed", "pending", "skipped", "passed").map(PullRequestText::checkStatus))
    }

    @Test
    fun `a commenter is their first two initials, the same colour every time`() {
        assertEquals("MR", PullRequestText.initials("Mira R."))
        assertEquals("RI", PullRequestText.initials("rina"))
        assertEquals("J", PullRequestText.initials("j"))
        assertEquals(PullRequestText.avatarColor("rina"), PullRequestText.avatarColor("rina"))
    }
}
