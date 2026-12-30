package app.zoes.wire

import kotlinx.serialization.Serializable

/** A slash command an agent's CLI lists. `scope` is project, machine or plugin and `path` its file, for one read off disk. */
@Serializable
data class Command(
    val name: String,
    val description: String? = null,
    val argumentHint: String? = null,
    val scope: String? = null,
    val path: String? = null,
)

@Serializable
data class AgentCommands(val agentId: String, val commands: List<Command>) : ServerMessage

/** The slash commands a provider offers in a project before any agent runs there. */
@Serializable
data class SkillsList(val provider: String, val project: String, val account: String? = null, val commands: List<Command>) : ServerMessage

/** One of a model's own settings, as Fast. */
@Serializable
data class ModelSetting(val id: String, val name: String, val default: String? = null, val choices: List<Choice>) {
    @Serializable
    data class Choice(val value: String, val name: String)

    /** The choice `options` picks, else the model's default. */
    fun picked(options: Map<String, String>?): Choice? = (options?.get(id) ?: default).let { value -> choices.firstOrNull { it.value == value } }
}

@Serializable
data class AgentModel(
    val value: String,
    val name: String? = null,
    /** The full id an alias stands for. */
    val resolved: String? = null,
    val older: Boolean? = null,
    /** Who serves it, when the agent takes models from several. */
    val upstream: String? = null,
    /** Null when it takes its provider's; empty when it has none. */
    val efforts: List<String>? = null,
    val defaultEffort: String? = null,
    val settings: List<ModelSetting>? = null,
)

@Serializable
data class AgentModels(val provider: String, val models: List<AgentModel>) : ServerMessage

/** `fs.search`: the paths that match, relative to the tree, best first. */
@Serializable
data class FilesFound(val paths: List<String>) : ServerMessage

/** `attach.done`: the whole file is on the machine, at `path`. */
@Serializable
data class AttachDone(val uploadId: String, val path: String) : ServerMessage
