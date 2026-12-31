package app.zoes.android.pairing

import androidx.compose.runtime.staticCompositionLocalOf
import app.zoes.stores.HostModel

/** The ways back from a machine whose link ended for good; the shell holds what they act on. */
class EndedActions(val pairAgain: (HostModel) -> Unit, val forget: (HostModel) -> Unit, val restart: (HostModel) -> Unit)

val LocalEndedActions = staticCompositionLocalOf<EndedActions> { error("No way back was provided") }

const val PLAY_STORE = "https://play.google.com/store"
