package app.zoes.domain

import app.zoes.wire.Access

/** What an agent may do without asking, in words. */
object AccessPill {
    data class Choice(val value: String, val label: String, val hint: String)

    /** What a running agent can switch to; its own settings are a choice only at launch. */
    val choices = listOf(
        Choice(Access.ASK, "Ask", "Ask before commands and file changes."),
        Choice(Access.EDITS, "Edits", "Auto-approve edits, ask before other actions."),
        Choice(Access.AUTO, "Auto", "A reviewer model approves or denies actions."),
        Choice(Access.FULL, "Full", "Skip every approval."),
    )

    fun label(access: String): String = choices.firstOrNull { it.value == access }?.label ?: "Agent’s settings"

    /** Whether switching from `current` asks first: a phone is a tap away from skipping every approval. */
    fun confirms(access: String, current: String): Boolean = access == Access.FULL && current != Access.FULL
}
