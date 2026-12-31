package app.zoes.diff

import app.zoes.wire.GitTotals
import org.junit.Assert.assertEquals
import org.junit.Test

class CommitStepTest {
    private fun totals(files: Int, staged: Int) = GitTotals(files, added = 0, removed = 0, staged = staged)

    private fun step(files: Int, staged: Int, kind: CommitKind, message: String = "Edit", busy: Boolean = false, commitAll: Boolean = true) =
        commitStep(totals(files, staged), kind, message, busy, commitAll)

    @Test
    fun `nothing commits while git works`() {
        for (kind in CommitKind.entries) assertEquals(CommitStep.Skip, step(1, 1, kind, busy = true))
    }

    @Test
    fun `with nothing changed only amend runs`() {
        assertEquals(CommitStep.Skip, step(0, 0, CommitKind.COMMIT))
        assertEquals(CommitStep.Skip, step(0, 0, CommitKind.PUSH))
        assertEquals(CommitStep.Run(all = false), step(0, 0, CommitKind.AMEND, message = ""))
    }

    @Test
    fun `a commit without a message asks for one, and amend keeps the last`() {
        assertEquals(CommitStep.AskMessage, step(1, 1, CommitKind.COMMIT, message = " \n"))
        assertEquals(CommitStep.AskMessage, step(1, 1, CommitKind.PUSH, message = ""))
        assertEquals(CommitStep.Run(all = false), step(1, 1, CommitKind.AMEND, message = ""))
    }

    @Test
    fun `a commit takes every change when none is staged and only the staged otherwise`() {
        assertEquals(CommitStep.Run(all = true), step(2, 0, CommitKind.COMMIT))
        assertEquals(CommitStep.Run(all = false), step(2, 1, CommitKind.PUSH))
        assertEquals(CommitStep.Run(all = false), step(2, 0, CommitKind.AMEND))
        assertEquals(5, commitCount(totals(5, 0), commitAll = true))
        assertEquals(2, commitCount(totals(5, 2), commitAll = true))
        assertEquals(0, commitCount(totals(5, 0), commitAll = false))
    }

    @Test
    fun `when only staged files may go, it asks to stage first`() {
        assertEquals(CommitStep.StageFirst, step(1, 0, CommitKind.COMMIT, commitAll = false))
        assertEquals(CommitStep.Run(all = false), step(1, 1, CommitKind.COMMIT, commitAll = false))
    }
}
