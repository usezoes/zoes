package app.zoes.wire

/** Protocol versions and the optional features a hello negotiates, named `<area>.v<n>`. */
object Caps {
    const val PROTOCOL_MIN = 3
    const val PROTOCOL_MAX = 3

    const val PAIR = "pair.v1"
    const val SCOPES = "scopes.v1"
    const val HOST = "host.v1"
    const val SUMMARY_V2 = "summary.v2"
    const val LAUNCH = "launch.v1"
    const val WORKSPACE = "workspace.v1"
    const val FRONT = "front.v1"
    const val LOCALS = "locals.v1"
    const val SETTINGS = "settings.v1"
    const val ACCESS = "access.v1"
    const val MODELS = "models.v1"
    const val COMMANDS = "commands.v1"
    const val SKILLS = "skills.v1"
    const val FILES = "fs.v1"
    const val GIT = "git.v1"
    const val COMPARE = "compare.v1"
    const val GH = "gh.v1"
    /** `gh.pr` may answer `noRemote` and `failed`. */
    const val GH_STATE = "ghstate.v1"

    /** Everything this app speaks, sent in every hello. A cap it can't read the replies of stays out. */
    val phone = listOf(PAIR, SCOPES, HOST, SUMMARY_V2, LAUNCH, WORKSPACE, FRONT, LOCALS, SETTINGS, ACCESS, MODELS, COMMANDS, SKILLS, FILES, GIT, COMPARE, GH, GH_STATE)
}

object Limits {
    const val TIMELINE_PAGE = 500
    const val STATUS_PAGE = 500
    const val STATUS_PAGE_MAX = 2000
    const val FS_SEARCH = 50
}

/** The WebSocket close codes pocketd ends a socket with. */
object CloseCode {
    const val UNPAIRED = 4401
    const val VERSION_MISMATCH = 4426
}
