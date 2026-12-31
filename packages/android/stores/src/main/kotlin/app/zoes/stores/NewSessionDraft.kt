package app.zoes.stores

import app.zoes.chat.ModelPill
import app.zoes.chat.prompt
import app.zoes.domain.WorktreeName
import app.zoes.wire.Access
import app.zoes.wire.AgentModel
import app.zoes.wire.Checkout
import app.zoes.wire.ClientMessage
import app.zoes.wire.LaunchSpec
import app.zoes.wire.NewWorktree
import app.zoes.wire.Project
import app.zoes.wire.ProviderInfo
import kotlinx.serialization.Serializable

/** What starting a session takes, in order: a Local to make, a worktree to make, then the agent in it. */
data class LaunchPlan(val spec: LaunchSpec, val local: ClientMessage.CreateLocal? = null, val worktree: ClientMessage.CreateWorktree? = null) {
    /** The machine would refuse the prompt, but only after making the worktree. */
    val tooLong: Boolean get() = spec.prompt.orEmpty().encodeToByteArray().size > MAX_PROMPT
}

/** The most bytes of prompt pocketd takes. */
private const val MAX_PROMPT = 64 * 1024

/** The new session screen's choices. */
@Serializable
data class NewSessionDraft(
    val project: String,
    val place: Place = Place.Worktree,
    val source: Source = Source.New,
    /** The branch a new one starts from; null leaves it to the machine. */
    val base: String? = null,
    /** The worktree's name as typed; empty takes a free one that the machine renames after the prompt. */
    val name: String = "",
    val seed: Int = 0,
    val provider: String = "claude",
    val model: String? = null,
    val effort: String? = null,
    /** The model's own settings, by the agent's id for each. */
    val options: Map<String, String> = emptyMap(),
    val access: String = Access.AUTO,
    val plan: Boolean = false,
    /** Run without its terminal UI, driven only from the chat. */
    val chat: Boolean = true,
) {
    /** Where the session runs: a new worktree or Local, or one that is there. */
    @Serializable
    sealed interface Place {
        @Serializable
        data object Worktree : Place

        @Serializable
        data object Local : Place

        @Serializable
        data class Tree(val path: String) : Place

        @Serializable
        data class InLocal(val id: String) : Place
    }

    /** Where a new worktree's branch comes from. */
    @Serializable
    sealed interface Source {
        @Serializable
        data object New : Source

        @Serializable
        data class Branch(val name: String) : Source

        /** A pull request, as typed. */
        @Serializable
        data class PullRequest(val typed: String) : Source
    }

    fun worktreeName(taken: Set<String>): String = name.trim().ifEmpty { WorktreeName.freeName(seed, taken) }

    /** Why the draft can't start yet, if it can't. */
    fun problem(taken: Set<String>): String? = when {
        project.isEmpty() -> "Pick a project"
        place != Place.Worktree -> null
        source is Source.Branch -> if (source.name.isEmpty()) "Pick a branch" else null
        source is Source.PullRequest -> if (WorktreeName.parsePR(source.typed) == null) "Type a pull request number or link" else null
        else -> WorktreeName.problem(worktreeName(taken), taken)
    }

    /** Full for an agent that never asks before a tool, whatever was picked. */
    fun access(neverAsks: Boolean): String = if (neverAsks) Access.FULL else access

    /** Whether Start asks first, as picking Full does: the agent takes Full without it having been picked. */
    fun confirmsStart(neverAsks: Boolean): Boolean = neverAsks && access != Access.FULL

    /**
     * The plan that starts this draft. A phone can't name a base, branch or pull request in `agent.create`, so a worktree
     * from one is made first and the agent started in it. `localId` and `localName` name a new Local; `images` are where the
     * attached ones landed.
     */
    fun plan(prompt: String, taken: Set<String>, localId: String, localName: String, neverAsks: Boolean, images: List<String> = emptyList()): LaunchPlan {
        val text = prompt(prompt, images)
        val spec = LaunchSpec(
            project = project, checkout = Checkout(worktree = project), provider = provider, access = access(neverAsks), plan = plan,
            prompt = text.ifEmpty { null }, chat = true.takeIf { chat }, model = model, effort = effort, options = options.takeIf { chat && it.isNotEmpty() },
        )
        return when {
            place is Place.Tree -> LaunchPlan(spec.copy(checkout = Checkout(worktree = place.path)))
            place is Place.InLocal -> LaunchPlan(spec.copy(checkout = Checkout(local = place.id)))
            place == Place.Local -> LaunchPlan(spec.copy(checkout = Checkout(local = localId)), local = ClientMessage.CreateLocal(localId, project, localName))
            source == Source.New && base == null -> {
                val autoName = name.isBlank() && text.isNotEmpty()
                LaunchPlan(spec.copy(checkout = Checkout(new = NewWorktree(worktreeName(taken), autoName = true.takeIf { autoName }))))
            }
            else -> LaunchPlan(spec, worktree = create(taken))
        }
    }

    private fun create(taken: Set<String>): ClientMessage.CreateWorktree {
        val create = ClientMessage.CreateWorktree(requestId = "", project = project, name = "")
        return when (source) {
            Source.New -> create.copy(name = worktreeName(taken), base = base)
            is Source.Branch -> create.copy(branch = WorktreeName.withoutRemote(source.name))
            is Source.PullRequest -> create.copy(pr = WorktreeName.parsePR(source.typed))
        }
    }

    /** Another project, or none yet: the last one's checkout, base, branch or pull request and name don't carry over. */
    fun picking(project: String): NewSessionDraft = if (project == this.project) this else fresh(project)

    /** Another agent drops the model and effort picked for the last one; access holds for any. */
    fun pickingAgent(provider: String): NewSessionDraft =
        if (provider == this.provider) this else copy(provider = provider, model = null, effort = null, options = emptyMap())

    /** Another machine: only a project of the same name carries over, as its paths and branches are its own. */
    fun moved(from: String?, to: List<Project>): NewSessionDraft =
        fresh((to.firstOrNull { it.name == from } ?: to.firstOrNull())?.path.orEmpty())

    private fun fresh(project: String) =
        copy(project = project, place = if (place == Place.Local) place else Place.Worktree, source = Source.New, base = null, name = "")

    /** Set up again after a failed launch: it goes on in the worktree or Local that one made. */
    fun resumed(after: Launch): NewSessionDraft = when {
        after.madeTree != null -> copy(place = Place.Tree(after.madeTree))
        after.madeLocal -> copy(place = Place.InLocal(after.plan.spec.checkout.local.orEmpty()))
        else -> this
    }

    /** Drops a model the machine doesn't list, once it listed any, then the effort and settings the one left doesn't take. */
    fun supported(info: ProviderInfo?, listed: List<AgentModel>): NewSessionDraft {
        val kept = model?.takeIf { listed.isEmpty() || listed.any { m -> m.value == it } }
        val picked = listed.firstOrNull { it.value == kept }
        return copy(
            model = kept,
            effort = effort?.takeIf { it in ModelPill.efforts(picked, info) },
            options = options.filter { (id, value) -> picked?.settings.orEmpty().any { it.id == id && it.choices.any { choice -> choice.value == value } } },
        )
    }
}
