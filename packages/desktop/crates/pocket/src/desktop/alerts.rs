use crate::automations::logic::soon;
use crate::board::origin::{quiet_done, session_ticket, ticket_line};
use crate::desktop::Desktop;
use crate::desktop::chrome::{Confirm, Screen};
use crate::desktop::dock::Badge;
use crate::renames::Feed;
use crate::status::{self, Alert, Status};
use crate::terminals::link;
use crate::util::now_ms;
use agents::bot_chat::Chat;
use agents::bots::{Bot, BotEvent};
use agents::{Agents, Decision, Event, Host, Permission, Summary};
use chrono::Local;
use gpui_kit::*;
use std::collections::{HashMap, HashSet};
use std::time::{Duration, Instant};
use store::Notifications;
use workspace::Tab;

pub const ALLOW: &str = "allow";
pub const DENY: &str = "deny";
const LINE_MAX: usize = 240;
/// How long a bot's failed turn isn't told of: pocketd says that it waits for the usage limit only once it has read the usage, for which it takes 10 seconds at most.
const HOLD: Duration = Duration::from_secs(12);
/// How long a bot may take to move to another account, as pocketd's `roomWait`.
const MOVE: Duration = Duration::from_secs(120);

pub(crate) fn answer_row(scope: &str, id: &str) -> [(Stateful<Div>, Decision); 2] {
    let button = |name: &str| SharedString::from(format!("{scope}-{name}-{id}"));
    [
        (ui::quick_button(button("deny"), None, i18n::t("Deny")), Decision::Deny),
        (
            ui::quick_button(button("allow"), None, i18n::t("Allow once"))
                .bg(theme::PRIMARY)
                .text_color(theme::ON_PRIMARY)
                .hover(|s| s.bg(theme::PRIMARY).opacity(0.9)),
            Decision::Allow,
        ),
    ]
}

/// Whether `n` lets a banner show for an agent entering `status`.
pub fn wants_banner(n: Notifications, status: Status) -> bool {
    n.banners
        && match status {
            Status::NeedsYou => n.needs_you,
            Status::Failed => n.failed,
            Status::Done => n.done,
            Status::Working | Status::Idle => false,
        }
}

/// Whether what `bot`'s settings say to tell lets a banner show for its session `a` entering `status`. Its main chat
/// says when a thread it asked for is done, and stays quiet about work `for_teammate`, which that one tells of.
fn bot_wants(bot: Option<&Bot>, a: &Summary, status: Status, for_teammate: bool) -> bool {
    bot.is_none_or(|b| match status {
        Status::Done if a.id == b.agent_id => !for_teammate,
        Status::Done => b.notify_done,
        _ => b.notify_needs,
    })
}

/// Whether a group told to `notify` or not lets a banner show for its bot entering `status`, unless it worked `for_mate`.
fn group_wants(notify: bool, status: Status, for_mate: bool) -> bool {
    notify && !(status == Status::Done && for_mate)
}

pub struct Alerts {
    pub(crate) viewing: Option<Vec<String>>,
    pub(crate) statuses: HashMap<String, Alert>,
    /// The ask each shown banner offers to answer, by agent.
    asks: HashMap<String, String>,
    /// The bots' sessions that just failed, when, and when each may be told of.
    held: HashMap<String, (Instant, Instant)>,
    /// A timer is set for the first hold to end.
    waking: bool,
    /// The bots the user was told wait for their usage limit, which each is told of once.
    limited: HashSet<String>,
    /// The count on the Dock icon.
    pub(crate) badge: Badge,
}

/// "{place}\n{line}", the line cut to `LINE_MAX` characters.
pub fn body(place: &str, line: &str) -> String {
    let mut cut: String = line.chars().take(LINE_MAX).collect();
    if cut.len() < line.len() {
        cut.push('…');
    }
    if place.is_empty() { cut } else { format!("{place}\n{cut}") }
}

fn who(a: &Summary) -> String {
    if a.title.is_empty() { theme::provider_name(&a.provider).to_string() } else { a.title.clone() }
}

/// The banner's second line: the ask, the reply's first paragraph, or the status.
fn line(agents: &Agents, a: &Summary, status: Status) -> String {
    let text = match status {
        Status::NeedsYou => agents.pending.iter().find(|p| p.agent_id == a.id).map(Permission::ask),
        Status::Failed => agents.bots.limited_until(&a.id).map(|at| i18n::tf("Usage limit reached. Goes on at {}", &[&soon(at, now_ms(), &Local)])),
        Status::Done => a.recap.said.split("\n\n").map(|p| p.split_whitespace().collect::<Vec<_>>().join(" ")).find(|p| !p.is_empty()),
        _ => None,
    };
    text.unwrap_or_else(|| status.label().to_string())
}

impl Alerts {
    pub fn new() -> Self {
        Self {
            viewing: None,
            statuses: HashMap::new(),
            asks: HashMap::new(),
            held: HashMap::new(),
            waking: false,
            limited: HashSet::new(),
            badge: Badge::default(),
        }
    }

    /// Takes the agents' new statuses and asks; returns the notifications to show, for the statuses `wanted` lets through.
    /// Sessions on screen get none unless `on_screen`.
    /// Shown ones stay until the user clears them or the agent's next one replaces them, as in Superset.
    pub fn sync(
        &mut self,
        agents: &Agents,
        place: impl Fn(&Summary) -> String,
        wanted: impl Fn(&Summary, Status) -> bool,
        on_screen: bool,
        at: Instant,
    ) -> Vec<Notice> {
        let ask = |id: &str| agents.pending.iter().find(|p| p.agent_id == id).map(|p| p.request_id.clone());
        let quiet = quiet_done(agents);
        let mut now: HashMap<String, Alert> =
            agents.list.iter().filter_map(|a| Some((a.id.clone(), Alert { status: status::alert_status(a, &quiet)?, ask: ask(&a.id) }))).collect();
        self.hold_failed(agents, &mut now, at);
        let viewing = if on_screen { &[] } else { self.viewing.as_deref().unwrap_or_default() };
        let show = status::alerts(&self.statuses, &now, viewing);
        let mut notices = Vec::new();
        let fresh: Vec<String> = show.into_iter().filter(|id| now[id].ask.is_none() || self.asks.get(id) != now[id].ask.as_ref()).collect();
        for id in fresh {
            let Some(a) = agents.get(&id).filter(|a| wanted(a, now[&id].status)) else { continue };
            let Alert { status, ask } = now[&id].clone();
            if status == Status::Failed && agents.bots.limited_until(&id).is_some() && !self.limited.insert(a.bot_id.clone()) {
                continue;
            }
            let title = session_ticket(a, agents).map_or_else(|| who(a), ticket_line);
            match &ask {
                Some(q) => self.asks.insert(id.clone(), q.clone()),
                None => self.asks.remove(&id),
            };
            notices.push(Notice { body: body(&place(a), &line(agents, a, status)), id, title, ask });
        }
        self.statuses = now;
        notices
    }

