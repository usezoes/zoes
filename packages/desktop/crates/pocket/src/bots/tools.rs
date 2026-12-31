//! The skills and the MCP servers a bot was given.

mod server;
mod skill;

use super::dialog::Dialog;
use super::page::small;
use super::panel::bare_box;
use crate::desktop::Desktop;
use agents::bot_tools::{Server, ServerTool, Tools};
use agents::bots::{Bot, Verb};
use gpui_kit::component::input::{InputEvent, InputState};
use gpui_kit::*;
use hosts::session::untag;
use server::Side;
use std::collections::HashMap;
use theme::*;

#[derive(Clone, Debug, PartialEq)]
enum Tested {
    Running,
    Lists(Vec<ServerTool>),
    Failed(String),
}

/// What each bot was given, and how its servers did in their last test, by the bot.
#[derive(Default)]
struct Given {
    tools: HashMap<String, Tools>,
    tested: HashMap<String, HashMap<String, Tested>>,
}

impl Given {
    /// Holds what `bot` has now, without the tests of servers that are another by now.
    fn hold(&mut self, bot: String, tools: Tools) {
        let was = self.tools.get(&bot);
        let same = |name: &String| {
            let of = |t: &Tools| t.server(name).map(|s| Server { allowed: vec![], ..s.clone() });
            was.and_then(of) == of(&tools)
        };
        if let Some(tested) = self.tested.get_mut(&bot) {
            tested.retain(|name, _| same(name));
        }
        self.tools.insert(bot, tools);
    }

    fn test(&mut self, bot: &str, server: &str, to: Tested) {
        self.tested.entry(bot.into()).or_default().insert(server.into(), to);
    }

    /// Takes in how a test went, unless its server was changed since it started.
    fn came(&mut self, bot: &str, server: &str, how: Tested) {
        if self.tested(bot, server) == Some(&Tested::Running) {
            self.test(bot, server, how);
        }
    }

    fn tested(&self, bot: &str, server: &str) -> Option<&Tested> {
        self.tested.get(bot)?.get(server)
    }

    fn untest(&mut self, bot: &str, server: &str) {
        if let Some(tested) = self.tested.get_mut(bot) {
            tested.remove(server);
        }
    }

    fn drop(&mut self, bot: &str) {
        self.tools.remove(bot);
        self.tested.remove(bot);
    }

    /// The answers to what was asked of `host` before its link was lost won't come.
    fn relinked(&mut self, host: Option<&str>) {
        let there = self.tested.iter_mut().filter(|(bot, _)| untag(bot).0 == host);
        there.for_each(|(_, t)| t.retain(|_, t| *t != Tested::Running));
    }
}

pub(super) struct ToolsState {
    given: Given,
    /// A skill's line on when to use it.
    when: Entity<InputState>,
    /// The form of a server at a web address, and of one that is a command.
    web: Side,
    run: Side,
    /// The tools of the server in the dialog that run unasked.
    allowed: Vec<String>,
}

impl ToolsState {
    pub(super) fn new(window: &mut Window, cx: &mut Context<Desktop>) -> (Self, [Subscription; 3]) {
        let when = cx.new(|cx| InputState::new(window, cx));
        let web = Side::new(cx.new(|cx| InputState::new(window, cx).placeholder("https://mcp.linear.app/mcp")));
        let run = Side::new(cx.new(|cx| InputState::new(window, cx).placeholder("npx -y github-mcp")));
        let subs = [&when, &web.place, &run.place].map(|field| {
            cx.subscribe_in(field, window, |this, _, ev: &InputEvent, window, cx| match ev {
                InputEvent::PressEnter { .. } => this.submit_bot_dialog(window, cx),
                _ => cx.notify(),
            })
        });
        (Self { given: Given::default(), when, web, run, allowed: Vec::new() }, subs)
    }

    /// Empties the form, which can hold secrets.
    pub(super) fn shut_form(&mut self) {
        self.web.rows.clear();
        self.run.rows.clear();
        self.allowed.clear();
    }

    pub(super) fn forget(&mut self, bot: &str) {
        self.given.drop(bot);
    }

    pub(super) fn tested(&mut self, bot: &str, server: &str, tools: Result<Vec<ServerTool>, String>) {
        self.given.came(bot, server, tools.map_or_else(Tested::Failed, Tested::Lists));
    }

    pub(super) fn hold(&mut self, bot: String, tools: Tools) {
        self.given.hold(bot, tools);
    }

    fn side(&self, web: bool) -> &Side {
        if web { &self.web } else { &self.run }
    }

    fn side_mut(&mut self, web: bool) -> &mut Side {
        if web { &mut self.web } else { &mut self.run }
    }

