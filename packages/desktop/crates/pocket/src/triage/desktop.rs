use super::logic::{self, Escape, Key};
use super::scope::machines;
use super::side::{Asker, Session, last_active};
use super::{Prompt, Side, Triage, TriageEvent};
use crate::desktop::Desktop;
use crate::desktop::chrome::{HAS_LIGHTS, Layout, Screen, bar_toggle_shown};
use crate::panels::CARD_FRAME;
use crate::status::{self, Status};
use crate::util::now_ms;
use gpui_kit::*;
use project::origin::github_repo;
use std::collections::HashMap;
use theme::provider_name;

impl Desktop {
    pub(crate) fn open_triage(&mut self, window: &mut Window, cx: &mut Context<Self>) {
        self.close_menus(cx);
        if self.overlay.is_some() {
            self.close_overlay(window, cx);
        }
        self.screen = Screen::PullRequests;
        window.focus(&self.root, cx);
        if self.sync_triage_projects(window, cx) || self.github.triage.read(cx).stale() {
            self.load_triage(window, cx);
        }
        cx.notify();
    }

    fn sync_triage_projects(&self, window: &mut Window, cx: &mut Context<Self>) -> bool {
        let sidebar = (self.aside.merges.revision(), self.machine_filter());
        if self.github.triage.read(cx).sidebar == sidebar {
            return false;
        }
        let projects = self
            .aside
            .merges
            .projects()
            .iter()
            .flat_map(|m| &m.checkouts)
            .filter(|p| self.admits_key(p))
            .filter_map(|p| Some((p.clone(), github_repo(self.store.origins.get(p)?)?)))
            .collect();
        self.github.triage.update(cx, |t, cx| {
            t.sidebar = sidebar;
            t.set_projects(projects, window, cx);
        });
        true
    }

    fn load_triage(&mut self, window: &mut Window, cx: &mut Context<Self>) {
        let machines = machines(i18n::t(channel::this_machine!()), self.projects(cx), |host| self.host_name(host));
        let gh = self.github.accounts.gh(None);
        self.github.triage.update(cx, |t, cx| t.load(machines, gh, window, cx));
    }

    pub(crate) fn triage_page(&mut self, window: &mut Window, cx: &mut Context<Self>) -> Div {
        if self.sync_triage_projects(window, cx) {
            self.github.triage.update(cx, |_, cx| cx.emit(TriageEvent::Reload));
        }
        let side = self.triage_side(window, cx);
        self.github.triage.update(cx, |t, cx| t.set(side, cx));
        div().relative().flex_1().min_w_0().min_h_0().flex().bg(theme::CANVAS).child(self.github.triage.clone())
    }

    fn triage_side(&self, window: &Window, cx: &mut Context<Self>) -> Side {
        let (pad, toggle) = self.bar_start(10., cx);
        let repo = self.github.triage.read(cx).list.open.as_ref().map(|i| i.repo.clone());
        let project = repo.and_then(|r| self.project_for_repo(&r, cx));
        let git = &self.store.git;
        let width = f32::from(window.viewport_size().width);
        let lead = self.lead_width(cx);
        Side {
            sessions: self.triage_sessions(cx),
            project,
            asks: git.ai.then(|| Asker { name: provider_name(&git.agent), argv: git.filter_argv(&self.store.agents.command(&git.agent)) }),
            observe_only: self.agents.observe_only(),
            window: width,
            page: width - lead - CARD_FRAME,
            pad,
            sidebar_hidden: toggle.is_some() && self.layout == Layout::Focus && bar_toggle_shown(HAS_LIGHTS, lead),
            minute: (now_ms() / 60_000) as u64,
            home: self.store.home().to_path_buf(),
        }
    }

    fn project_for_repo(&self, repo: &str, cx: &App) -> Option<String> {
        self.github
            .triage
            .read(cx)
            .projects
            .iter()
            .find(|(project, name)| name.eq_ignore_ascii_case(repo) && self.reachable(project))
            .map(|(project, _)| project.clone())
    }

    fn triage_sessions(&self, cx: &App) -> HashMap<String, Session> {
        let terminals = self.terminals.read(cx);
        let on_pr = |a: &agents::Summary| {
            let status = Status::of(a)?;
            let tree = terminals.sessions.get(&a.terminal_id).and_then(|s| self.worktree_of(&s.info.cwd));
            let pr = tree.and_then(|w| self.prs.get(&w.path))?;
            let session = Session { id: a.id.clone(), title: status::title(a), agent: provider_name(&a.provider).into(), status };
            Some((pr.url.clone(), a.updated_at, session))
        };
        last_active(status::listed(&self.agents.list).into_iter().filter_map(on_pr))
    }