    /// Leaves a bot's session that just failed as it was in `now` until it is known whether its turn goes on by itself.
    fn hold_failed(&mut self, agents: &Agents, now: &mut HashMap<String, Alert>, at: Instant) {
        let waits = |a: &Summary| agents.bots.limited_until(&a.id).is_some();
        let going = |a: &Summary| waits(a) || matches!(Status::of(a), Some(Status::Working | Status::Failed));
        self.limited.retain(|bot| agents.list.iter().any(|a| a.bot_id == *bot && going(a)));
        let mut held = HashMap::new();
        for a in agents.list.iter().filter(|a| !a.bot_id.is_empty() && !waits(a)) {
            let (Some(alert), Some(was)) = (now.get_mut(&a.id), self.statuses.get(&a.id)) else { continue };
            let (failed, mut ends) = self.held.get(&a.id).copied().unwrap_or((at, at + HOLD));
            if !a.switching.is_empty() {
                ends = (at + HOLD).min(failed + MOVE);
            }
            if alert.status == Status::Failed && was.status != Status::Failed && at < ends {
                *alert = was.clone();
                held.insert(a.id.clone(), (failed, ends));
            }
        }
        self.held = held;
    }

    /// When the first of the sessions held may be told of.
    fn first_hold_ends(&self) -> Option<Instant> {
        self.held.values().map(|(_, ends)| *ends).min()
    }

    /// The ask `agent`'s banner showed, while it is still pending; never a newer one.
    pub fn answerable(&self, agent: &str, pending: &[Permission]) -> Option<&str> {
        self.asks.get(agent).map(String::as_str).filter(|q| pending.iter().any(|p| p.request_id == *q))
    }

    /// Views the live agents in `panes`; returns them when that changed what is viewed.
    pub fn view(&mut self, panes: &[String], agents: &[Summary]) -> Option<Vec<String>> {
        let ids = status::view_set(panes, agents);
        if self.viewing.as_ref() == Some(&ids) {
            return None;
        }
        self.viewing = Some(ids.clone());
        Some(ids)
    }
}

#[derive(Debug, PartialEq)]
pub struct Notice {
    pub id: String,
    pub title: String,
    pub body: String,
    pub ask: Option<String>,
}

impl Notice {
    /// Allow and Deny and stop, on a permission ask only.
    pub fn actions(&self) -> Vec<SystemNotificationAction> {
        let action = |id: &'static str, label: &'static str| SystemNotificationAction { id: id.into(), label: label.into() };
        if self.ask.is_some() { vec![action(ALLOW, "Allow"), action(DENY, "Deny and stop")] } else { Vec::new() }
    }
}

impl Desktop {
    pub(crate) fn on_agents(&mut self, ev: Event, window: &mut Window, cx: &mut Context<Self>) {
        self.on_agents_from(None, ev, window, cx);
    }

