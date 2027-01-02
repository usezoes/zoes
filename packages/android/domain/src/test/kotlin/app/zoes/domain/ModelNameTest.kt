package app.zoes.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class ModelNameTest {
    private fun reads(vararg names: Pair<String, String>) = names.forEach { (id, name) -> assertEquals(name, modelName(id)) }

    @Test
    fun `a model reads as its family and version, without who serves it, its date or its dashes`() = reads(
        "claude-opus-5-5" to "Opus 5.5", "claude-haiku-4-5-20251001" to "Haiku 4.5", "haiku" to "Haiku", "gpt-5.5" to "GPT 5.5",
        "openai-codex/gpt-5.4" to "GPT 5.4", "opencode/big-pickle" to "Big Pickle", "openai-codex:gpt-6-sol" to "GPT 6 Sol",
        "zai/glm-5.2-fast" to "GLM 5.2 Fast", "claude-3-5-sonnet-20241022" to "3.5 Sonnet", "deepseek/deepseek-v4-pro" to "Deepseek V4 Pro", "" to "",
    )

    @Test
    fun `a DeepSeek Harness pair reads as its model`() = reads(
        """["deepseek-official","deepseek-v4-flash"]""" to "Deepseek V4 Flash",
        """["deepseek-official", "deepseek-v4-flash"]""" to "Deepseek V4 Flash",
    )

    @Test
    fun `Claude's 1M-context mark stays as written after the name`() = reads(
        "claude-opus-4-7[1m]" to "Opus 4.7[1m]", "claude-haiku-4-5-20251001[1m]" to "Haiku 4.5[1m]", "[1m]" to "[1m]",
    )

    @Test
    fun `a Bedrock id reads without where and who serve it`() = reads(
        "amazon-bedrock/us.anthropic.claude-opus-5-5" to "Opus 5.5", "us.anthropic.claude-sonnet-4-5-20250929-v1:0" to "Sonnet 4.5 V1:0",
        "amazon-bedrock/us-gov.openai.gpt-oss-120b-1:0" to "GPT Oss 120B 1:0", "amazon-bedrock/moonshotai.kimi-k2.5" to "Kimi K2.5",
    )

    @Test
    fun `a version's dot is no vendor prefix`() = reads(
        "gpt-5.4" to "GPT 5.4", "qwen3.5-coder" to "Qwen3.5 Coder", "MiniMax-M2.5" to "MiniMax M2.5", "amazon-bedrock/deepseek.v3.2" to "Deepseek.v3.2",
        "opencode/mimo-v2.6-flash-free" to "Mimo V2.6 Flash Free", "a.b" to "A.b",
    )
}
