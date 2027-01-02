package app.zoes.chat

import app.zoes.wire.ChatCaps

/** How the chat treats one provider's agent: what it can do and which commands it runs itself. `said` is what pocketd says of it, null until it does. */
data class Adapter(val provider: String, private val said: ChatCaps? = null) {
    /** What pocketd drives the agent's chat over. */
    private enum class Driver { CLAUDE, CODEX, PI, ACP, OTHER }

    private val driver = when (provider) {
        "claude" -> Driver.CLAUDE
        "codex" -> Driver.CODEX
        "pi", "omp" -> Driver.PI
        "cursor", "grok", "opencode", "fx", "hermes", "antigravity", "copilot", "kimi", "cline", "vibe", "dsh" -> Driver.ACP
        else -> Driver.OTHER
    }

    /** What pocketd said the chat can do, else its driver's own: only pocketd knows which ACP agents compact. */
    val caps: ChatCaps = said ?: ChatCaps(
        interrupt = true, compact = driver != Driver.ACP, sendWhileWorking = true, subAgents = driver != Driver.ACP && driver != Driver.CODEX,
    )

    /** Whether the composer's button may do `action` for this agent. */
    fun allows(action: Action): Boolean = when (action) {
        Action.STOP -> caps.interrupt
        Action.STEER, Action.QUEUE -> caps.sendWhileWorking
        Action.SEND -> true
        Action.STOPPING -> false
    }

    /**
     * What the chat does with command `name` given `arg`. One that opens a panel in the agent's terminal is unsupported: the
     * chat can't show it, and over Pi's RPC or ACP it would reach the model as a prompt.
     */
    fun command(name: String, arg: String): CommandKind = when {
        driver == Driver.OTHER -> CommandKind.Send
        name == "model" -> CommandKind.Local(LocalCommand.MODEL)
        name == "effort" || (name == "thinking" && driver == Driver.PI) -> CommandKind.Local(LocalCommand.EFFORT)
        name == "new" -> CommandKind.Local(LocalCommand.NEW)
        name == "compact" && compacts(arg) -> CommandKind.Local(LocalCommand.COMPACT)
        name == "add-dir" && driver == Driver.CLAUDE && arg.isEmpty() -> CommandKind.Unsupported
        name in elsewhere() -> CommandKind.Unsupported
        else -> CommandKind.Send
    }

    /** Only Claude's own `/compact` takes instructions, so with some it goes to Claude. */
    private fun compacts(arg: String) = when (driver) {
        Driver.CLAUDE -> arg.isEmpty()
        Driver.CODEX -> true
        else -> caps.compact
    }

    /** The commands the `/` menu offers before the agent's CLI lists its own. */
    val pausesGoal: Boolean get() = driver == Driver.CODEX

    val builtins: List<Slash> get() = when (driver) {
        Driver.CLAUDE -> listOf(MODEL, EFFORT, COMPACT, own("goal", "Keep working until the condition is met"))
        Driver.CODEX -> listOf(own("goal", "Set a goal to keep working toward"), COMPACT, MODEL, EFFORT, NEW)
        Driver.PI -> listOf(MODEL, own("thinking", "Set the thinking level"), COMPACT, NEW)
        Driver.ACP -> if (caps.compact) listOf(MODEL, COMPACT, NEW) else listOf(MODEL, NEW)
        Driver.OTHER -> emptyList()
    }

    private fun elsewhere(): Set<String> = when (driver) {
        Driver.CLAUDE -> CLAUDE
        Driver.CODEX -> CODEX
        else -> when (provider) {
            "pi" -> PI
            "opencode" -> OPENCODE
            "hermes" -> HERMES
            else -> emptySet()
        }
    }

    private companion object {
        fun own(name: String, description: String) = Slash(name, description, CommandKind.Send)

        val MODEL = own("model", "Set the model")
        val EFFORT = own("effort", "Set the reasoning effort")
        val COMPACT = own("compact", "Summarize the conversation to free up context")

        val NEW = own("new", "Start a new chat")

        /** Claude's commands that open a panel or end the session, by name and alias, and those iOS answers with a screen of its own. */
        val CLAUDE = setOf(
            "agents", "bug", "checkpoint", "checkup", "config", "cost", "diff", "doctor", "export", "feedback", "help", "hooks", "ide", "login",
            "logout", "memory", "permissions", "plugin", "privacy-settings", "rewind", "settings", "skills", "stats", "status", "tasks",
            "terminal-setup", "theme", "usage", "clear", "reset", "resume", "btw", "mcp",
        )

        /** Codex's commands that only its TUI runs. */
        val CODEX = setOf(
            "approvals", "permissions", "experimental", "skills", "review", "rename", "resume", "fork", "init", "plan", "collab", "agent", "diff",
            "mention", "status", "statusline", "theme", "apps", "logout", "quit", "exit", "feedback", "ps", "personality", "undo", "clear", "mcp",
        )

        /** OpenCode 1.19's TUI commands, by name and alias; its ACP server lists only skills, `init` and `review`. */
        val OPENCODE = setOf(
            "agents", "clear", "compact", "connect", "continue", "copy", "debug", "diff", "editor", "exit", "export", "fork", "help", "mcps", "mo",
            "models", "move", "org", "orgs", "q", "quit", "redo", "rename", "resume", "sessions", "skills", "slash", "status", "summarize", "switch-org",
            "themes", "thinking", "timeline", "timestamps", "toggle-thinking", "toggle-timestamps", "undo", "update", "variants", "warp", "workspaces",
        )

        /** Pi's built-in commands, which only its interactive mode handles, and `llama`, which its own extension runs only there. */
        val PI = setOf(
            "settings", "tree", "scoped-models", "export", "import", "share", "bug", "copy", "name", "session", "changelog", "hotkeys", "fork", "clone",
            "trust", "login", "logout", "resume", "reload", "quit", "llama",
        )

        /** The commands Hermes marks `cli_only`, by name and alias, but `tools`, which its ACP server answers. */
        val HERMES = setOf(
            "clear", "redraw", "history", "prompt", "compose", "handoff", "worktree", "snapshot", "snap", "export", "import", "journey", "learning",
            "memory-graph", "config", "statusbar", "sb", "battery", "timestamps", "ts", "verbose", "focus", "skin", "indicator", "wake", "toolsets",
            "skills", "pet", "hatch", "generate-pet", "cron", "reload", "browser", "plugins", "palette", "subscription", "upgrade", "platforms",
            "gateway", "copy", "paste", "image", "quit", "exit",
        )
    }
}