    fn of(&self, bot: &str) -> Option<&Tools> {
        self.given.tools.get(bot)
    }
}

/// The sessions still to be told to start again, and those that were.
fn behind(tools: &Tools) -> (Vec<&str>, Vec<&str>) {
    tools.behind.iter().map(String::as_str).partition(|a| tools.restarting.iter().all(|r| r != a))
}

fn adds(id: &'static str, label: &str) -> Stateful<Div> {
    small(id, ui::Variant::Ghost, i18n::t(label).to_string())
}

fn nothing(text: &str) -> Div {
    bare_box().px(px(12.)).py(px(11.)).text_size(px(13.)).text_color(TEXT_3).child(i18n::t(text).to_string())
}

fn note(ink: Token, text: String) -> Div {
    div().min_w_0().text_size(px(12.)).line_height(px(17.)).text_color(ink).child(text)
}

impl Desktop {
    pub(super) fn ask_tools(&self) {
        if let Some(bot) = self.bot_shown() {
            self.outbox.bot(&bot.id, Verb::Tools {});
        }
    }

    pub(super) fn bot_tools_page(&self, bot: &Bot, cx: &mut Context<Self>) -> AnyElement {
        let Some(tools) = self.bots.tools.of(&bot.id) else {
            return div().py(px(20.)).text_center().text_size(px(12.5)).text_color(TEXT_3).child(i18n::t("Reading…")).into_any_element();
        };
        div()
            .flex()
            .flex_col()
            .gap(px(16.))
            .children(self.behind_box(bot, tools, cx))
            .children(self.proposals_group(bot, &tools.proposals, cx))
            .child(self.skills_group(bot, &tools.skills, cx))
            .child(self.servers_group(bot, &tools.servers, cx))
            .into_any_element()
    }

    fn session_place(&self, agent: &str) -> Option<String> {
        if let Some(t) = self.agents.bots.thread_of(agent) {
            return self.thread_now(&t.id).map(|t| t.title());
        }
        if let Some(g) = self.agents.bots.group_of(agent) {
            return Some(self.group_name(g));
        }
        self.agents.bots.iter().any(|b| b.agent_id == agent).then(|| i18n::t("Main chat").to_string())
    }

    fn behind_box(&self, bot: &Bot, tools: &Tools, cx: &mut Context<Self>) -> Option<Div> {
        let (waits, restarting) = behind(tools);
        let names = |agents: Vec<&str>| agents.into_iter().filter_map(|a| self.session_place(a)).collect::<Vec<_>>().join(", ");
        let line = |text: &str, names: String| (!names.is_empty()).then(|| note(TEXT_2, i18n::tf(text, &[&names])));
        let still = line("Still runs with the old servers: {}", names(waits));
        let soon = line("Starts again once it is done: {}", names(restarting));
        if still.is_none() && soon.is_none() {
            return None;
        }
        let id = bot.id.clone();
        let restart = still.is_some().then(|| {
            small("bot-tools-restart", ui::Variant::Secondary, i18n::t("Restart when idle"))
                .on_click(cx.listener(move |this, _: &ClickEvent, _, cx| _ = this.ask_bot(&id, Verb::RestartBehind {}, cx)))
        });
        let restart = restart.map(|b| div().flex().child(b));
        Some(bare_box().px(px(12.)).py(px(10.)).flex().flex_col().gap(px(8.)).children(still).children(soon).children(restart))
    }

    pub(super) fn tool_saved(&mut self, bot: &str, name: &str, failed: Option<String>, window: &mut Window, cx: &mut Context<Self>) {
        let form = match &mut self.bots.dialog {
            Some(Dialog::Skill { bot: b, form, .. } | Dialog::Server { bot: b, form, .. }) if b == bot => Some(form),
            _ => None,
        };
        match saved(form, name, failed) {
            Saved::Shut => self.close_overlay(window, cx),
            Saved::Toast(reason) => self.fail(reason, cx),
            Saved::Stay => {}
        }
    }

    /// `host`'s link opened again: what was asked on the one before has no answer.
    pub(super) fn tools_relinked(&mut self, host: Option<&str>) {
        self.bots.tools.given.relinked(host);
        if let Some(Dialog::Skill { bot, form, .. } | Dialog::Server { bot, form, .. }) = &mut self.bots.dialog
            && untag(bot).0 == host
        {
            form.saving = None;
        }
    }

    /// Sends what the dialog of a skill or a server has, which stays open until its pocketd keeps it.
    fn save_tool(&mut self, bot: &str, name: &str, made: Result<Verb, String>, cx: &mut Context<Self>) {
        let form = match made {
            Ok(verb) => Form { saving: self.ask_bot(bot, verb, cx).then(|| name.into()), error: None },
            Err(problem) => Form { saving: None, error: Some(problem) },
        };
        if let Some(Dialog::Skill { form: f, .. } | Dialog::Server { form: f, .. }) = &mut self.bots.dialog {
            *f = form;
        }
        cx.notify();
    }
}

