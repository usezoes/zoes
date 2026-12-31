package app.zoes.diff

import app.zoes.wire.GitTotals

enum class CommitKind { COMMIT, PUSH, AMEND }

/** What the commit composer's button does now. */
sealed interface CommitStep {
    data object Skip : CommitStep
    data object AskMessage : CommitStep

    /** Nothing is staged, and the settings say to commit only what is. */
    data object StageFirst : CommitStep

    /** `all` stages every change first, because none is staged. */
    data class Run(val all: Boolean) : CommitStep
}

/** Commits the staged files, or with `commitAll` every change when none is staged. Amending keeps the last message unless a new one is typed. */
fun commitStep(totals: GitTotals, kind: CommitKind, message: String, busy: Boolean, commitAll: Boolean): CommitStep {
    val amend = kind == CommitKind.AMEND
    val noneStaged = totals.staged == 0
    return when {
        busy || !amend && totals.files == 0 -> CommitStep.Skip
        amend -> CommitStep.Run(all = false)
        noneStaged && !commitAll -> CommitStep.StageFirst
        message.isBlank() -> CommitStep.AskMessage
        else -> CommitStep.Run(all = noneStaged)
    }
}

/** How many files a commit takes. */
fun commitCount(totals: GitTotals, commitAll: Boolean): Int = if (totals.staged == 0 && commitAll) totals.files else totals.staged
