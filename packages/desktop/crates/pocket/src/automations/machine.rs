use super::{Automations, AutomationsEvent, Menu};
use crate::modals::new_session::machine::Machine;
use crate::spaces::Reach;
use daemon::Account;
use gpui_kit::component::tooltip::Tooltip;
use gpui_kit::*;
use project::start::checkout;
use theme::*;

#[derive(Clone, Copy, PartialEq, Debug)]
pub(crate) enum Blocked {
    Offline,
    Connecting,
    Outdated,
    Elsewhere,
}

impl Blocked {
    /// `runs` is whether the machine's pocketd runs automations, none until it has said hello.
    pub(crate) fn of(reach: Reach, runs: Option<bool>, has_project: bool) -> Option<Self> {
        match (reach, runs) {
            (Reach::Offline, _) => Some(Self::Offline),
            (Reach::Connecting, _) | (Reach::Online, None) => Some(Self::Connecting),
            (Reach::Online, Some(false)) => Some(Self::Outdated),
            (Reach::Online, Some(true)) => (!has_project).then_some(Self::Elsewhere),
        }
    }

    fn note(self) -> &'static str {
        match self {
            Self::Offline => "Offline",
            Self::Connecting => "Connecting…",
            Self::Outdated => "Needs an update",
            Self::Elsewhere => "Project not there",
        }
    }

    pub(super) fn line(self, name: &str) -> String {
        match self {
            Self::Offline => format!("{name} is offline"),
            Self::Connecting => format!("Connecting to {name}…"),
            Self::Outdated => format!("Update Zoes on {name}"),
            Self::Elsewhere => format!("{name} doesn't have this project"),
        }
    }
}

pub(crate) struct Choice {
    pub(crate) machine: Machine,
    pub(crate) blocked: Option<Blocked>,
}

/// The checkout a project picked in place of `current`'s runs in: the one on the same machine, else the first on a
/// machine that `runs` automations, else its first.
pub(crate) fn folder_for<'a>(checkouts: &'a [String], current: &str, runs: impl Fn(Option<&str>) -> bool) -> Option<&'a str> {
    let all = || checkouts.iter().map(String::as_str);
    all()
        .find(|c| *c == current)
        .or_else(|| checkout(checkouts, hosts::split(current).0))
        .or_else(|| all().find(|c| runs(hosts::split(c).0)))
        .or_else(|| all().next())
}

/// The checkout on `machine` ("" for this Mac) of the project `current` is one of: `current` itself when it is there.
pub(crate) fn folder_on<'a>(checkouts: &'a [String], current: &'a str, machine: &str) -> Option<&'a str> {
    let host = Some(machine).filter(|m| !m.is_empty());
    if hosts::split(current).0 == host { Some(current) } else { checkout(checkouts, host) }
}

/// Whether agent `provider` can't start on a machine with `accounts` for want of a login, as the New session page has it; false until its accounts are read.
pub(crate) fn signed_out(provider: &str, accounts: Option<&[Account]>) -> bool {
    agents::providers::known(provider).waits_for_sign_in && accounts.is_some_and(|list| !list.iter().any(|a| a.provider == provider && a.signed_in))
}