    /// An agent event from this Mac's pocketd, or from `host`'s already tagged; a host's hello says nothing of this Mac's pocketd.
    pub(crate) fn on_agents_from(&mut self, host: Option<&str>, ev: Event, window: &mut Window, cx: &mut Context<Self>) {
        let ev = match ev {
            #[cfg(any(feature = "cef", target_os = "windows", target_os = "macos"))]
            Event::Browser(req) => return self.browser_request(req, window, cx),
            #[cfg(not(any(feature = "cef", target_os = "windows", target_os = "macos")))]
            Event::Browser(_) => return,
            Event::Setting(req) => return self.on_setting_request(req, window, cx),
            Event::Setup(setup) => return self.on_project_setup(setup, window, cx),
            Event::Registry(list) => return self.on_registry(host, list, cx),
            Event::WorktreeInspected { request, reply } => return self.on_inspected(request, reply, window, cx),
            Event::WorktreeDeleted { request, reply } => return self.on_deleted(request, reply, cx),
            Event::PortStopped { request, stopped } => return self.on_port_stopped(request, stopped, cx),
            Event::Down => {
                self.agents.apply_from(host, Event::Down);
                cx.notify();
                if host.is_none() {
                    self.fleet.hosts.unreachable();
                }
                #[cfg(any(feature = "cef", target_os = "windows", target_os = "macos"))]
                {
                    self.disconnect_browser(host, cx);
                    self.clear_private(host, cx);
                }
                return;
            }
            ev => ev,
        };
        let Some(ev) = self.on_agent_reply(ev, window, cx) else { return };
        if let Event::Host(host) = &ev
            && let Some(message) = upgrade_toast(self.agents.host.as_ref(), host)
        {
            self.fail(message, cx);
        }
        let connected = matches!(ev, Event::Connected { .. });
        let automations = matches!(ev, Event::Automations { .. });
        let board = matches!(ev, Event::Board { .. });
        let locals = matches!(ev, Event::Locals(_));
        let projects = matches!(ev, Event::Projects(_));
        if let Event::Asked(ask) = &ev {
            self.board_needs_toast(ask, cx);
        }
        if let (Event::Connected { version, .. }, None) = (&ev, host) {
            self.cloud_connected(cx);
            self.terminals.update(cx, |t, cx| {
                t.link.connected(channel::version(), version, channel::is_release(), Instant::now());
                cx.notify();
            });
            if self.terminals.read(cx).link.stale().is_some() {
                self.relaunch_if_replaced(cx);
                cx.spawn(async |this, cx| {
                    cx.background_executor().timer(link::STALE_AFTER).await;
                    // The page is drawn by `Terminals`, which gpui-fast reuses unless it is notified itself.
                    this.update(cx, |d, cx| {
                        d.terminals.update(cx, |_, cx| cx.notify());
                        cx.notify()
                    })
                })
                .detach();
            }
            cx.notify();
            self.pair.update(cx, |p, _| p.lost());
            self.outbox.local.providers();
            // The read at launch fails while an update restarts pocketd, and the next is minutes away.
            self.check_accounts(None, true, cx);
        }
        if connected {
            self.chat_reconnected(cx);
        }
        if let (Event::Connected { .. }, Some(ids)) = (&ev, &self.alerts.viewing) {
            self.outbox.view(ids);
            self.outbox.timelines(ids);
        }
        let exited =
            exited_terminal(&self.agents.list, &ev).filter(|t| self.store.agents.close_on_exit && !self.capturing && !self.terminals.read(cx).killed(t));
        let listed = matches!(ev, Event::Agents(_) | Event::Agent(_)).then(|| self.agents.list.clone());
        let providers = host.is_none() && matches!(ev, Event::Providers { .. });
        let host_providers = host.filter(|_| matches!(ev, Event::Providers { .. }));
        let named = Feed::of(&ev).map(|feed| (feed, feed.read(&self.agents)));
        let delegating = match &ev {
            Event::Delegations { agent, .. } | Event::Delegated { agent, .. } => Some(agent.clone()),
            _ => None,
        };
        if let (true, Some(host)) = (connected, host) {
            // The new-session page reads this to tell a missing CLI from a signed-out one.
            self.outbox.host_providers(host);
        }
        if connected {
            self.renames.connected(host);
            self.bots_relinked(host);
            self.delegated_reconnected(host);
            self.forget_removals(host, cx);
        }
        let bots = match &ev {
            Event::Bot(ev @ (BotEvent::Tidied { .. } | BotEvent::List { .. } | BotEvent::Groups(_) | BotEvent::Folders { .. } | BotEvent::Unsent { .. })) => {
                Some(ev.clone())
            }
            _ => None,
        };
        self.agents.apply_from(host, ev);
        if let Some(ev) = bots {
            self.on_bot(ev, window, cx);
        }
        // After the event is taken in: what this pocketd offers is in it, and the one before may have offered more.
        if connected && host.is_none() {
            self.sim_reconnected();
        }
        #[cfg(any(feature = "cef", target_os = "windows", target_os = "macos"))]
        self.rest_browsers();
        #[cfg(any(feature = "cef", target_os = "windows", target_os = "macos"))]
        if listed.is_some() {
            self.release_closed_browsers(cx);
            self.prune_private(cx);
        }
        self.sync_moves(window, cx);
        if let Some(host) = host_providers {
            self.host_agents_found(host);
        }
        // The hello's caps say whether pocketd makes sandboxes, so this waits for them.
        if connected && host.is_none() {
            for request in self.fleet.sandboxes.state.reconnected() {
                self.retry_sandbox(&request);
            }
            self.sandbox_status();
        }
        if let (Some(before), Some(project)) = (&listed, &self.project)
            && turn_changed(before, &self.agents.list, |cwd| self.project_of(cwd, &self.projects(cx)) == Some(project))
        {
            self.git_refresh.cadence.wake();
        }
        if let Some(before) = &listed {
            let machine = host.map(str::to_owned);
            if self.accounts.claude_usage.get(&machine) == Some(&true) && claude_replied(before, &self.agents.list, host) {
                self.check_accounts(machine, false, cx);
            }
        }
        self.chat_entries_steered(cx);
        if connected {
            self.registry_connected(host);
        }
        if let Some(host) = host.filter(|_| projects) {
            self.projects_listed(host, cx);
        }
        if providers || (host.is_none() && listed.is_some()) {
            self.sync_agent_cli(providers, cx);
        }
        if listed.is_some() {
            self.delegated_listed();
        }
        if let Some(parent) = delegating {
            self.delegated_changed(&parent, window, cx);
        }
        if let Some((feed, before)) = named {
            let trees = &self.worktrees;
            let unnamed = |path: &str| trees.values().flatten().find(|w| w.path == path).map(crate::sidebar::tree_place);
            self.renames.named(feed, host, &before, &feed.read(&self.agents), unnamed, Instant::now());
        }
        if listed.is_some() {
            let agents = &self.agents;
            self.pr.update(cx, |p, cx| p.settle(|id| agents.get(id).and_then(Status::of), cx));
            self.settle_triage(cx);
        }
        for agent in listed.map(|before| gone(&before, &self.agents.list)).unwrap_or_default() {
            self.chat_closed(&agent, window, cx);
        }
        self.ask_main_chats();
        self.let_go_of_chats();
        self.hand_off_creates(cx);
        self.focus_arrived_chat(window, cx);
        self.refresh_chats(cx);
        self.chat_guess(cx);
        if let Some(term) = exited.filter(|t| self.workspaces.read(cx).values().any(|w| w.holds_term(t))) {
            self.close_pane(&term, cx);
        }
        if connected {
            let offered = self.agents.locals_offered_by();
            self.new_form.update(cx, |f, _| f.offer_locals(offered));
        }
        if connected && host.is_none() {
            self.leave_unoffered_automations();
            self.leave_unoffered_bots();
            self.leave_unoffered_board();
            self.reconnect_board_activity(window, cx);
        }
        if locals {
            self.leave_gone_local(cx);
        }
        let agents = &self.agents;
        self.terminals.update(cx, |t, _| t.setups.retain(|term, _| !agents.list.iter().any(|a| &a.terminal_id == term)));
        if automations {
            self.automations_changed(cx);
        }
        if board {
            self.board_received(cx);
            self.board_sent_selection(window, cx);
        }
        self.activity_changed(cx);
        self.sync_alerts(cx);
        self.tell_held(cx);
        self.follow_pushes();
        if !self.capturing {
            self.alerts.badge.show(&self.agents.list, self.store.notifications.badge, &quiet_done(&self.agents));
            self.chime(connected, cx);
        }
        cx.notify();
    }

