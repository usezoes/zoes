mod accounts;
mod acts;
mod conditions;
mod desktop;
mod detail;
mod files;
mod listing;
mod loading;
mod logic;
mod options;
mod page;
mod row;
mod scope;
mod side;

use crate::git_ui::gh_accounts::Gh;
use crate::git_ui::pull_request::{Branch, Page, PrEvent, PrFrame, PrSide, PrView};
use crate::util::{now_ms, run_login};
use files::Files;
use git::github::{self, Pr};
use git::triage::{Item, View, parse_terms};
use gpui_kit::component::input::{InputEvent, InputState};
use gpui_kit::*;
use listing::Listing;
use logic::Escape;
pub(crate) use options::Kind;
use scope::{Absent, Account, Loaded, Machine};
use side::Side;
use std::collections::HashMap;
use std::sync::Arc;
use std::time::{Duration, Instant};

const EVERY: Duration = Duration::from_secs(5 * 60);
/// A list read longer ago than this is read again when the page opens.
const STALE: Duration = Duration::from_secs(60);
/// How long the open PR stays put before its page is read, so stepping through the list reads only where it stops.
const SETTLE: Duration = Duration::from_millis(180);
const OVERDRAW: f32 = 400.;

#[derive(Clone, Copy, Debug, PartialEq)]
pub(crate) enum Menu {
    Accounts,
    Filter(Option<Kind>),
    /// The filter at this place among the list's.
    Chip(usize),
}

/// What a prompt hands over, to show it as being fixed.
#[derive(Clone, Debug, Default, PartialEq)]
pub(crate) struct Fix {
    pub(crate) checks: Vec<String>,
    pub(crate) threads: Vec<String>,
    pub(crate) conflict: bool,
}

pub(crate) enum TriageEvent {
    OpenMenu(Menu),
    CloseMenus,
    Reload,
    ToggleSidebar,
    OpenUrl(String),
    OpenSession(String),
    NewSession,
    /// To the session on the PR, or a new one.
    Send(Prompt),
    /// The user acts on a PR again, so what failed before is old news; it would hide what this one says.
    Acting,
    Fail(String),
}

/// What an agent is given to do about the PR at `url`.
#[derive(Clone)]
pub(crate) struct Prompt {
    url: String,
    text: String,
    fix: Fix,
}

impl EventEmitter<TriageEvent> for Triage {}

struct Detail {
    pr: Arc<Pr>,
    /// Read from its own page, not only from the list.
    read: bool,
    failed: bool,
}

pub(crate) struct Triage {
    list: Listing,
    sidebar: (Option<u64>, crate::machines::MachineFilter),
    projects: Vec<(String, String)>,
    rows: ListState,
    dragged_width: Option<f32>,
    accounts: Vec<Account>,
    absent: Vec<Absent>,
    /// The hosts that gave the last reload no answer.
    silent: Vec<String>,
    /// A host came back after it was asked, so the list is read again however fresh it is.
    outdated: bool,
    /// The accounts the last reload couldn't read, and why.
    failures: HashMap<String, String>,
    loading: Option<Task<()>>,
    loaded: Option<Instant>,
    next: Option<Task<()>>,
    details: HashMap<String, Detail>,
    detail_task: Option<Task<()>>,
    pub(crate) pr: Entity<PrSide>,
    on_files: bool,
    files: Files,
    /// The PR covers the list, where there is room for one of them.
    reading: bool,
    menu: Option<Menu>,
    search: Entity<InputState>,
    /// The agent is turning what the search holds into filters.
    asking: Option<Task<()>>,
    filter_search: Entity<InputState>,
    filter_scroll: UniformListScrollHandle,
    /// What went to a session and isn't taken yet, by its request.
    sent: HashMap<String, Prompt>,
    resolving: acts::Resolving,
    placeholder_locale: i18n::Locale,
    side: Side,
    _subs: [Subscription; 3],
}