/// How the saving of a dialog's skill or server goes.
#[derive(Clone, Debug, Default, PartialEq)]
pub(crate) struct Form {
    /// The name of what is being saved.
    pub(super) saving: Option<String>,
    pub(super) error: Option<String>,
}

#[derive(Debug, PartialEq)]
enum Saved {
    Shut,
    Stay,
    Toast(String),
}

/// What the answer to a save does to its dialog, whose `form` it is unless that was shut in the meantime.
fn saved(form: Option<&mut Form>, name: &str, failed: Option<String>) -> Saved {
    match (form.filter(|f| f.saving.as_deref() == Some(name)), failed) {
        (Some(_), None) => Saved::Shut,
        (Some(form), failed) => {
            *form = Form { saving: None, error: failed };
            Saved::Stay
        }
        (None, Some(reason)) => Saved::Toast(reason),
        (None, None) => Saved::Stay,
    }
}

#[cfg(test)]
mod tests {
    use super::{Form, Given, Saved, Server, Tested, Tools, behind, saved};

    #[test]
    fn a_save_shuts_its_dialog_or_says_there_why_not_and_in_a_toast_once_that_is_shut() {
        let mut form = Form { saving: Some("triage".into()), error: None };
        assert_eq!(saved(Some(&mut form), "standup", None), Saved::Stay, "the one saved before it, whose dialog was shut");
        assert_eq!(saved(Some(&mut form), "triage", None), Saved::Shut);
        assert_eq!(saved(Some(&mut form), "triage", Some("No".into())), Saved::Stay);
        assert_eq!(form, Form { saving: None, error: Some("No".into()) });
        assert_eq!(saved(Some(&mut form), "triage", None), Saved::Stay, "a dialog opened since then isn't the one that was saved");
        assert_eq!(saved(None, "triage", Some("No".into())), Saved::Toast("No".into()));
    }

    fn server(name: &str, url: &str) -> Server {
        Server { name: name.into(), url: url.into(), ..Server::default() }
    }

    fn with(servers: Vec<Server>) -> Tools {
        Tools { servers, ..Tools::default() }
    }

    #[test]
    fn a_test_is_forgotten_once_its_server_is_another_but_not_as_a_tool_is_allowed() {
        let mut g = Given::default();
        g.hold("b1".into(), with(vec![server("linear", "https://a"), server("docs", "https://d")]));
        g.test("b1", "linear", Tested::Lists(vec![]));
        g.test("b1", "docs", Tested::Failed("No".into()));
        let allowed = Server { allowed: vec!["list".into()], ..server("linear", "https://a") };
        g.hold("b1".into(), with(vec![allowed, server("docs", "https://other")]));
        assert_eq!((g.tested("b1", "linear"), g.tested("b1", "docs")), (Some(&Tested::Lists(vec![])), None));
        g.hold("b1".into(), with(vec![]));
        assert_eq!(g.tested("b1", "linear"), None);
    }

    #[test]
    fn a_test_of_a_server_that_was_changed_meanwhile_says_nothing_of_it() {
        let mut g = Given::default();
        g.test("b1", "linear", Tested::Running);
        g.untest("b1", "linear");
        g.came("b1", "linear", Tested::Lists(vec![]));
        assert_eq!(g.tested("b1", "linear"), None);
        g.test("b1", "linear", Tested::Running);
        g.came("b1", "linear", Tested::Lists(vec![]));
        assert_eq!(g.tested("b1", "linear"), Some(&Tested::Lists(vec![])));
    }

    #[test]
    fn a_test_whose_link_was_lost_is_no_longer_running() {
        let mut g = Given::default();
        g.test("b1", "linear", Tested::Running);
        g.test("b1", "docs", Tested::Failed("No".into()));
        g.test("devbox/b2", "linear", Tested::Running);
        g.relinked(None);
        assert_eq!((g.tested("b1", "linear"), g.tested("b1", "docs")), (None, Some(&Tested::Failed("No".into()))));
        assert_eq!(g.tested("devbox/b2", "linear"), Some(&Tested::Running), "another computer's link still stands");
    }

    #[test]
    fn sessions_already_told_to_start_again_are_told_apart() {
        let tools = Tools { behind: vec!["a1".into(), "a2".into()], restarting: vec!["a2".into()], ..Tools::default() };
        assert_eq!(behind(&tools), (vec!["a1"], vec!["a2"]));
    }
}
