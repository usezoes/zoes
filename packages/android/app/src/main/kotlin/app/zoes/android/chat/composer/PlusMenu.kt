package app.zoes.android.chat.composer

import androidx.annotation.DrawableRes
import app.zoes.android.R
import app.zoes.android.design.MenuItem
import app.zoes.android.design.MenuSection
import app.zoes.chat.ModelPill
import app.zoes.domain.AccessPill
import app.zoes.domain.AgentName
import app.zoes.stores.ComposerState
import app.zoes.wire.Access
import app.zoes.wire.AgentModel
import app.zoes.wire.AgentSummary
import app.zoes.wire.Caps
import app.zoes.wire.HelloOk

class PlusActions(
    val photos: () -> Unit,
    val files: () -> Unit,
    val model: (String) -> Unit,
    val effort: () -> Unit,
    val option: (id: String, value: String) -> Unit,
    val access: (String) -> Unit,
)

fun plusMenu(agent: AgentSummary, composer: ComposerState, hello: HelloOk?, on: PlusActions): List<MenuSection> {
    val editable = hello?.has(Caps.SETTINGS) ?: false
    val models = ModelPill.offered(agent.provider, composer.models)
    val running = ModelPill.running(agent, models)
    val efforts = ModelPill.efforts(running, composer.info)
    val effort = agent.effort?.takeIf { it.isNotEmpty() } ?: running?.defaultEffort
    val attach = listOf(
        MenuItem("Photo Library", R.drawable.ic_image, onClick = on.photos),
        MenuItem("Choose File", R.drawable.ic_file, onClick = on.files),
    )
    val settings = buildList {
        val name = running?.name ?: ModelPill.model(agent)
        add(MenuItem(name, R.drawable.ic_cpu, enabled = editable && models.isNotEmpty(), submenu = modelChoices(models, running, on.model)))
        if (effort != null || efforts.isNotEmpty()) {
            val value = effort?.let(ModelPill::effortLabel) ?: "Default"
            add(MenuItem("${AgentName.effort(agent.provider)} · $value", R.drawable.ic_gauge, enabled = editable && efforts.isNotEmpty(), onClick = on.effort))
        }
        if (agent.chatOnly == true) running?.settings.orEmpty().forEach { setting ->
            val picked = setting.picked(agent.options)
            val choices = setting.choices.map { MenuItem(it.name, checked = it == picked, onClick = { on.option(setting.id, it.value) }) }
            add(MenuItem("${setting.name} · ${picked?.name ?: "Default"}", R.drawable.ic_sliders, enabled = editable, submenu = listOf(MenuSection(choices))))
        }
        agent.access?.takeIf { it.isNotEmpty() }?.let { access ->
            // pocketd switches the access of an agent only the chat drives, and one without approvals has nothing but Full.
            val sets = agent.chatOnly == true && hello?.has(Caps.ACCESS) == true && composer.info?.neverAsks != true
            val choices = AccessPill.choices.map { MenuItem(it.label, accessIcon(it.value), hint = it.hint, checked = it.value == access, onClick = { on.access(it.value) }) }
            add(MenuItem("Access · ${AccessPill.label(access)}", accessIcon(access), enabled = sets, submenu = listOf(MenuSection(choices))))
        }
    }
    return listOf(MenuSection(if (hello?.has(Caps.FILES) == true) attach else emptyList()), MenuSection(settings))
}

/** The current models, then the older ones and each server's own under their names. */
private fun modelChoices(models: List<AgentModel>, running: AgentModel?, pick: (String) -> Unit): List<MenuSection> =
    models.groupBy(ModelPill::group).entries.sortedBy { it.key != null }.map { (group, list) ->
        MenuSection(list.map { MenuItem(ModelPill.name(it), checked = it == running, onClick = { pick(it.value) }) }, title = group)
    }

@DrawableRes
fun accessIcon(access: String): Int = when (access) {
    Access.ASK -> R.drawable.ic_hand
    Access.EDITS -> R.drawable.ic_shield_check
    Access.AUTO -> R.drawable.ic_eye
    Access.FULL -> R.drawable.ic_shield_bolt
    else -> R.drawable.ic_settings
}