impl Triage {
    pub(crate) fn new(window: &mut Window, cx: &mut Context<Self>) -> Self {
        let search = cx.new(|cx| InputState::new(window, cx).placeholder(i18n::t("Search pull requests")));
        let filter_search = cx.new(|cx| InputState::new(window, cx).placeholder(i18n::t("Search")));
        let pr = cx.new(|cx| PrSide::new(window, cx));
        let subs = [
            cx.subscribe_in(&search, window, |this, s, ev: &InputEvent, window, cx| match ev {
                InputEvent::Change => {
                    let query = s.read(cx).value().to_string();
                    if this.list.query != query {
                        this.list.query = query;
                        this.narrowed(window, cx);
                    }
                }
                InputEvent::PressEnter { .. } => this.ask_filters(window, cx),
                _ => cx.notify(),
            }),
            cx.subscribe(&filter_search, |_, _, _: &InputEvent, cx| cx.notify()),
            cx.subscribe_in(&pr, window, Self::on_pr_event),
        ];
        Self {
            list: Listing::new(),
            sidebar: Default::default(),
            projects: Vec::new(),
            dragged_width: None,
            rows: ListState::new(0, ListAlignment::Top, px(OVERDRAW)),
            accounts: Vec::new(),
            absent: Vec::new(),
            silent: Vec::new(),
            outdated: false,
            failures: HashMap::new(),
            loading: None,
            loaded: None,
            next: None,
            details: HashMap::new(),
            detail_task: None,
            pr,
            on_files: false,
            files: Files::default(),
            reading: false,
            menu: None,
            search,
            asking: None,
            filter_search,
            filter_scroll: UniformListScrollHandle::new(),
            sent: HashMap::new(),
            resolving: acts::Resolving::default(),
            placeholder_locale: i18n::current(),
            side: Side::default(),
            _subs: subs,
        }
    }

    pub(crate) fn menu_open(&self, cx: &App) -> bool {
        self.menu.is_some() || self.pr.read(cx).menu_open()
    }

    pub(crate) fn shut_menus(&mut self, cx: &mut Context<Self>) {
        if self.menu.take().is_some() {
            cx.notify();
        }
        self.pr.update(cx, |p, cx| p.shut_menus(cx));
    }

    fn show_menu(&mut self, menu: Menu, cx: &mut Context<Self>) {
        self.menu = Some(menu);
        cx.notify();
    }

    fn stale(&self) -> bool {
        self.outdated || (self.loading.is_none() && self.loaded.is_none_or(|at| at.elapsed() > STALE))
    }

    fn set_projects(&mut self, projects: Vec<(String, String)>, window: &mut Window, cx: &mut Context<Self>) {
        self.projects = projects;
        let repos = self.projects.iter().map(|(_, repo)| repo.clone()).collect();
        if self.list.repos == repos {
            return;
        }
        let before = self.list.open.clone();
        self.list.set_repos(repos, now());
        self.rows.reset(self.list.rows.len());
        self.menu = None;
        self.opened(before, window, cx);
    }

    fn set(&mut self, side: Side, cx: &mut Context<Self>) {
        let sessions = side.sessions.keys().cloned().collect();
        self.side = side;
        if self.list.set_sessions(sessions, now()) {
            self.relisted();
        }
        let frame = self.frame();
        self.pr.update(cx, |p, cx| p.set(frame, cx));
    }

    fn open_url(&self) -> Option<&str> {
        self.list.open.as_ref().map(|i| i.url.as_str())
    }

    fn frame(&self) -> PrFrame {
        let Some((item, detail)) = self.list.open.as_ref().and_then(|i| Some((i, self.details.get(&i.url)?))) else { return PrFrame::default() };
        let session = self.side.sessions.get(&item.url);
        PrFrame {
            tree: Some(item.url.clone()),
            branch: Some(Branch { name: item.branch.clone(), base: Some(item.base.clone()), ahead: 0 }),
            pr: Some(detail.pr.clone()),
            observe_only: self.side.observe_only || (session.is_none() && self.side.project.is_none()),
            me: item.account.clone(),
            minute: self.side.minute,
            page: Some(Page {
                repo: item.repo.clone(),
                account: item.account.clone(),
                machines: self.account(&item.account).map(|a| a.machines.join(", ")).unwrap_or_default(),
                asked: item.asked,
                mine: item.mine(),
                loading: !detail.read && !detail.failed,
                failed: detail.failed,
                standing: logic::standing(item),
                session: session.map(|s| s.title.clone()),
            }),
            ..PrFrame::default()
        }
    }

    fn account(&self, login: &str) -> Option<&Account> {
        self.accounts.iter().find(|a| a.login == login)
    }

    fn load(&mut self, machines: Vec<Machine>, gh: Gh, window: &mut Window, cx: &mut Context<Self>) {
        self.outdated = false;
        let mut repos: Vec<_> = self.list.repos.iter().cloned().collect();
        repos.sort();
        let task = cx.background_executor().spawn(async move { scope::load(machines, &gh, &repos) });
        self.loading = Some(cx.spawn_in(window, async move |this, cx| {
            let loaded = task.await;
            this.update_in(cx, |t, window, cx| t.take(loaded, window, cx)).ok();
        }));
        cx.notify();
    }

    /// `host` connected: reads the list again when the last read got no answer from it, or one under way may have asked too early.
    pub(crate) fn host_back(&mut self, host: &str, cx: &mut Context<Self>) {
        if self.loading.is_some() || self.silent.iter().any(|h| h == host) {
            self.outdated = true;
            cx.emit(TriageEvent::Reload);
        }
    }