    /// Handles an event that answers one request or feeds one feature and changes nothing else; gives back the rest.
    fn on_agent_reply(&mut self, ev: Event, window: &mut Window, cx: &mut Context<Self>) -> Option<Event> {
        match ev {
            ev @ (Event::PairCode { .. } | Event::Paired(_) | Event::PairFailed(_)) => self.on_pair(ev, cx),
            Event::Cloud(reply) => self.on_cloud(reply, cx),
            Event::Sandbox(reply) => self.on_sandbox(reply, window, cx),
            Event::Bot(
                ev @ (BotEvent::Created { .. }
                | BotEvent::CreateFailed { .. }
                | BotEvent::GroupNotCreated { .. }
                | BotEvent::Failed(_)
                | BotEvent::Sent(_)
                | BotEvent::Found { .. }
                | BotEvent::Refused { .. }
                | BotEvent::Remembered(_)
                | BotEvent::Memory { .. }
                | BotEvent::Tools { .. }
                | BotEvent::ToolsChanged(_)
                | BotEvent::ToolSaved { .. }
                | BotEvent::ServerTested { .. }
                | BotEvent::MemoryChanged(_)
                | BotEvent::Facts { .. }
                | BotEvent::FactsChanged(_)),
            ) => self.on_bot(ev, window, cx),
            ev @ (Event::Hosts(_) | Event::HostUpdate { .. } | Event::HostProgress { .. } | Event::HostError { .. } | Event::HostDone(_)) => {
                self.on_hosts(ev, window, cx)
            }
            ev @ (Event::Creating { .. } | Event::Progress { .. } | Event::Created { .. } | Event::CreateFailed { .. }) => self.on_launch(ev, window, cx),
            Event::BoardPrepared { request, result } => self.board_prepared(&request, result, window, cx),
            Event::BoardComments { ticket, comments, events } => self.receive_board_comments(&ticket, comments, events, cx),
            Event::BoardCommentFile { name, data } => self.save_board_comment_file(name, data, cx),
            Event::BoardMutation { request, result } => {
                if !self.settle_board_comment(&request, &result, window, cx) {
                    self.board_mutation_settled(&request, result, cx);
                }
            }
            Event::SettingsFailed(message)
            | Event::AutomationError(message)
            | Event::BoardError(message)
            | Event::RegistryFailed(message)
            | Event::MoveFailed(message) => {
                self.fail(message, cx);
                cx.notify();
            }
            Event::ContextPreview { request, preview } => self.context_prepared(&request, preview, window, cx),
            Event::PromptFailed { agent, request, reason } => {
                self.settle_context(&agent, &request, Some(&reason), window, cx);
                self.github.triage.update(cx, |t, cx| t.refused(&request, &reason, window, cx));
                // A chat not yet opened has no send to fail.
                if let Some(v) = self.chats.views.get(&agent) {
                    v.update(cx, |v, _| v.send_failed(&request, &reason));
                }
                cx.notify();
            }
            Event::PromptState { agent, request, state } => {
                if state == agents::PromptState::Taken {
                    self.settle_context(&agent, &request, None, window, cx);
                    self.github.triage.update(cx, |t, _| t.taken(&request));
                }
                if let Some(v) = self.chats.views.get(&agent) {
                    v.update(cx, |v, _| v.prompt_state(&request, state));
                }
                cx.notify();
            }
            Event::InterruptFailed { agent, reason } => {
                if let Some(v) = self.chats.views.get(&agent) {
                    v.update(cx, |v, _| v.stop_refused());
                }
                self.fail(stop_failed(self.agents.get(&agent), &reason), cx);
                cx.notify();
            }
            Event::QueueFailed { agent, reason, text } => {
                // Only pocketd's list says what the queue holds now.
                self.outbox.queue_list(&agent);
                self.agents.queues.refused(&agent);
                if let Some(text) = text {
                    self.chat_add_text(&agent, &text, window, cx);
                }
                self.fail(format!("Couldn't change the queue: {reason}"), cx);
                cx.notify();
            }
            Event::Commands { agent, commands } => {
                self.talk_commands_listed(&agent, &commands, cx);
                self.chats.composer.update(cx, |c, _| c.suggest.listed(agent, commands));
                self.suggest(crate::chat::composer::suggest::Prompt::Chat, cx);
            }
            Event::Skills { provider, account, project, commands } => {
                let key = crate::chat::composer::suggest::launch_key(&provider, &account, &project);
                self.new_form.update(cx, |f, _| f.suggest.listed(key, commands));
                self.suggest(crate::chat::composer::suggest::Prompt::Launch, cx);
            }
            Event::Mcp { agent, servers, auth_url, acted } => {
                if !auth_url.is_empty() {
                    cx.open_url(&auth_url);
                }
                self.chats.composer.update(cx, |c, _| c.suggest.mcp_listed(agent.clone(), servers, &auth_url, acted));
                self.recheck_servers(agent, cx);
                self.suggest(crate::chat::composer::suggest::Prompt::Chat, cx);
            }
            Event::McpActFailed { agent, reason } => {
                self.chats.composer.update(cx, |c, _| c.suggest.mcp_act_failed(&agent));
                // The servers may have moved on from what the rows show, as when a sign-in ended.
                self.outbox.mcp(&agent);
                self.fail(reason, cx);
                cx.notify();
            }
            Event::Btw { request, answer } => self.chat_btw_answered(&request, answer, cx),
            Event::RewindPreview { agent, preview } => match preview {
                Ok(preview) => {
                    let seq = preview.item_seq;
                    let resend = self.resend_for(&agent, seq).is_some();
                    if resend && !crate::chat::resend::asks_first(&preview) {
                        self.rewind(&agent, seq, false);
                    } else if resend {
                        self.arrive(Confirm::Rewind { agent, seq, preview: Some(preview), resend }, cx);
                    } else {
                        self.confirm.update(cx, |c, _| c.previewed(&agent, preview));
                    }
                }
                Err(message) => {
                    self.chat_resend_dropped(&agent, window, cx);
                    if matches!(self.confirm.read(cx).kind(), Some(Confirm::Rewind { agent: a, .. }) if *a == agent) {
                        self.close_overlay(window, cx);
                    }
                    self.fail(message, cx);
                }
            },
            Event::Rewound { agent, rewound } => {
                match &rewound {
                    Ok(r) => {
                        if !self.chat_resend(&agent, cx) {
                            self.chat_take_back(&agent, &r.prompt, window, cx);
                        }
                    }
                    Err(message) => {
                        self.chat_resend_dropped(&agent, window, cx);
                        self.fail(message.clone(), cx);
                    }
                }
                cx.notify();
                return Some(Event::Rewound { agent, rewound });
            }
            Event::Suggestion { request, text } => self.chat_guessed(&request, text, cx),
            Event::RemoteControl { agent, url } => self.chat_remote_controlled(agent, url, cx),
            Event::NamingFailed(_) => {
                self.fail("Couldn't name the session from its prompt", cx);
                cx.notify();
            }
            Event::SimOpened(url) => self.sim_opened(url, window, cx),
            Event::RetitleFailed(reason) => {
                self.fail(format!("Couldn't regenerate the title: {reason}"), cx);
                cx.notify();
            }
            ev => return Some(ev),
        }
        None
    }

