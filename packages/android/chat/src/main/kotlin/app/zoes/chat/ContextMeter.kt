package app.zoes.chat

import app.zoes.wire.AgentSummary
import java.util.Locale

/** How full an agent's context window is. */
data class ContextMeter(val used: Int, val window: Int) {
    enum class Level { LOW, WARN, DANGER }

    val percent: Int get() = (used * 100L / window).toInt().coerceAtMost(100)

    /** Judged on the whole percent, so 74.99% is still low. */
    val level: Level get() = when {
        percent >= 90 -> Level.DANGER
        percent >= 75 -> Level.WARN
        else -> Level.LOW
    }

    /** "184,000 / 200,000 tokens". */
    val tokens: String get() = String.format(Locale.US, "%,d / %,d tokens", used, window)

    companion object {
        /** Null until the window is known. */
        fun of(agent: AgentSummary): ContextMeter? = agent.contextWindow?.takeIf { it > 0 }?.let { ContextMeter(agent.tokensUsed ?: 0, it) }
    }
}
