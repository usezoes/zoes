package app.zoes.chat

import app.zoes.wire.Goal
import java.util.Locale

/** An agent's `/goal`, as the chat's menu and its sheet say it. */
object GoalText {
    /** How it stands. None once the goal is met, stuck or otherwise over. */
    fun state(goal: Goal): String? = when (goal.status) {
        "active" -> "Active"
        "paused" -> "Paused"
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