    /// "{project} · {worktree}" for the Local or worktree the agent's terminal belongs to; empty outside every project.
    pub(crate) fn alert_place(&self, a: &Summary, cx: &App) -> String {
        let projects = self.projects(cx);
        let Some(info) = self.terminals.read(cx).sessions.get(&a.terminal_id).map(|s| &s.info) else { return String::new() };
        match (self.agent_project(a, &info.cwd, &projects), self.place_of(info, cx)) {
            (Some(project), Some(tree)) => format!("{} · {}", self.repo_name(project), self.place_name(&tree)),
            _ => String::new(),
        }
    }

    /// Syncs again as each hold ends, for no message comes then.
    fn tell_held(&mut self, cx: &mut Context<Self>) {
        let Some(ends) = self.alerts.first_hold_ends().filter(|_| !self.alerts.waking) else { return };
        self.alerts.waking = true;
        cx.spawn(async move |this, cx| {
            cx.background_executor().timer(ends.saturating_duration_since(Instant::now())).await;
            this.update(cx, |d, cx| {
                d.alerts.waking = false;
                d.sync_alerts(cx);
                d.tell_held(cx);
            })
            .ok();
        })
        .detach();
    }

    fn sync_alerts(&mut self, cx: &mut App) {
        let mut alerts = std::mem::replace(&mut self.alerts, Alerts::new());
        let n = self.store.notifications;
        let show = alerts.sync(
            &self.agents,
            |a| self.alert_place(a, cx),
            |a, s| {
                let bots = &self.agents.bots;
                if let Some(g) = bots.group_of(&a.id) {
                    let for_mate = bots.chat(&g.id).is_some_and(|c| c.worked_for_mate(&a.bot_id));
                    return !self.capturing && wants_banner(n, s) && group_wants(g.notify, s, for_mate);
                }
                let for_teammate = bots.chat(&a.bot_id).is_some_and(Chat::worked_for_teammate);
                !self.capturing && wants_banner(n, s) && bot_wants(bots.get(&a.bot_id), a, s, for_teammate)
            },
            n.on_screen,
            Instant::now(),
        );
        self.alerts = alerts;
        self.sync_island(&show, cx);
        for n in show {
            let actions = n.actions();
            cx.show_system_notification(SystemNotification { tag: n.id.into(), title: n.title.into(), body: n.body.into(), actions });
        }
    }

    /// Answers the ask `agent`'s banner showed, if it is still pending, and takes the banner down.
    pub(crate) fn answer_banner(&mut self, agent: &str, action: &str, cx: &mut App) {
        let decision = match action {
            ALLOW => Decision::Allow,
            DENY => Decision::Deny,
            _ => return,
        };
        if let Some(ask) = self.alerts.answerable(agent, &self.agents.pending) {
            self.outbox.resolve(ask, decision);
        }
        cx.dismiss_system_notification(agent).detach();
    }

    /// The agent's pending permission a card can answer: a question needs its dialog, and observing answers nothing.
    pub(crate) fn card_ask(&self, agent: &str) -> Option<&Permission> {
        self.agents.pending.iter().find(|p| p.agent_id == agent).filter(|p| p.questions().is_empty() && !self.agents.observe_only())
    }

    /// Answers the ask the button was drawn for, never one that has replaced it since.
    pub(crate) fn answer_pending(&mut self, request: &str, decision: Decision, cx: &mut Context<Self>) {
        if self.agents.pending.iter().any(|p| p.request_id == request) {
            self.outbox.resolve(request, decision);
        }
        cx.notify();
    }

    /// The terminals on screen: those of the tabs the drawn panes show.
    fn visible_panes(&mut self, cx: &mut App) -> Vec<String> {
        if self.screen == Screen::Bots {
            return self.bots_terms();
        }
        let Some(tree) = self.place(cx).filter(|_| self.screen == Screen::Sessions) else { return Vec::new() };
        let shown: Vec<String> =
            self.workspace(&tree, cx, |w| w.shown().into_iter().filter_map(|(_, t)| if let Tab::Term(id) = t { Some(id.clone()) } else { None }).collect());
        shown.iter().map(|id| self.delegated_term(id)).collect()
    }

    pub(crate) fn sync_view(&mut self, window: &Window, cx: &mut App) {
        let active = window.is_window_active() || self.capturing;
        let panes = if active { self.visible_panes(cx) } else { Vec::new() };
        if let Some(ids) = self.alerts.view(&panes, &self.agents.list) {
            self.outbox.view(&ids);
            // A bot's chat has messages of its own.
            if self.screen != Screen::Bots {
                self.outbox.timelines(&ids);
            }
            self.delegated_ask(ids);
            self.sync_alerts(cx);
        }
    }
}

/// The terminal whose agent `ev` says exited, if this window knew it; not one whose restore failed, so its error stays readable.
pub(crate) fn exited_terminal(list: &[Summary], ev: &Event) -> Option<String> {
    let Event::Agent(a) = ev else { return None };
    let known = list.iter().find(|x| x.id == a.id)?;
    (a.status == "closed" && known.restore != "failed").then(|| known.terminal_id.clone())
}

fn claude_replied(before: &[Summary], after: &[Summary], host: Option<&str>) -> bool {
    after.iter().any(|a| {
        a.provider == "claude"
            && hosts::session::untag(&a.id).0 == host
            && matches!(a.status.as_str(), "idle" | "done")
            && before.iter().any(|b| b.id == a.id && b.status != a.status)
    })
}

fn turn_changed(before: &[Summary], after: &[Summary], in_project: impl Fn(&str) -> bool) -> bool {
    let started_or_moved = after.iter().any(|a| before.iter().find(|b| b.id == a.id).is_none_or(|b| Status::of(b) != Status::of(a)) && in_project(&a.cwd));
    started_or_moved || before.iter().any(|b| !after.iter().any(|a| a.id == b.id) && in_project(&b.cwd))
}

