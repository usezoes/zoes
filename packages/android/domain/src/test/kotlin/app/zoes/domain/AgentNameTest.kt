package app.zoes.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

private val ids = listOf(
    "claude", "codex", "cursor", "grok", "opencode", "pi", "omp", "fx", "hermes", "antigravity", "copilot", "kimi", "cline", "vibe", "gemini",
)

class AgentNameTest {
    @Test
    fun `in the chat each agent goes by its short name, one this build doesn't know by Agent`() {
        assertEquals(
            listOf(
                "Claude", "Codex", "Cursor", "Grok", "OpenCode", "Pi", "omp", "fx", "Hermes", "Antigravity", "Copilot", "Kimi", "Cline",
                "Vibe", "Agent",
            ),
            ids.map(AgentName::who),
        )
    }

    @Test
    fun `an agent this build doesn't know goes by its id with a capital, the rest of it as written`() {
        assertEquals(listOf("Hermes", "omp", "Gemini", "OpenHands", ""), listOf("hermes", "omp", "gemini", "openHands", "").map(AgentName::label))
        assertNull(AgentName.short("gemini"))
        assertNull(AgentName.full("gemini"))
    }
}
