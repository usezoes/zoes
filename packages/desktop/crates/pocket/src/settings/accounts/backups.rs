use crate::accounts::Host;
use crate::settings::dropdown::{self, Choice, Row};
use crate::settings::models::{effort_options, shown_model};
use crate::settings::side::MachineSide;
use crate::settings::{AccountsAct, Settings, SettingsEvent, action, focus_ring, row};
use daemon::Backup;
use gpui_kit::*;
use i18n::{t, tf};
use serde_json::{Value, json};
use std::hash::Hash;
use theme::*;

/// The agents that tell pocketd a turn ended at a usage limit.
const LIMITED: [&str; 2] = ["claude", "codex"];
const MOST: usize = 8;
pub(crate) const MENU: &str = "accounts-backup";

/// The list a menu edits, and the backup in it whose effort it picks; `None` adds one.
#[derive(Clone, PartialEq, Hash)]
pub(crate) struct Slot {
    pub(crate) host: Host,
    pub(crate) agent: &'static str,
    pub(crate) effort_of: Option<usize>,
}

fn op(agent: &str, list: &[Backup]) -> Value {
    json!({"op": "accounts.backups", "key": agent, "backups": {agent: list}})
}

/// A menu's value for `model` of `agent`, and back; no agent's id holds a line break.
fn pick_value(agent: &str, model: &str) -> String {
    format!("{agent}\n{model}")
}

fn picked(value: &str) -> Option<Backup> {
    let (provider, model) = value.split_once('\n')?;
    Some(Backup { provider: provider.into(), model: model.into(), effort: String::new() })
}

/// The models still to add, under each agent that offers some. An agent's own default isn't one: pocketd needs a name.
fn choices(offered: &[(&str, String, &[agents::ListedModel])], list: &[Backup]) -> Vec<Row> {
    offered
        .iter()
        .flat_map(|(agent, name, models)| {
            let left: Vec<Row> = models
                .iter()
                .filter(|m| !m.value.is_empty() && !list.iter().any(|b| b.provider == *agent && b.model == m.value))
                .map(|m| Row::Pick(Choice { value: pick_value(agent, &m.value), label: m.name.clone() }))
                .collect();
            (!left.is_empty()).then(|| Row::Heading(name.clone())).into_iter().chain(left)
        })
        .collect()
}

impl Settings {
    /// Each limited agent's backup models on `m`, once it is signed in there.
    pub(super) fn backup_rows(&self, m: &MachineSide, named: bool, cx: &mut Context<Self>) -> Vec<Div> {
        let Some(lists) = m.backups.as_ref().filter(|_| m.auto_switch == Some(true)) else { return Vec::new() };
        let mut rows = Vec::new();
        for agent in LIMITED.into_iter().filter(|p| m.list.iter().any(|a| a.provider == *p && a.signed_in)) {
            let list = lists.get(agent).cloned().unwrap_or_default();
            let slot = Slot { host: m.host.clone(), agent, effort_of: None };
            let title = self.policy_title(m, named, tf("Backup models for {}", &[&self.agent_name(agent)]));
            let hint = t("Tried in order when every account is at its limit. The session returns to its own model after the reset.");
            let add = (list.len() < MOST).then(|| self.add_backup(slot.clone(), &list, cx));
            rows.push(row(title, Some(hint), div().children(add)).min_h(px(57.5)));
            for i in 0..list.len() {
                rows.push(self.backup_row(&slot, &list, i, cx));
            }
        }
        rows
    }

    fn add_backup(&self, slot: Slot, list: &[Backup], cx: &mut Context<Self>) -> Div {
        let button = action(slot_id("add", &slot, 0), t("Add model")).gap(px(6.)).child(icon("chevron-down", 12., TEXT_3));
        let rows = || {
            let offered: Vec<_> = self.store.agents.offered(&self.live).into_iter().map(|p| (p, self.agent_name(p), self.offered_models(p))).collect();
            choices(&offered, list)
        };
        let (host, agent, list) = (slot.host.clone(), slot.agent, list.to_vec());
        let from = (self.side.models.revision, list.clone());
        self.backup_menu(slot, button, from, rows, "", cx, move |value, cx| {
            let Some(added) = picked(&value) else { return };
            let list: Vec<Backup> = list.iter().cloned().chain([added]).collect();
            cx.emit(SettingsEvent::Accounts(AccountsAct::Op { host: host.clone(), msg: op(agent, &list) }));
        })
    }

    #[expect(clippy::too_many_arguments, reason = "a view helper takes each part it draws")]
    fn backup_menu(
        &self,
        slot: Slot,
        button: Stateful<Div>,
        from: impl Hash,
        rows: impl FnOnce() -> Vec<Row>,
        chosen: &str,
        cx: &mut Context<Self>,
        pick: impl Fn(String, &mut Context<Self>) + 'static,
    ) -> Div {
        let open = self.menu == Some(MENU) && self.accounts_view.backup.as_ref() == Some(&slot);
        let opens = slot.clone();
        let trigger =
            dropdown::trigger_with(focus_ring(button), open, move |this| (this.menu, this.accounts_view.backup) = (Some(MENU), Some(opens.clone())), cx);
        if !open {
            return div().relative().child(trigger);
        }
        dropdown::opened(MENU, trigger, (slot, from), rows, chosen, self, move |_, value, cx| pick(value, cx), cx)
    }