/// The agents `before` held that `after` doesn't: closed, or left out of a host's full list after a reconnect.
fn gone(before: &[Summary], after: &[Summary]) -> Vec<String> {
    before.iter().filter(|a| !after.iter().any(|x| x.id == a.id)).map(|a| a.id.clone()).collect()
}

/// The toast for a stop pocketd refused or never got.
fn stop_failed(a: Option<&Summary>, reason: &str) -> String {
    let who = a.map_or_else(|| "the session".to_string(), who);
    format!("Couldn't stop {who}: {reason}")
}

/// The toast for a failed pocketd upgrade, once per version it failed on.
pub(crate) fn upgrade_toast(prev: Option<&Host>, next: &Host) -> Option<String> {
    let failed = &next.upgrade_failed;
    (!failed.is_empty() && prev.is_none_or(|p| &p.upgrade_failed != failed))
        .then(|| format!("Couldn't update pocketd to {failed}. The current one keeps going."))
}

#[cfg(test)]
mod tests {
    use super::{
        ALLOW, Alerts, DENY, HOLD, MOVE, Notice, body, bot_wants, claude_replied, exited_terminal, gone, group_wants, stop_failed, turn_changed, upgrade_toast,
        wants_banner,
    };
    use crate::status::Status;
    use agents::bots::{Bot, BotEvent, Thread};
    use agents::{Agents, Event, Host, Permission, Summary};
    use std::time::{Duration, Instant};
    use store::Notifications;

    fn agent(id: &str, status: &str) -> Summary {
        Summary { id: id.into(), terminal_id: format!("t-{id}"), title: id.to_uppercase(), status: status.into(), attached: true, ..Default::default() }
    }

    #[test]
    fn a_groups_bot_tells_what_it_did_for_the_user_and_whatever_it_needs() {
        assert!(group_wants(true, Status::Done, false) && !group_wants(true, Status::Done, true));
        assert!(group_wants(true, Status::NeedsYou, true) && !group_wants(false, Status::NeedsYou, false));
    }

    #[test]
    fn a_bots_settings_silence_its_threads_and_leave_other_sessions_alone() {
        let bot = agents::bots::Bot { agent_id: "main".into(), notify_needs: true, notify_done: false, ..Default::default() };
        let says = |id: &str, s| bot_wants(Some(&bot), &agent(id, ""), s, false);
        assert_eq!([says("t", Status::NeedsYou), says("t", Status::Done), says("main", Status::Done)], [true, false, true]);
        let mute = agents::bots::Bot { notify_needs: false, ..bot.clone() };
        assert!(!bot_wants(Some(&mute), &agent("t", ""), Status::NeedsYou, false));
        assert!(!bot_wants(Some(&bot), &agent("main", ""), Status::Done, true));
        assert!(bot_wants(None, &agent("x", ""), Status::Done, false));
    }

    #[test]
    fn an_agent_a_full_list_leaves_out_is_gone_like_a_closed_one() {
        let before = [agent("a", "working"), agent("b", "idle"), Summary { title: String::new(), provider: "codex".into(), ..agent("c", "idle") }];
        let mut after = Agents { list: before.to_vec(), ..Default::default() };
        after.apply_from(None, Event::Agents(vec![agent("b", "idle")]));
        assert_eq!(gone(&before, &after.list), ["a", "c"]);
        after.apply_from(None, Event::Agent(Box::new(agent("b", "closed"))));
        assert_eq!(gone(&before[1..2], &after.list), ["b"]);
    }

    #[test]
    fn only_a_claude_reply_on_this_machine_reads_its_account_again() {
        let chat = |status| Summary { provider: "claude".into(), ..agent("box/a", status) };
        let before = [chat("working")];
        let after = [chat("idle")];
        assert!(claude_replied(&before, &after, Some("box")));
        assert!(!claude_replied(&before, &after, None));
        assert!(!claude_replied(&after, &before, Some("box")));
        assert!(!claude_replied(&after, &after, Some("box")));
        assert!(!claude_replied(&before, &[Summary { provider: "codex".into(), ..chat("idle") }], Some("box")));
    }

    #[test]
    fn a_turn_starting_or_ending_in_the_project_is_a_change_but_a_push_that_leaves_status_alone_is_not() {
        let in_app = |cwd: &str| cwd.starts_with("/app");
        let at = |id: &str, status: &str, cwd: &str| Summary { cwd: cwd.into(), ..agent(id, status) };
        let before = [at("a", "idle", "/app"), at("b", "working", "/other")];
        let titled = Summary { title: "renamed".into(), ..at("a", "idle", "/app") };
        assert!(!turn_changed(&before, &[titled, before[1].clone()], in_app));
        assert!(turn_changed(&before, &[at("a", "working", "/app"), before[1].clone()], in_app));
        assert!(turn_changed(&before, &[at("a", "idle", "/app"), at("b", "idle", "/other")], |_| true));
        assert!(!turn_changed(&before, &[at("a", "idle", "/app"), at("b", "idle", "/other")], in_app));
        assert!(turn_changed(&before, &[before[0].clone(), before[1].clone(), at("c", "working", "/app")], in_app));
        assert!(turn_changed(&before, &[before[1].clone()], in_app));
        assert!(!turn_changed(&before, &[before[0].clone()], in_app));
    }

    #[test]
    fn an_agent_that_exits_names_its_terminal_unless_its_restore_failed() {
        let failed = Summary { restore: "failed".into(), ..agent("b", "idle") };
        let list = [agent("a", "working"), failed];
        assert_eq!(exited_terminal(&list, &Event::Agent(Box::new(agent("a", "closed")))).as_deref(), Some("t-a"));
        assert_eq!(exited_terminal(&list, &Event::Agent(Box::new(agent("b", "closed")))), None);
        assert_eq!(exited_terminal(&list, &Event::Agent(Box::new(agent("c", "closed")))), None);
        assert_eq!(exited_terminal(&list, &Event::Agent(Box::new(agent("a", "done")))), None);
    }

    fn sync(alerts: &mut Alerts, list: &[Summary], quiet: bool) -> Vec<Notice> {
        asking(alerts, list, &[], quiet)
    }

