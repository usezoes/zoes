package app.zoes.domain

enum class AgentName(private val full: String, private val short: String, private val effort: String = "Effort") {
    CLAUDE("Claude Code", "Claude"),
    CODEX("Codex", "Codex", "Reasoning"),
    CURSOR("Cursor CLI (Grok Build)", "Cursor"),
    GROK("Grok Build", "Grok", "Reasoning"),
    OPENCODE("OpenCode", "OpenCode", "Variant"),
    PI("Pi", "Pi", "Thinking"),
    OMP("omp", "omp", "Thinking"),
    FX("fx", "fx"),
    HERMES("Hermes Agent", "Hermes"),
    ANTIGRAVITY("Antigravity", "Antigravity"),
    COPILOT("GitHub Copilot CLI", "Copilot"),
    KIMI("Kimi Code CLI", "Kimi"),
    CLINE("Cline", "Cline"),
    VIBE("Mistral Vibe", "Vibe");

    companion object {
        private val byId = entries.associateBy { it.name.lowercase() }

        /** Its name in full, as pocketd's alerts title a session that has none; null for an agent this build doesn't know. */
        fun full(provider: String): String? = byId[provider]?.full

        fun short(provider: String): String? = byId[provider]?.short

        /** `short`, or its id with a capital for an agent this build doesn't know. */
        fun label(provider: String): String = short(provider) ?: provider.replaceFirstChar { it.uppercaseChar() }

        /** `short`, or "Agent" for an agent this build doesn't know, as the chat names it. */
        fun who(provider: String): String = short(provider) ?: "Agent"

        /** What the agent calls effort, as its menu row reads. */
        fun effort(provider: String): String = byId[provider]?.effort ?: "Effort"
    }
}
