package app.zoes.chat

import app.zoes.domain.AgentName
import app.zoes.domain.modelName
import app.zoes.wire.AgentModel
import app.zoes.wire.AgentSummary
import app.zoes.wire.ProviderInfo

/** The model and effort an agent runs, and what it can switch to. */
object ModelPill {
    fun model(agent: AgentSummary): String = agent.model?.takeIf { it.isNotEmpty() }?.let(::modelName) ?: AgentName.label(agent.provider)

    fun name(model: AgentModel): String = model.name ?: modelName(model.value)

    /** The models the machine listed, else Claude Code's aliases. */
    fun offered(provider: String, listed: List<AgentModel>): List<AgentModel> =
        listed.ifEmpty { if (provider == "claude") listOf("haiku", "sonnet", "opus").map { AgentModel(it) } else emptyList() }

    /** The one of `models` the agent runs. An alias listed with the id it stands for is only that model. */
    fun running(agent: AgentSummary, models: List<AgentModel>): AgentModel? =
        models.firstOrNull { it.value == agent.model || (it.resolved != null && it.resolved == agent.model) }
            ?: models.firstOrNull { it.resolved == null && runs(agent, it.value) }

    /** Claude Code reports an alias's full id, as "claude-opus-5-5" for "opus". */
    internal fun runs(agent: AgentSummary, value: String): Boolean =
        agent.model == value || (agent.provider == "claude" && value in agent.model.orEmpty().split('-'))

    /** The submenu a model goes in: the older ones, or who serves it; null for the first list. */
    fun group(model: AgentModel): String? = if (model.older == true) "Older models" else model.upstream

    fun efforts(model: AgentModel?, info: ProviderInfo?): List<String> = model?.efforts ?: info?.efforts.orEmpty()

    fun effortLabel(effort: String): String = if (effort == "xhigh") "Extra high" else effort.replaceFirstChar { it.uppercaseChar() }
}
