package app.zoes.domain

/** The four pages a first run walks through. Non-breaking spaces keep the last words together, so a title wraps in balanced lines. */
enum class OnboardingSlide(val title: String, val detail: String) {
    AGENTS("Every agent on your machine,\u00A0in\u00A0your\u00A0pocket.", "Watch and drive Claude Code, Codex and your other coding agents."),
    NEEDS_YOU("Know when a session\u00A0needs\u00A0you", "Permission asks, questions, failures and finished turns come to you."),
    ANSWER("Answer from anywhere", "Approve, reply, send prompts, review changes and start new sessions."),
    PRIVATE_LINK("Private link to your machine", "Zoes connects to your machine over Tailscale."),
}

data class OnboardingPager(val slide: OnboardingSlide = OnboardingSlide.AGENTS) {
    val isLast get() = slide == OnboardingSlide.entries.last()
    val primaryTitle get() = if (isLast) "Pair with your machine" else "Continue"

    fun go(to: OnboardingSlide) = copy(slide = to)

    fun advance() = if (isLast) this else go(OnboardingSlide.entries[slide.ordinal + 1])

    fun skip() = go(OnboardingSlide.PRIVATE_LINK)

    fun back() = if (slide.ordinal == 0) this else go(OnboardingSlide.entries[slide.ordinal - 1])

    /** A drag of `dx` dp let go. */
    fun settle(dx: Float) = when {
        dx < -TURN -> advance()
        dx > TURN -> back()
        else -> this
    }

    companion object {
        private const val TURN = 50f
    }
}
