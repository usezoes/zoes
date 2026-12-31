package app.zoes.chat

import app.zoes.wire.AgentModel
import app.zoes.wire.AgentSummary
import app.zoes.wire.ProviderInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PillsTest {
    private fun agent(provider: String = "claude", model: String? = null, used: Int? = null, window: Int? = null) = AgentSummary(
        "a", "t", "", "/", provider, "idle", attached = true, epoch = 1, maxSeq = 0, createdAt = 0, updatedAt = 0, model = model, tokensUsed = used, contextWindow = window,
    )

    @Test
    fun `the model reads by name, or by its agent's until it says one`() {
        assertEquals("Opus 4.5", ModelPill.model(agent(model = "claude-opus-4-5")))
        assertEquals("OpenCode", ModelPill.model(agent("opencode")))
        assertEquals(listOf("Extra high", "Medium"), listOf("xhigh", "medium").map(ModelPill::effortLabel))
    }

    @Test
    fun `a claude alias is the model its full id names`() {
        assertTrue(ModelPill.runs(agent(model = "claude-opus-5-5"), "opus"))
        assertFalse(ModelPill.runs(agent(model = "claude-opus-5-5"), "sonnet"))
        assertFalse(ModelPill.runs(agent("codex", "gpt-6-sol"), "sol"))
    }

    @Test
    fun `a listed model runs by its value or the id it stands for, so an alias isn't mistaken for an older version`() {
        val listed = listOf(AgentModel("opus", "Opus 5.6", resolved = "claude-opus-5-6"), AgentModel("claude-opus-4-8", "Opus 4.8", older = true))
        assertEquals("Opus 5.6", ModelPill.running(agent(model = "claude-opus-5-6"), listed)?.name)
        assertEquals("Opus 4.8", ModelPill.running(agent(model = "claude-opus-4-8"), listed)?.name)
        assertEquals(null, ModelPill.running(agent(model = "claude-opus-4-1"), listed))
        assertEquals("opus", ModelPill.running(agent(model = "claude-opus-4-1"), ModelPill.offered("claude", emptyList()))?.value)
    }

    @Test
    fun `a listed model's own efforts are offered, none included, and the provider's for one that names none`() {
        val info = ProviderInfo("codex", available = true, efforts = listOf("low"))
        assertEquals(listOf("high", "ultra"), ModelPill.efforts(AgentModel("a", efforts = listOf("high", "ultra")), info))
        assertEquals(emptyList<String>(), ModelPill.efforts(AgentModel("b", efforts = emptyList()), info))
        assertEquals(listOf("low"), ModelPill.efforts(AgentModel("c"), info))
        assertEquals(listOf("low"), ModelPill.efforts(null, info))
    }

    @Test
    fun `the older models and each server's own go in submenus`() {
        assertEquals(listOf(null, "Older models", "deepseek"), listOf(AgentModel("opus"), AgentModel("o", older = true), AgentModel("v4", upstream = "deepseek")).map(ModelPill::group))
    }

    @Test
    fun `the context is low at 74 percent, warns from 75 and is in danger from 90`() {
        val levels = listOf(148_000, 149_998, 150_000, 179_998, 180_000, 400_000).map { ContextMeter(it, 200_000).level }
        assertEquals(listOf("LOW", "LOW", "WARN", "WARN", "DANGER", "DANGER"), levels.map { it.name })
        assertEquals(100, ContextMeter(400_000, 200_000).percent)
    }

    @Test
    fun `context is unknown without a window`() {
        assertEquals(null, ContextMeter.of(agent(used = 184_000)))
        assertEquals(null, ContextMeter.of(agent(used = 184_000, window = 0)))
        assertEquals("184,000 / 200,000 tokens", ContextMeter.of(agent(used = 184_000, window = 200_000))?.tokens)
    }
}
