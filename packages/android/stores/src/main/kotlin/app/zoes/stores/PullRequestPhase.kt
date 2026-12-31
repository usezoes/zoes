package app.zoes.stores

import app.zoes.wire.GhState

/** What a tree's PR screen shows. Only gh saying the branch has none is `None`, so only that offers Create PR. */
sealed interface PullRequestPhase {
    data object Card : PullRequestPhase

    data object GhMissing : PullRequestPhase

    data object GhSignedOut : PullRequestPhase

    /** The repository has no GitHub remote. */
    data object NoRemote : PullRequestPhase

    /** gh failed and has never said anything for this tree. */
    data object Unreachable : PullRequestPhase

    data object None : PullRequestPhase

    /** The machine couldn't be asked before anything loaded. */
    data class Failed(val why: String) : PullRequestPhase

    data object Loading : PullRequestPhase

    companion object {
        fun of(hasPr: Boolean, problem: String?, loaded: Boolean, error: String?): PullRequestPhase = when {
            hasPr -> Card
            problem == GhState.MISSING -> GhMissing
            problem == GhState.SIGNED_OUT -> GhSignedOut
            problem == GhState.NO_REMOTE -> NoRemote
            problem != null -> Unreachable
            loaded -> None
            error != null -> Failed(error)
            else -> Loading
        }
    }
}