    fn take(&mut self, mut loaded: Loaded, window: &mut Window, cx: &mut Context<Self>) {
        loaded.keep(&self.accounts);
        let Loaded { accounts, absent, found, silent } = loaded;
        self.silent = silent;
        (self.accounts, self.absent, self.loading, self.loaded) = (accounts, absent, None, Some(Instant::now()));
        self.failures = found.iter().filter_map(|(login, f)| Some((login.clone(), f.as_ref().err()?.clone()))).collect();
        let before = self.list.open.clone();
        self.list.take(found.into_iter().map(|(login, f)| (login, f.ok())).collect(), now());
        self.relisted();
        self.opened(before, window, cx);
        // A check re-run with the same result changes nothing in the list, only the PR's page.
        self.read_detail(Duration::ZERO, window, cx);
        self.next = Some(cx.spawn(async move |this, cx| {
            cx.background_executor().timer(EVERY).await;
            this.update(cx, |_, cx| cx.emit(TriageEvent::Reload)).ok();
        }));
        cx.notify();
    }

    /// Lays the rows out again where they were scrolled to.
    fn relisted(&mut self) {
        let offset = self.rows.logical_scroll_top();
        self.rows.reset(self.list.rows.len());
        self.rows.scroll_to(offset);
    }

    /// The user changed what narrows the list, which starts from its top again.
    fn narrowed(&mut self, window: &mut Window, cx: &mut Context<Self>) {
        self.asking = None;
        let before = self.list.open.clone();
        self.list.narrow(now());
        self.rows.reset(self.list.rows.len());
        self.opened(before, window, cx);
        cx.notify();
    }

    fn show_view(&mut self, view: View, window: &mut Window, cx: &mut Context<Self>) {
        self.asking = None;
        let before = self.list.open.clone();
        self.list.show(view, now());
        self.rows.reset(self.list.rows.len());
        self.menu = None;
        self.opened(before, window, cx);
        cx.notify();
    }

    fn open_row(&mut self, ix: usize, window: &mut Window, cx: &mut Context<Self>) {
        let Some(item) = self.list.rows.get(ix).cloned() else { return };
        let before = self.list.open.replace(item);
        self.rows.scroll_to_reveal_item(ix);
        self.opened(before, window, cx);
        cx.notify();
    }

    /// Shows the PR now open, unless it is still the one that was.
    fn opened(&mut self, before: Option<Item>, window: &mut Window, cx: &mut Context<Self>) {
        let before = before.map(|i| i.url);
        let open = self.list.open.clone();
        if before.as_deref() == open.as_ref().map(|i| i.url.as_str()) {
            return;
        }
        self.detail_task = None;
        (self.on_files, self.files) = (false, Files::default());
        self.pr.update(cx, |p, cx| {
            p.show_view(PrView::Main, cx);
            p.track.reset_checks();
            p.main_scroll.set_offset(point(px(0.), px(0.)));
        });
        let Some(item) = open else {
            self.reading = false;
            return;
        };
        self.details.entry(item.url.clone()).or_insert_with(|| Detail { pr: Arc::new(logic::provisional(&item)), read: false, failed: false });
        self.read_detail(SETTLE, window, cx);
    }

    /// Reads the open PR's page `after` a moment. The one before, still being read, is let go.
    fn read_detail(&mut self, after: Duration, window: &mut Window, cx: &mut Context<Self>) {
        let Some(item) = self.list.open.clone() else { return };
        let Some(Account { gh, dir, .. }) = self.account(&item.account).cloned() else { return };
        self.detail_task = Some(cx.spawn_in(window, async move |this, cx| {
            cx.background_executor().timer(after).await;
            let (url, repo, number) = (item.url, item.repo, item.number);
            let read = cx.background_executor().spawn({
                let url = url.clone();
                async move {
                    let (view, threads) = std::thread::scope(|s| {
                        let threads = s.spawn(|| gh.run(&github::threads_in_argv(&repo, number), &dir, ""));
                        (gh.run(&github::view_argv(&url), &dir, ""), threads.join())
                    });
                    let mut pr = github::view_result(view).ok().flatten()?;
                    pr.threads = github::threads_result(&threads.ok()?.ok()?)?;
                    Some(pr)
                }
            });
            let pr = read.await;
            this.update_in(cx, |t, window, cx| t.land_detail(&url, pr, window, cx)).ok();
        }));
    }