impl Automations {
    /// A saved automation stays on its machine: its history and webhook are kept there.
    pub(super) fn machine_chip(&self, editing: bool, cx: &mut Context<Self>) -> Option<Div> {
        let m = &self.side.machine.as_ref()?.machine;
        let open = self.menu == Some(Menu::Machine);
        let chip = ui::menu_chip("editor-machine", open).child(m.lead(14.)).child(div().font_weight(FontWeight::MEDIUM).child(m.name.clone()));
        if editing {
            let tip = "A saved automation stays on its machine";
            return Some(div().child(chip.cursor_default().tooltip(move |window, cx| Tooltip::new(tip).build(window, cx))));
        }
        let rows: Vec<_> = self
            .side
            .machines
            .iter()
            .enumerate()
            .map(|(i, c)| {
                let (id, chosen) = (c.machine.id.clone(), c.machine.id == m.id);
                let row = ("editor-machine-row", i);
                match c.blocked {
                    None => ui::menu_pick(row, c.machine.lead(14.), &c.machine.name, chosen)
                        .on_click(cx.listener(move |_, _: &ClickEvent, _, cx| cx.emit(AutomationsEvent::PickMachine(id.clone())))),
                    Some(why) => ui::menu_pick_inert(row, c.machine.lead(14.), &c.machine.name, chosen)
                        .opacity(0.5)
                        .child(div().flex_none().text_size(px(12.)).text_color(TEXT_3).child(why.note())),
                }
            })
            .collect();
        let menu = open.then(|| {
            let popup = self.popup("editor-machine-menu", 300., cx).gap(px(2.)).child(ui::menu_label("Run on")).children(rows);
            ui::dropdown(36., ui::menu_in("editor-machine-in", popup))
        });
        let chip = chip.child(icon("chevron-down", 12., TEXT_4));
        Some(div().relative().child(self.menu_toggle(chip, Menu::Machine, open, cx)).children(menu))
    }
}

#[cfg(test)]
mod tests {
    use super::{Blocked, folder_for, folder_on, signed_out};
    use crate::spaces::Reach;
    use daemon::Account;

    fn checkouts() -> Vec<String> {
        ["/me/app", "/me/app-2", "//box/app", "//vps/app"].map(String::from).to_vec()
    }

    #[test]
    fn a_machine_runs_automations_only_while_online_up_to_date_and_holding_the_project() {
        assert_eq!(Blocked::of(Reach::Online, Some(true), true), None);
        assert_eq!(Blocked::of(Reach::Online, Some(true), false), Some(Blocked::Elsewhere));
        assert_eq!(Blocked::of(Reach::Online, Some(false), true), Some(Blocked::Outdated));
        assert_eq!(Blocked::of(Reach::Online, None, true), Some(Blocked::Connecting), "it hasn't said what it does yet");
        assert_eq!(Blocked::of(Reach::Connecting, Some(true), true), Some(Blocked::Connecting));
        assert_eq!(Blocked::of(Reach::Offline, Some(true), true), Some(Blocked::Offline));
    }

    #[test]
    fn an_agent_needs_a_login_on_the_machine_it_runs_on() {
        let on = |provider: &str, signed_in| Account { provider: provider.into(), signed_in, ..Default::default() };
        assert!(signed_out("claude", Some(&[on("claude", false), on("codex", true)])));
        assert!(!signed_out("codex", Some(&[on("claude", false), on("codex", true)])));
        assert!(!signed_out("claude", None), "its accounts aren't read yet");
        assert!(!signed_out("pi", Some(&[])), "it has no login to wait for");
    }

    #[test]
    fn a_picked_project_stays_on_the_machine_already_chosen() {
        assert_eq!(folder_for(&checkouts(), "//vps/other", |_| true), Some("//vps/app"));
        assert_eq!(folder_for(&checkouts(), "/me/other", |_| true), Some("/me/app"));
        assert_eq!(folder_for(&checkouts(), "/me/app-2", |_| true), Some("/me/app-2"), "picking the same project again keeps its checkout");
    }

    #[test]
    fn a_picked_machine_runs_the_project_in_its_checkout_there() {
        let all = checkouts();
        assert_eq!(folder_on(&all, "/me/app-2", "vps"), Some("//vps/app"));
        assert_eq!(folder_on(&all, "//vps/app", ""), Some("/me/app"));
        assert_eq!(folder_on(&all, "/me/app-2", ""), Some("/me/app-2"), "the machine it is on already keeps the checkout");
        assert_eq!(folder_on(&all, "/me/app", "gone"), None);
    }

    #[test]
    fn a_project_not_on_the_machine_chosen_goes_to_the_first_that_can_run_it() {
        let on_hosts = &checkouts()[2..];
        assert_eq!(folder_for(on_hosts, "/me/other", |h| h == Some("vps")), Some("//vps/app"));
        assert_eq!(folder_for(on_hosts, "/me/other", |_| false), Some("//box/app"));
        assert_eq!(folder_for(&[], "/me/other", |_| true), None);
    }
}
