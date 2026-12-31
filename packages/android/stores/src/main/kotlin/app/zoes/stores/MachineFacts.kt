package app.zoes.stores

import app.zoes.wire.Scope

data class Grant(val scope: String, val title: String, val allowed: Boolean)

/** What the settings say about a machine and what this phone may do on it. */
object MachineFacts {
    /** The four phone scopes, each marked as granted or not. A machine older than scopes.v1 sends none: every one is assumed. */
    fun grants(scopes: List<String>?) = listOf(
        Scope.OBSERVE to "See sessions and changes",
        Scope.DRIVE to "Send prompts and type",
        Scope.APPROVE to "Answer permissions",
        Scope.SPAWN to "Start sessions and worktrees",
    ).map { (scope, title) -> Grant(scope, title, scopes == null || scope in scopes || Scope.OWNER in scopes) }

    /** "Connected · 0.1.13", or how the link reads when it isn't up. */
    fun status(reachability: Reachability, version: String?) =
        if (reachability == Reachability.ONLINE && version != null) "${reachability.label} · $version" else reachability.label
}

/** What a machine whose link ended for good says. */
data class EndedCopy(val title: String, val message: String)

fun Reachability.endedCopy(machine: String) = when (this) {
    Reachability.REVOKED -> EndedCopy("Removed from $machine", "This device was removed in Zoes on the machine. Pair again with a new code to come back.")
    Reachability.UPDATE_MACHINE -> EndedCopy("Update Zoes on $machine", "The machine’s Zoes is older than this app. Update it on the machine, then try again.")
    Reachability.UPDATE_APP -> EndedCopy("Update this app", "$machine runs a newer Zoes than this app speaks. Update it from the Play Store.")
    else -> EndedCopy("Disconnected from $machine", "Try connecting again.")
}

/** What the machine calls itself once it has said hello, and until then the name it was paired under. */
fun HostState.machineName(saved: String) = hello?.hostname ?: saved