    fn asking(alerts: &mut Alerts, list: &[Summary], asks: &[(&str, &str)], quiet: bool) -> Vec<Notice> {
        let pending = asks
            .iter()
            .map(|(agent, q)| Permission { request_id: q.to_string(), agent_id: agent.to_string(), tool_name: "Bash".into(), ..Default::default() })
            .collect();
        alerts.sync(&Agents { list: list.to_vec(), pending, ..Default::default() }, |a| format!("app · {}", a.id), |_, _| !quiet, false, Instant::now())
    }

    fn notice(id: &str, line: &str, ask: Option<&str>) -> Notice {
        Notice { id: id.into(), title: id.to_uppercase(), body: format!("app · {id}\n{line}"), ask: ask.map(String::from) }
    }

    #[test]
    fn a_done_banner_reads_the_first_paragraph_of_the_summarys_recap() {
        let mut alerts = Alerts::new();
        sync(&mut alerts, &[agent("a", "working")], false);
        let mut done = agent("a", "done");
        done.recap.said = "Tagged\nv2.\n\nThe tests pass.".into();
        assert_eq!(sync(&mut alerts, &[done], false), vec![notice("a", "Tagged v2.", None)]);
    }

    #[test]
    fn an_agent_that_starts_waiting_notifies_once() {
        let mut alerts = Alerts::new();
        sync(&mut alerts, &[agent("a", "working")], false);
        let first = sync(&mut alerts, &[agent("a", "needsYou")], false);
        let again = sync(&mut alerts, &[agent("a", "needsYou")], false);
        assert_eq!((first, again), (vec![notice("a", "Needs you", None)], vec![]));
    }

    fn of_bot(id: &str, status: &str) -> Summary {
        Summary { bot_id: "scout".into(), failed: status == "failed", ..agent(id, if status == "failed" { "done" } else { status }) }
    }

    /// The sessions of Scout as they are now, its main chat `main` and the thread `t` waiting for the usage limit until then.
    fn scout(list: &[Summary], main: i64, t: i64) -> Agents {
        let mut agents = Agents { list: list.to_vec(), ..Default::default() };
        let bots = vec![Bot { id: "scout".into(), agent_id: "main".into(), limited_until: main, ..Default::default() }];
        let threads = vec![Thread { id: "bt".into(), bot_id: "scout".into(), agent_id: "t".into(), limited_until: t, ..Default::default() }];
        agents.apply_from(None, Event::Bot(BotEvent::List { bots, threads }));
        agents
    }

    #[test]
    fn a_bots_failed_turn_is_told_of_once_it_is_known_not_to_go_on_by_itself() {
        let (mut alerts, start) = (Alerts::new(), Instant::now());
        let mut at =
            |list: &[Summary], after: Duration| alerts.sync(&scout(list, 0, 0), |a| format!("app · {}", a.id), |_, _| true, false, start + after).len();
        assert_eq!(at(&[of_bot("main", "working")], Duration::ZERO), 0);
        let failed = [of_bot("main", "failed")];
        assert_eq!([at(&failed, Duration::ZERO), at(&failed, HOLD / 2), at(&failed, HOLD), at(&failed, HOLD * 2)], [0, 0, 1, 0]);
    }

    #[test]
    fn a_bot_moving_to_another_account_is_not_told_of_as_failed_however_long_that_takes() {
        let (mut alerts, start) = (Alerts::new(), Instant::now());
        let mut at = |a: Summary, after: Duration| {
            let told = alerts.sync(&scout(&[a], 0, 0), |_| String::new(), |_, _| true, false, start + after).len();
            (told, alerts.first_hold_ends().map(|ends| ends - start))
        };
        let moving = || Summary { switching: "work".into(), ..of_bot("main", "failed") };
        assert_eq!(at(of_bot("main", "working"), Duration::ZERO), (0, None));
        assert_eq!(at(moving(), Duration::ZERO), (0, Some(HOLD)));
        assert_eq!(at(moving(), HOLD * 3), (0, Some(HOLD * 4)));
        assert_eq!(at(of_bot("main", "failed"), HOLD * 3), (0, Some(HOLD * 4)));
        assert_eq!(at(of_bot("main", "failed"), HOLD * 4), (1, None), "it never moved");
    }

    #[test]
    fn a_bot_that_never_gets_to_the_other_account_is_told_of_as_failed_in_the_end() {
        let (mut alerts, start) = (Alerts::new(), Instant::now());
        let mut at = |status: &str, after: Duration| {
            let bot = Summary { switching: "work".into(), ..of_bot("main", status) };
            alerts.sync(&scout(&[bot], 0, 0), |_| String::new(), |_, _| true, false, start + after).len()
        };
        assert_eq!([at("working", Duration::ZERO), at("failed", Duration::ZERO), at("failed", MOVE - HOLD / 2), at("failed", MOVE)], [0, 0, 0, 1]);
    }

    #[test]
    fn a_bot_at_its_usage_limit_is_told_of_once_for_all_its_work_until_it_has_gone_on() {
        let (mut alerts, now) = (Alerts::new(), Instant::now());
        let mut at = |main: &str, t: &str, limits: (i64, i64)| {
            let agents = scout(&[of_bot("main", main), of_bot("t", t)], limits.0, limits.1);
            alerts.sync(&agents, |_| String::new(), |_, s| s == Status::Failed, false, now).into_iter().map(|n| n.body).collect::<Vec<_>>()
        };
        assert!(at("working", "working", (0, 0)).is_empty());
        let told = at("failed", "working", (9, 0));
        assert!(told.len() == 1 && told[0].starts_with("Usage limit reached. Goes on at "), "{told:?}");
        assert!(at("failed", "failed", (9, 9)).is_empty(), "another of its sessions");
        assert!(at("working", "failed", (0, 9)).is_empty() && at("failed", "failed", (9, 9)).is_empty(), "refused again");
        assert!(at("done", "done", (0, 0)).is_empty() && at("working", "done", (0, 0)).is_empty());
        assert_eq!(at("failed", "done", (9, 0)).len(), 1, "the next limit");
    }

    #[test]
    fn viewing_an_agents_pane_marks_it_seen_instead_of_notifying() {
        let mut alerts = Alerts::new();
        sync(&mut alerts, &[agent("a", "working")], false);
        let list = [agent("a", "done")];
        let viewed = alerts.view(&["t-a".into()], &list);
        let show = sync(&mut alerts, &list, false);
        assert_eq!((viewed, show), (Some(vec!["a".to_string()]), vec![]));
    }

