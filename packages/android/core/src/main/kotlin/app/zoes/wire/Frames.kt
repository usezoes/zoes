package app.zoes.wire

import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Outside `ServerMessage`, whose payloads would otherwise be initialized while it still is. */
private val payloads: Map<String, DeserializationStrategy<ServerMessage>> = mapOf(
    "hello.ok" to HelloOk.serializer(),
    "pair.ok" to PairOk.serializer(),
    "agent.list" to AgentList.serializer(),
    "agent.update" to AgentUpdate.serializer(),
    "agent.stream" to AgentStream.serializer(),
    "agent.timeline" to AgentTimeline.serializer(),
    "permission.request" to PermissionAsk.serializer(),
    "permission.resolved" to PermissionResolved.serializer(),
    "agent.creating" to AgentCreating.serializer(),
    "agent.progress" to LaunchProgress.serializer(),
    "worktree.progress" to LaunchProgress.serializer(),
    "worktree.created" to WorktreeCreated.serializer(),
    "branch.list" to BranchList.serializer(),
    "agent.created" to AgentCreated.serializer(),
    "agent.providers" to AgentProviders.serializer(),
    "agent.commands" to AgentCommands.serializer(),
    "skills.list" to SkillsList.serializer(),
    "agent.models" to AgentModels.serializer(),
    "fs.search" to FilesFound.serializer(),
    "fs.list" to FsList.serializer(),
    "fs.read" to FsRead.serializer(),
    "gh.status" to GhStatus.serializer(),
    "gh.pr" to GhPr.serializer(),
    "gh.prs" to GhPrs.serializer(),
    "gh.pr.created" to GhPrCreated.serializer(),
    "gh.changed" to GhChanged.serializer(),
    "attach.done" to AttachDone.serializer(),
    "project.list" to ProjectList.serializer(),
    "local.list" to LocalList.serializer(),
    "git.status" to GitStatus.serializer(),
    "git.changed" to GitChanged.serializer(),
    "git.diff" to GitDiff.serializer(),
    "git.log" to GitLog.serializer(),
    "git.commit" to CommitDetail.serializer(),
    "git.committed" to GitCommitted.serializer(),
    "git.compare" to GitCompare.serializer(),
    "host.changed" to HostChanged.serializer(),
    "error" to ServerError.serializer(),
)

/** One text frame from pocketd: a message and, for a reply, the id of the request it answers. */
data class ServerFrame(val id: String?, val message: ServerMessage) {
    companion object {
        /** @throws kotlinx.serialization.SerializationException or IllegalArgumentException for a frame a known type can't hold. */
        fun decode(text: String): ServerFrame {
            val o = WireJson.parseToJsonElement(text).jsonObject
            val id = (o["id"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            val type = o.getValue("type").jsonPrimitive.content
            if (type == "ack") return ServerFrame(id, ServerMessage.Ack)
            val payload = payloads[type] ?: return ServerFrame(id, ServerMessage.Unknown(type))
            return ServerFrame(id, WireJson.decodeFromJsonElement(payload, o))
        }
    }
}

/** One text frame to pocketd. Every request has an id; its reply echoes it. */
data class ClientFrame(val id: String, val message: ClientMessage) {
    fun encoded(): String {
        val payload = WireJson.encodeToJsonElement(ClientMessage.serializer(), message).jsonObject
        val frame = buildMap {
            put("type", payload.getValue("type"))
            put("id", JsonPrimitive(id))
            putAll(payload)
        }
        return JsonObject(frame).toString()
    }
}