    pub(crate) fn escape_triage(&mut self, window: &mut Window, cx: &mut Context<Self>) {
        match self.github.triage.update(cx, |t, cx| t.escape(window, cx)) {
            Escape::LeaveField => window.focus(&self.root, cx),
            Escape::ClearSearch | Escape::Overview | Escape::BackToList => {}
            Escape::LeavePage => self.screen = Screen::Sessions,
        }
        cx.notify();
    }

    pub(crate) fn triage_key(&mut self, key: &Keystroke, window: &mut Window, cx: &mut Context<Self>) -> bool {
        let free = self.overlay.is_none() && !self.menu_open(cx) && self.root.is_focused(window) && !key.modifiers.modified();
        let Some(key) = logic::key(&key.key).filter(|_| free) else { return false };
        self.github.triage.update(cx, |t, cx| t.press(key, window, cx));
        true
    }

    pub(crate) fn on_triage_event(&mut self, _: &Entity<Triage>, ev: &TriageEvent, window: &mut Window, cx: &mut Context<Self>) {
        match ev {
            TriageEvent::OpenMenu(menu) => {
                self.close_menus(cx);
                self.github.triage.update(cx, |t, cx| t.show_menu(*menu, cx));
            }
            TriageEvent::CloseMenus => _ = self.close_menus(cx),
            // Off the page nobody reads it; opening the page reads it again.
            TriageEvent::Reload if self.screen == Screen::PullRequests => self.load_triage(window, cx),
            TriageEvent::Reload => return,
            TriageEvent::ToggleSidebar => self.toggle_focus(&crate::actions::ToggleFocus, window, cx),
            TriageEvent::OpenUrl(url) => cx.open_url(url),
            TriageEvent::OpenSession(id) => {
                self.focus_agent(id, window, cx);
            }
            TriageEvent::NewSession => {
                let Some(item) = self.github.triage.read(cx).list.open.clone().filter(|_| !self.agents.observe_only()) else { return };
                if let Some(project) = self.project_for_repo(&item.repo, cx) {
                    self.new_session_for_review(project, &item.url, &item.title, window, cx);
                }
            }
            TriageEvent::Send(prompt) => {
                self.toasts.update(cx, |t, cx| t.clear_error(cx));
                self.send_from_triage(prompt, window, cx);
            }
            TriageEvent::Acting => self.toasts.update(cx, |t, cx| t.clear_error(cx)),
            TriageEvent::Fail(e) => self.fail(e.clone(), cx),
        }
        cx.notify();
    }

    /// Sends `prompt` to the session on its PR, else opens New session on that PR with it written.
    fn send_from_triage(&mut self, prompt: &Prompt, window: &mut Window, cx: &mut Context<Self>) {
        if let Some(session) = self.triage_sessions(cx).remove(&prompt.url) {
            let Some(request) = self.outbox.prompt(&session.id, &prompt.text) else {
                let host = self.host_name(hosts::session::untag(&session.id).0.unwrap_or_default());
                return self.github.triage.update(cx, |t, cx| t.unsent(prompt, &i18n::tf("{} isn't connected", &[&host]), cx));
            };
            window.focus(&self.root, cx);
            self.github.triage.update(cx, |t, cx| t.sent(request, prompt, &session.id, &session.agent, cx));
            return;
        }
        let origin = prompt.url.split("/pull/").next().unwrap_or_default();
        if let Some(project) = github_repo(origin).and_then(|repo| self.project_for_repo(&repo, cx)) {
            self.new_session_on_pr(project, &prompt.url, prompt.text.clone(), window, cx);
        }
    }

    /// Lets go of fixes whose agent stopped.
    pub(crate) fn settle_triage(&mut self, cx: &mut Context<Self>) {
        let agents = &self.agents;
        let pr = self.github.triage.read(cx).pr.clone();
        pr.update(cx, |p, cx| p.settle(|id| agents.get(id).and_then(Status::of), cx));
    }
}

impl Triage {
    fn press(&mut self, key: Key, window: &mut Window, cx: &mut Context<Self>) {
        match key {
            Key::Search => {
                self.reading = false;
                self.search.update(cx, |s, cx| s.focus(window, cx));
            }
            Key::Ask if !self.side.observe_only && self.side.project.is_some() => cx.emit(TriageEvent::NewSession),
            Key::Open if self.list.open.is_some() => self.reading = true,
            Key::Step(by) => {
                if let Some(ix) = self.list.step(by) {
                    self.open_row(ix, window, cx);
                }
            }
            Key::Ask | Key::Open => {}
        }
        cx.notify();
    }
}