    fn backup_row(&self, slot: &Slot, list: &[Backup], i: usize, cx: &mut Context<Self>) -> Div {
        let b = &list[i];
        let agent = self.agent_name(&b.provider);
        let title = div()
            .flex()
            .items_center()
            .gap(px(8.))
            .child(div().w(px(16.)).flex_none().text_color(TEXT_4).child((i + 1).to_string()))
            .child(div().text_color(TEXT_3).child(agent.clone()))
            .child(shown_model(&b.model, self.offered_models(&b.provider)));
        let hint = (b.provider != slot.agent).then(|| tf("Sends the conversation to {}", &[&agent]));
        let change = |change: fn(&mut Vec<Backup>, usize)| {
            let (host, agent, mut list) = (slot.host.clone(), slot.agent, list.to_vec());
            change(&mut list, i);
            cx.listener(move |_, _: &ClickEvent, _, cx| {
                cx.emit(SettingsEvent::Accounts(AccountsAct::Op { host: host.clone(), msg: op(agent, &list) }));
            })
        };
        let up = (i > 0).then(|| {
            ui::icon_button_sized(slot_id("up", slot, i), "arrow-up", 24., TEXT_3).tooltip(tooltip("Move up")).on_click(change(|list, i| list.swap(i - 1, i)))
        });
        let remove =
            ui::icon_button_sized(slot_id("remove", slot, i), "x", 24., TEXT_3).tooltip(tooltip("Remove")).on_click(change(|list, i| _ = list.remove(i)));
        let effort = self.backup_effort(slot, list, i, cx);
        row(title, hint.as_deref(), div().flex().items_center().gap(px(4.)).children(effort).children(up).child(remove))
    }

    fn backup_effort(&self, slot: &Slot, list: &[Backup], i: usize, cx: &mut Context<Self>) -> Option<Div> {
        let b = &list[i];
        let efforts = self.launch_efforts(&b.provider, &b.model);
        if efforts.is_empty() {
            return None;
        }
        let options = effort_options(&efforts, "Default effort");
        let shown = options.iter().find(|(value, _)| *value == b.effort).map_or_else(|| b.effort.clone(), |(_, label)| label.clone());
        let slot = Slot { effort_of: Some(i), ..slot.clone() };
        let button = action(slot_id("effort", &slot, i), shown).gap(px(6.)).child(icon("chevron-down", 12., TEXT_3));
        let (host, agent, all) = (slot.host.clone(), slot.agent, list.to_vec());
        Some(self.backup_menu(
            slot,
            button,
            (self.side.models.revision, b.clone()),
            || dropdown::picks(options),
            &b.effort,
            cx,
            move |effort, cx| {
                let mut list = all.clone();
                list[i].effort = effort;
                cx.emit(SettingsEvent::Accounts(AccountsAct::Op { host: host.clone(), msg: op(agent, &list) }));
            },
        ))
    }
}

fn slot_id(part: &str, slot: &Slot, i: usize) -> SharedString {
    format!("backup-{part}-{}-{}-{i}", slot.host.as_deref().unwrap_or_default(), slot.agent).into()
}

fn tooltip(label: &'static str) -> impl Fn(&mut Window, &mut App) -> AnyView {
    move |window, cx| gpui_kit::component::tooltip::Tooltip::new(t(label)).build(window, cx)
}

#[cfg(test)]
mod tests {
    use super::{Choice, Row, choices, op, pick_value, picked};
    use agents::ListedModel;
    use daemon::Backup;
    use serde_json::json;

    fn backup(provider: &str, model: &str) -> Backup {
        Backup { provider: provider.into(), model: model.into(), effort: String::new() }
    }

    fn model(value: &str) -> ListedModel {
        ListedModel { value: value.into(), name: value.to_uppercase(), ..ListedModel::default() }
    }

    #[test]
    fn the_add_menu_leaves_out_what_is_listed_and_the_agents_left_with_none() {
        let (claude, codex) = ([model(""), model("opus"), model("sonnet")], [model("gpt-5")]);
        let offered = [("claude", "Claude Code".to_string(), &claude[..]), ("codex", "Codex".to_string(), &codex[..])];
        let rows = choices(&offered, &[backup("claude", "opus"), backup("codex", "gpt-5")]);
        assert_eq!(rows, [Row::Heading("Claude Code".into()), Row::Pick(Choice { value: "claude\nsonnet".into(), label: "SONNET".into() })]);
    }

    #[test]
    fn a_picked_model_reads_back_with_its_agent() {
        assert_eq!(picked(&pick_value("codex", "gpt-5")), Some(backup("codex", "gpt-5")));
        assert_eq!(picked("opus"), None);
    }

    #[test]
    fn a_change_sends_the_whole_list_and_leaves_out_an_unset_effort() {
        let list = [backup("codex", "gpt-5"), Backup { effort: "low".into(), ..backup("claude", "sonnet") }];
        assert_eq!(
            op("claude", &list),
            json!({"op": "accounts.backups", "key": "claude", "backups": {"claude": [{"provider": "codex", "model": "gpt-5"}, {"provider": "claude", "model": "sonnet", "effort": "low"}]}})
        );
    }
}
