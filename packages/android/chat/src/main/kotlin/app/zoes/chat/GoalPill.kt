package app.zoes.chat

import app.zoes.wire.Goal
import java.util.Locale

object GoalPill {
    /** None once the goal is met, stuck or otherwise over. */
    fun label(goal: Goal): String? = when (goal.status) {
        "active" -> "Goal active"
        "paused" -> "Goal paused"
        else -> null
    }

    /** The tokens the goal used, against its budget when it has one. */
    fun spent(goal: Goal): String? {
        val used = goal.tokensUsed ?: 0
        val budget = goal.tokenBudget ?: 0
        return when {
            budget > 0 -> String.format(Locale.US, "%,d / %,d tokens", used, budget)
            used > 0 -> String.format(Locale.US, "%,d tokens", used)
            else -> null
        }
    }
}