    #[test]
    fn with_on_screen_alerts_on_a_session_in_view_notifies_too() {
        let mut alerts = Alerts::new();
        let list = [agent("a", "working")];
        alerts.view(&["t-a".into()], &list);
        alerts.sync(&Agents { list: list.to_vec(), ..Default::default() }, |a| format!("app · {}", a.id), |_, _| true, true, Instant::now());
        let show =
            alerts.sync(&Agents { list: vec![agent("a", "done")], ..Default::default() }, |a| format!("app · {}", a.id), |_, _| true, true, Instant::now());
        assert_eq!(show, vec![notice("a", "Done", None)]);
    }

    #[test]
    fn each_status_banner_follows_its_own_switch_and_the_master_one() {
        let n = Notifications { failed: false, ..Notifications::default() };
        assert_eq!([Status::NeedsYou, Status::Failed, Status::Done, Status::Working].map(|s| wants_banner(n, s)), [true, false, true, false]);
        let off = Notifications { banners: false, ..Notifications::default() };
        assert!(!wants_banner(off, Status::NeedsYou));
    }

    #[test]
    fn an_agent_notifies_once_its_pane_leaves_the_view() {
        let mut alerts = Alerts::new();
        alerts.view(&["t-a".into()], &[agent("a", "working")]);
        sync(&mut alerts, &[agent("a", "working")], false);
        let viewed = alerts.view(&[], &[agent("a", "working")]);
        let show = sync(&mut alerts, &[agent("a", "done")], false);
        assert_eq!((viewed, show), (Some(vec![]), vec![notice("a", "Done", None)]));
    }

    #[test]
    fn an_unchanged_view_is_not_reported_again() {
        let mut alerts = Alerts::new();
        let panes = ["t-a".to_string(), "t-gone".into()];
        let first = alerts.view(&panes, &[agent("a", "working")]);
        let again = alerts.view(&panes, &[agent("a", "done")]);
        assert_eq!((first, again), (Some(vec!["a".to_string()]), None));
    }

    #[test]
    fn a_quiet_sync_shows_nothing_and_does_not_show_it_later() {
        let mut alerts = Alerts::new();
        sync(&mut alerts, &[agent("a", "working")], true);
        let quiet = sync(&mut alerts, &[agent("a", "done")], true);
        let later = sync(&mut alerts, &[agent("a", "done")], false);
        assert_eq!((quiet, later), (vec![], vec![]));
    }

    #[test]
    fn only_a_permission_ask_offers_allow_and_deny() {
        let mut alerts = Alerts::new();
        sync(&mut alerts, &[agent("a", "working"), agent("b", "working")], false);
        let shown = asking(&mut alerts, &[agent("a", "needsYou"), agent("b", "done")], &[("a", "q1")], false);
        let actions: Vec<Vec<(String, String)>> =
            shown.iter().map(|n| n.actions().into_iter().map(|x| (x.id.to_string(), x.label.to_string())).collect()).collect();
        let allow_deny = vec![(ALLOW.to_string(), "Allow".to_string()), (DENY.to_string(), "Deny and stop".to_string())];
        let mut got: Vec<_> = shown.iter().map(|n| n.id.as_str()).zip(actions).collect();
        got.sort();
        assert_eq!(got, vec![("a", allow_deny), ("b", vec![])]);
    }

    #[test]
    fn body_is_place_then_the_ask_cut_to_240() {
        let long = "é".repeat(300);
        assert_eq!(body("app · main", "Wants to run ls"), "app · main\nWants to run ls");
        assert_eq!(body("app · main", &long), format!("app · main\n{}…", "é".repeat(240)));
        assert_eq!(body("", "Done"), "Done");
    }

    #[test]
    fn an_ask_replayed_after_a_reconnect_does_not_notify_again() {
        let mut alerts = Alerts::new();
        sync(&mut alerts, &[agent("a", "working")], false);
        let first = asking(&mut alerts, &[agent("a", "needsYou")], &[("a", "q1")], false);
        asking(&mut alerts, &[agent("a", "needsYou")], &[], false);
        let replayed = asking(&mut alerts, &[agent("a", "needsYou")], &[("a", "q1")], false);
        let fresh = asking(&mut alerts, &[agent("a", "needsYou")], &[("a", "q2")], false);
        assert_eq!((first.len(), replayed, fresh.len()), (1, vec![], 1));
    }

    #[test]
    fn a_banner_never_answers_a_newer_ask() {
        let mut alerts = Alerts::new();
        sync(&mut alerts, &[agent("a", "working")], false);
        let shown = asking(&mut alerts, &[agent("a", "needsYou")], &[("a", "q1")], false);
        assert_eq!(shown, vec![notice("a", "Wants to use Bash", Some("q1"))]);
        let q = |id: &str| Permission { request_id: id.into(), agent_id: "a".into(), ..Default::default() };
        assert_eq!(alerts.answerable("a", &[q("q1")]), Some("q1"));
        assert_eq!(alerts.answerable("a", &[q("q2")]), None);
        assert_eq!(alerts.answerable("b", &[q("q1")]), None);
    }

    #[test]
    fn a_refused_stop_names_the_session_and_why() {
        let a = agent("a", "working");
        assert_eq!(stop_failed(Some(&a), "This session is still resuming"), "Couldn't stop A: This session is still resuming");
        let untitled = Summary { title: String::new(), provider: "codex".into(), ..agent("b", "working") };
        assert_eq!(stop_failed(Some(&untitled), "Agent is no longer in the foreground"), "Couldn't stop Codex: Agent is no longer in the foreground");
        assert_eq!(stop_failed(None, "Agent not found"), "Couldn't stop the session: Agent not found");
    }

    #[test]
    fn an_upgrade_that_fails_shows_one_toast() {
        let failed = Host { upgrade_failed: "1.2.0".into(), ..Default::default() };
        let first = upgrade_toast(Some(&Host::default()), &failed);
        let again = upgrade_toast(Some(&failed), &failed);
        assert_eq!((first.is_some(), again), (true, None));
    }

    #[test]
    fn a_host_change_without_a_failed_upgrade_shows_no_toast() {
        assert_eq!(upgrade_toast(None, &Host { tailnet: true, ..Default::default() }), None);
    }
}