    fn land_detail(&mut self, url: &str, pr: Option<Pr>, window: &mut Window, cx: &mut Context<Self>) {
        self.detail_task = None;
        let Some(detail) = self.details.get_mut(url) else { return };
        detail.failed = pr.is_none() && !detail.read;
        if let Some(pr) = pr {
            let pushed = detail.read && detail.pr.head != pr.head;
            self.list.edit(url, now(), |i| i.refresh(&pr));
            self.relisted();
            let (pr, me) = (Arc::new(pr), self.list.open.as_ref().map(|i| i.account.clone()).unwrap_or_default());
            let home = self.side.home.clone();
            self.pr.update(cx, |p, cx| {
                p.fetch_avatars(&pr, &me, home.join("avatars"), cx);
                p.fetch_images(&pr, home.join("pr-images"), cx);
            });
            self.details.insert(url.to_string(), Detail { pr, read: true, failed: false });
            if pushed {
                self.files = Files::default();
                if self.on_files {
                    self.read_files(window, cx);
                }
            }
        }
        cx.notify();
    }

    fn ask_filters(&mut self, window: &mut Window, cx: &mut Context<Self>) {
        let question = self.list.query.trim().to_string();
        let Some(asker) = self.side.asks.clone().filter(|_| !question.is_empty() && self.asking.is_none()) else { return };
        let known = |name: &str, values: Vec<String>| format!("{name}: {}", values.join(", "));
        let input = [
            question,
            known("Repositories", self.list.values(|i| vec![i.repo.clone()])),
            known("Labels", self.list.values(|i| i.labels.iter().map(|l| l.name.clone()).collect())),
            known("People", self.list.values(|i| vec![i.author.clone()])),
        ]
        .join("\n");
        let task = cx.background_executor().spawn(async move { run_login(&asker.argv.iter().map(String::as_str).collect::<Vec<_>>(), "/", &input) });
        self.asking = Some(cx.spawn_in(window, async move |this, cx| {
            let answer = task.await;
            this.update_in(cx, |t, window, cx| {
                t.asking = None;
                match answer.map(|a| parse_terms(&a)) {
                    Ok(Some(terms)) => {
                        t.list.terms = terms;
                        t.list.query.clear();
                        t.search.update(cx, |s, cx| s.set_value("", window, cx));
                        t.narrowed(window, cx);
                    }
                    Ok(None) => cx.emit(TriageEvent::Fail(i18n::t("No filter fits that question. Try naming a repository, a person or a state.").into())),
                    Err(e) => cx.emit(TriageEvent::Fail(i18n::tf("Couldn't turn that into filters: {}", &[&e]))),
                }
                cx.notify();
            })
            .ok();
        }));
        cx.notify();
    }

    fn clear_search(&mut self, window: &mut Window, cx: &mut Context<Self>) {
        self.search.update(cx, |s, cx| s.set_value("", window, cx));
        self.list.query.clear();
        self.narrowed(window, cx);
    }

    fn show_tab(&mut self, tab: detail::Tab, window: &mut Window, cx: &mut Context<Self>) {
        self.on_files = tab == detail::Tab::Files;
        match tab {
            detail::Tab::Overview => self.pr.update(cx, |p, cx| p.show_view(PrView::Main, cx)),
            detail::Tab::Conversation => self.pr.update(cx, |p, cx| p.show_view(PrView::Conversation, cx)),
            detail::Tab::Checks => self.pr.update(cx, |p, cx| p.show_view(PrView::Checks, cx)),
            detail::Tab::Files => self.read_files(window, cx),
        }
        cx.notify();
    }

    fn tab(&self, cx: &App) -> detail::Tab {
        match self.pr.read(cx).track.view {
            _ if self.on_files => detail::Tab::Files,
            PrView::Main => detail::Tab::Overview,
            PrView::Checks => detail::Tab::Checks,
            PrView::Conversation => detail::Tab::Conversation,
        }
    }

    fn list_width(&self) -> Option<f32> {
        logic::list_width(self.side.window, self.side.page, self.dragged_width)
    }

    /// The PR has the page to itself, so the list is one step back.
    fn covers_list(&self) -> bool {
        self.reading && self.list_width().is_none()
    }

    fn escape(&mut self, window: &mut Window, cx: &mut Context<Self>) -> Escape {
        let p = self.pr.read(cx);
        let typing = self.search.focus_handle(cx).is_focused(window) || [&p.comment, &p.reply].into_iter().any(|s| s.focus_handle(cx).is_focused(window));
        let searching = self.search.focus_handle(cx).is_focused(window) && !self.list.query.is_empty();
        let esc = logic::escape(searching, typing, self.tab(cx) == detail::Tab::Overview, self.covers_list());
        match esc {
            Escape::ClearSearch => self.clear_search(window, cx),
            Escape::Overview => self.show_tab(detail::Tab::Overview, window, cx),
            Escape::BackToList => self.reading = false,
            Escape::LeaveField | Escape::LeavePage => {}
        }
        cx.notify();
        esc
    }

    fn on_pr_event(&mut self, _: &Entity<PrSide>, ev: &PrEvent, window: &mut Window, cx: &mut Context<Self>) {
        self.act_on(ev, window, cx);
    }
}

fn now() -> u64 {
    now_ms() as u64
}
