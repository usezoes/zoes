#[cfg(test)]
#[macro_use]
mod golden;

pub mod app_settings;
pub mod automations;
pub mod bot_chat;
pub mod bot_tools;
pub mod bots;
pub mod browser;
pub mod catalogs;
pub mod chat_handoff;
pub mod checkpoints;
pub mod cloud;
pub mod credential;
pub mod delegations;
pub mod direct;
pub mod folders;
pub mod groups;
pub mod host_links;
pub mod hosts;
pub mod locals;
pub mod machine_policy;
pub mod moves;
pub mod ports;
pub mod providers;
pub mod queue;
pub mod registry;
pub mod sandbox;
pub mod setup;
mod sim;
pub mod tickets;
pub mod updates;
pub mod workspace;
pub mod worktrees;

mod ask;
mod caps;
mod event;
mod ids;
mod items;
mod link;
mod linklog;
mod offered;
mod outbox;
mod resend;
mod summary;
mod timelines;

pub use ask::{Choice, Permission, PermissionOption, Question};
pub use event::{Event, Host, OUTDATED, coalesce};
pub use ids::request_id;
pub use items::{Call, DeliveredPr, Detail, DiffLine, FileDiff, Item};
pub use link::{Peer, connect, connect_with};
pub use linklog::LinkLog;
pub use offered::{Command, McpAction, McpServer, McpStatus};
pub use outbox::{Decision, Outbox};
pub use resend::PromptState;
pub use summary::{Goal, GoalStatus, ListedModel, ModelSetting, Recap, Summary, model_label, model_name};

use automations::Automations;
use caps::{
    ACCESS_CAP, AUTOMATIONS_CAP, BOARD_CAP, BOTS_CAP, CLOUD_CAP, FORK_CAP, HOSTS_CAP, LOCALS_CAP, NAMES_CAP, OPEN_CAP, ORCHESTRATOR_CAP, PAIR_CAP,
    REGISTRY_CAP, REMOTE_CONTROL_STATE_CAP, RETITLE_CAP, SANDBOX_CAP, SETTINGS_CAP, SIM_CAP, SUGGEST_CAP, WORKTREES_CAP,
};
use delegations::Delegations;
#[cfg(test)]
use event::Frame;
use locals::Local;
use providers::ProviderInfo;
use queue::Queues;
use std::collections::{HashMap, HashSet};
use std::hash::{Hash, Hasher};
use std::sync::Arc;
use tickets::Board;

#[derive(Default)]
pub struct Agents {
    pub host_links: Option<Vec<host_links::Link>>,
    pub moves: HashMap<String, moves::Move>,
    pub machine_tasks: HashMap<String, machine_policy::Tasks>,
    pub machine_policies: HashMap<String, machine_policy::Policy>,
    pub list: Vec<Summary>,
    pub timelines: HashMap<String, Vec<Item>>,
    /// Two observations with the same token have identical items before the last.
    /// Each view keeps its own token, so skipped revisions are safe.
    pub timeline_prefixes: HashMap<String, Arc<()>>,
    /// The agents whose newest page came: a timeline held with no page behind it holds only what streamed in.
    pub loaded: HashSet<String>,
    /// Bumped each time an agent's timeline takes items, so views refold only when it moved.
    pub revisions: HashMap<String, u64>,
    pub pending: Vec<Permission>,
    /// `None` until pocketd reports it, and again after each reconnect.
    pub host: Option<Host>,
    pub scopes: Vec<String>,
    /// What each provider takes, from `agent.providers`.
    pub providers: Vec<ProviderInfo>,
    /// What each host's pocketd says of its agents, by the host's id, read while the Add a machine sheet lists them.
    pub host_providers: HashMap<String, Vec<ProviderInfo>>,
    /// Capabilities from each pocketd's latest hello, by host id ("" for this Mac).
    /// An absent entry means we haven't heard from the machine yet.
    pub machine_caps: HashMap<String, HashSet<String>>,
    /// Hosts whose pocketd dropped its channel and hasn't said hello since; the SSH link can still be up.
    pub down: HashSet<String>,
    /// Worktree display names by path, from `worktree.names`.
    pub names: HashMap<String, String>,
    /// The Locals the user added, in the order they were made, from each pocketd's `local.list`; a host's carry its tagged ids.
    pub locals: Vec<Local>,
    /// pocketd's build from `hello.ok`: the release tag, or a VCS stamp in dev.
    pub version: String,
    pub automations: Arc<Automations>,
    pub board: Arc<Board>,
    pub delegations: Delegations,
    pub queues: Queues,
    /// Each chat's turns, from its pocketd's `checkpoint.list` and `checkpoint.update`.
    pub checkpoints: checkpoints::Checkpoints,
    /// Chats asked to go back to before the prompt at this item seq: the reset the rewind brings cuts their items there
    /// rather than dropping them all, so the transcript doesn't blank and refill.
    pub rewinding: HashMap<String, i64>,
    /// The worktrees each project lists on the sidebar, by the project's key, from its pocketd's `project.list`.
    pub projects: HashMap<String, Vec<worktrees::Tree>>,
    pub bots: bots::Bots,
    /// What listens under each pocketd's terminals, this Mac's as "" and a host's by its id, from its `ports.list`.
    pub ports: HashMap<String, Vec<ports::Port>>,
}

impl Agents {
    /// Whether the pocketd on `machine` ("" for this Mac) answers `cap`.
    pub fn machine_can(&self, machine: &str, cap: &str) -> bool {
        self.machine_caps.get(machine).is_some_and(|caps| caps.contains(cap))
    }

    fn local_can(&self, cap: &str) -> bool {
        self.machine_can("", cap)
    }

    fn agent_can(&self, agent: &str, cap: &str) -> bool {
        self.machine_can(host_of_id(agent).unwrap_or_default(), cap)
    }

    fn missing_cap(&self, host: Option<&str>, cap: &str) -> bool {
        self.machine_caps.get(host.unwrap_or_default()).is_some_and(|caps| !caps.contains(cap))
    }

    pub fn get(&self, id: &str) -> Option<&Summary> {
        self.list.iter().find(|a| a.id == id)
    }

    pub fn revision(&self, id: &str) -> u64 {
        self.revisions.get(id).copied().unwrap_or_default()
    }

    pub fn in_terminal(&self, terminal: &str) -> Option<&Summary> {
        self.list.iter().find(|a| a.terminal_id == terminal)
    }

    /// pocketd's word on provider `id`, else what this build knows.
    pub fn provider_info(&self, id: &str) -> &ProviderInfo {
        self.providers.iter().find(|p| p.id == id).unwrap_or_else(|| providers::builtin_info(id))
    }

    /// Whether host `id`'s pocketd finds agent `provider`; none until the host has said.
    pub fn host_has(&self, id: &str, provider: &str) -> Option<bool> {
        self.host_providers.get(id).map(|list| list.iter().any(|p| p.id == provider && p.available))
    }

    pub fn apply(&mut self, ev: Event) {
        self.apply_from(None, ev);
    }

    /// Drops all that host `source` sent, once it's taken off this Mac.
    pub fn forget(&mut self, source: &str) {
        self.apply_from(Some(source), Event::Agents(Vec::new()));
        self.clear_connection(Some(source));
        self.machine_caps.remove(source);
        self.down.remove(source);
        self.apply_from(Some(source), Event::Projects(Vec::new()));
        self.apply_from(Some(source), Event::Automations { automations: Vec::new(), runs: Vec::new() });
        self.host_providers.remove(source);
        self.timeline_prefixes.retain(|id, _| host_of_id(id) != Some(source));
        self.timelines.retain(|id, _| host_of_id(id) != Some(source));
        self.loaded.retain(|id| host_of_id(id) != Some(source));
        self.delegations.forget(source);
        self.queues.forget(source);
        self.bots.drop_from(source);
    }

    fn clear_connection(&mut self, source: Option<&str>) {
        self.pending.retain(|p| host_of_id(&p.request_id) != source);
        self.names.retain(|path, _| host_of_path(path) != source);
        self.locals.retain(|l| host_of_id(&l.id) != source);
        self.checkpoints.reconnected(source);
    }

    /// Applies an event, already tagged, from this Mac's pocketd (`None`) or host `source`'s:
    /// what one pocketd sends whole replaces only its own share.
    pub fn apply_from(&mut self, source: Option<&str>, ev: Event) {
        let mine = |id: &str| host_of_id(id) == source;
        let my_name = |path: &str| host_of_path(path) == source;
        let lineage = matches!(ev, Event::Agents(_) | Event::Agent(_) | Event::Delegations { .. } | Event::Delegated { .. });
        match ev {
            Event::Moves(moves) => {
                if source.is_none() {
                    self.moves = moves.into_iter().map(|m| (m.request_id.clone(), m)).collect();
                }
            }
            Event::Moved(m) => {
                if source.is_none() {
                    self.moves.insert(m.request_id.clone(), m);
                }
            }
            Event::HostLinks(links) => {
                if source.is_none() {
                    self.host_links = Some(links);
                }
            }
            Event::MachineTasks(items) => {
                if source.is_none() {
                    self.machine_tasks.extend(items.into_iter().map(|p| (p.machine_id.clone(), p)));
                }
            }
            Event::MachinePolicies(policies) => {
                if source.is_none() {
                    self.machine_policies = policies.into_iter().map(|p| (p.machine_id.clone(), p)).collect();
                }
            }
            Event::Agents(list) => {
                list.iter().for_each(|a| self.drop_if_reset(a));
                self.list.retain(|a| !mine(&a.id));
                self.list.extend(list);
            }
            Event::Agent(a) if a.status == "closed" => self.list.retain(|x| x.id != a.id),
            Event::Agent(a) => {
                self.drop_if_reset(&a);
                match self.list.iter_mut().find(|x| x.id == a.id) {
                    Some(x) => *x = *a,
                    None => self.list.push(*a),
                }
            }
            Event::Items(id, mut items) => {
                // The link may coalesce several versions of the same draft.
                // The final one wins, just as it does in upsert. Equal seq
                // means the stable sort would leave the other items untouched.
                if let Some(last) = self.timelines.get_mut(&id).and_then(|t| t.last_mut())
                    && let Some(new) = items.last()
                    && new.seq == last.seq
                    && items.iter().all(|item| item.id == last.id)
                {
                    *last = items.pop().expect("nonempty batch");
                    *self.revisions.entry(id).or_default() += 1;
                } else {
                    self.upsert(id, items);
                }
            }
            Event::Page { agent, items, max_seq } => {
                // pocketd drops a link that fell behind, so what was held from before the page may have missed its updates.
                let from = items.iter().map(|x| x.seq).min().unwrap_or(max_seq + 1);
                if let Some(t) = self.timelines.get_mut(&agent) {
                    t.retain(|x| x.seq >= from);
                }
                self.loaded.insert(agent.clone());
                self.upsert(agent, items);
            }
            Event::Asked(p) => {
                if !self.pending.iter().any(|x| x.request_id == p.request_id) {
                    self.pending.push(p);
                }
            }
            Event::Resolved(id) => self.pending.retain(|p| p.request_id != id),
            Event::Connected { scopes, caps, version } => {
                self.clear_connection(source);
                self.queues.reconnected(source);
                let host = source.unwrap_or_default();
                self.machine_caps.insert(host.into(), caps.into_iter().collect());
                if !self.machine_can(host, BOTS_CAP) {
                    self.bots.drop_from(host);
                }
                self.bots.relinked(host);
                if let Some(host) = source {
                    self.down.remove(host);
                } else {
                    self.host_links = None;
                    self.host = None;
                    self.scopes = scopes;
                    self.version = version;
                    self.ports.remove("");
                }
            }
            Event::Host(h) => self.host = Some(h),
            Event::PairCode { .. } | Event::Paired(_) | Event::PairFailed(_) => {}
            Event::Providers { providers } => match source {
                None => self.providers = providers,
                Some(host) => _ = self.host_providers.insert(host.into(), providers),
            },
            Event::Creating { .. }
            | Event::Progress { .. }
            | Event::Created { .. }
            | Event::CreateFailed { .. }
            | Event::SettingsFailed(_)
            | Event::NamingFailed(_)
            | Event::RetitleFailed(_) => {}
            Event::Names(names) => {
                self.names.retain(|path, _| !my_name(path));
                self.names.extend(names);
            }
            Event::Locals(locals) => {
                self.locals.retain(|l| !mine(&l.id));
                self.locals.extend(locals);
            }
            Event::Registry(_) | Event::RegistryFailed(_) | Event::MoveFailed(_) | Event::WorktreeInspected { .. } | Event::WorktreeDeleted { .. } => {}
            Event::Projects(projects) => {
                self.projects.retain(|path, _| !my_name(path));
                self.projects.extend(projects.into_iter().map(|p| (p.path, p.worktrees)));
            }
            Event::Automations { automations, runs } => {
                let (of_bots, plain): (Vec<_>, Vec<_>) = automations.into_iter().partition(automations::Automation::of_bots);
                let (bot_runs, plain_runs) = runs.into_iter().partition(|r| of_bots.iter().any(|a| a.id == r.automation_id));
                self.bots.automate(source.unwrap_or_default(), of_bots, bot_runs);
                Arc::make_mut(&mut self.automations).apply(source, plain, plain_runs);
            }
            Event::Board { tickets, limit, labels } => self.board = Arc::new(Board { tickets, limit, labels }),
            Event::Delegations { agent, items } => self.delegations.replace(&agent, items),
            Event::Delegated { agent, delegation } => self.delegations.update(&agent, delegation),
            Event::Queue { agent, entries } => self.queues.replace(&agent, entries),
            Event::Bot(event) => self.bots.apply(source.unwrap_or_default(), event),
            Event::Ports(ports) => _ = self.ports.insert(source.unwrap_or_default().to_string(), ports),
            Event::Checkpoints { agent, turns } => self.checkpoints.replace(&agent, turns),
            Event::Checkpoint { agent, turn } => self.checkpoints.update(&agent, turn),
            Event::Rewound { agent, rewound: Ok(r) } => {
                self.checkpoints.cut(&agent, r.item_seq);
                self.cut_items(&agent, r.item_seq);
            }
            Event::Rewound { agent, rewound: Err(_) } => _ = self.rewinding.remove(&agent),
            Event::RewindPreview { .. } => {}
            Event::AutomationError(_)
            | Event::BoardError(_)
            | Event::BoardMutation { .. }
            | Event::BoardPrepared { .. }
            | Event::BoardComments { .. }
            | Event::BoardCommentFile { .. }
            | Event::PromptFailed { .. }
            | Event::PromptState { .. }
            | Event::InterruptFailed { .. }
            | Event::QueueFailed { .. }
            | Event::Commands { .. }
            | Event::Skills { .. }
            | Event::ContextPreview { .. }
            | Event::Btw { .. }
            | Event::Suggestion { .. }
            | Event::RemoteControl { .. }
            | Event::Mcp { .. }
            | Event::McpActFailed { .. }
            | Event::PortStopped { .. }
            | Event::Browser(_)
            | Event::Setting(_)
            | Event::SimOpened(_)
            | Event::Setup(_) => {}
            Event::Hosts(_) | Event::HostUpdate { .. } | Event::HostProgress { .. } | Event::HostError { .. } | Event::HostDone(_) => {}
            Event::Workspace(_) | Event::Cloud(_) | Event::Reach(_) | Event::Sandbox(_) => {}
            Event::Down => self.down.extend(source.map(String::from)),
        }
        if lineage {
            self.adopt_children();
        }
    }

    /// A host launches a delegated session with no lineage, so only the delegation, by the child's tagged id, says whose child it is.
    fn adopt_children(&mut self) {
        for d in self.delegations.all().filter(|d| d.child_id.contains('/')) {
            if let Some(child) = self.list.iter_mut().find(|a| a.id == d.child_id && a.parent.is_empty()) {
                child.parent = d.parent_id.clone();
                child.relationship = "subagent".into();
            }
        }
    }

    fn upsert(&mut self, id: String, items: Vec<Item>) {
        *self.revisions.entry(id.clone()).or_default() += 1;
        self.timeline_prefixes.insert(id.clone(), Arc::new(()));
        let t = self.timelines.entry(id).or_default();
        let mut order = Vec::new();
        let mut fresh: HashMap<String, Item> = HashMap::new();
        for x in items {
            let id = x.id.clone();
            if fresh.insert(id.clone(), x).is_none() {
                order.push(id);
            }
        }
        // A streaming draft rewrites the newest item, so look from the end; an older page of a long chat adds
        // thousands at once, which one pass takes.
        for x in t.iter_mut().rev() {
            if fresh.is_empty() {
                break;
            }
            if let Some(item) = fresh.remove(&x.id) {
                *x = item;
            }
        }
        t.extend(order.iter().filter_map(|id| fresh.remove(id)));
        t.sort_by_key(|x| x.seq);
    }

    /// Drops the items held for `a` once pocketd started its timeline over, so the old conversation doesn't stay above the new one.
    fn drop_if_reset(&mut self, a: &Summary) {
        if self.get(&a.id).is_some_and(|x| x.resets != a.resets) {
            if let Some(seq) = self.rewinding.remove(&a.id) {
                return self.cut_items(&a.id, seq);
            }
            self.timeline_prefixes.remove(&a.id);
            self.loaded.remove(&a.id);
            if self.timelines.remove(&a.id).is_some() {
                *self.revisions.entry(a.id.clone()).or_default() += 1;
            }
        }
    }

    /// Notes that `agent` was asked to go back to before the prompt at `item_seq`.
    pub fn rewinding(&mut self, agent: &str, item_seq: i64) {
        self.rewinding.insert(agent.to_string(), item_seq);
    }

    fn cut_items(&mut self, agent: &str, item_seq: i64) {
        if let Some(t) = self.timelines.get_mut(agent) {
            self.timeline_prefixes.remove(agent);
            t.retain(|x| x.seq < item_seq);
            *self.revisions.entry(agent.to_string()).or_default() += 1;
        }
    }

    pub fn owner(&self) -> bool {
        self.scopes.iter().any(|s| s == "owner")
    }

    pub fn pairing(&self) -> bool {
        self.local_can(PAIR_CAP)
    }

    /// pocketd can open an existing branch as a worktree.
    pub fn opens(&self) -> bool {
        self.local_can(OPEN_CAP)
    }

    /// pocketd names worktrees from their prompt and takes this client's renames.
    pub fn names_offered(&self) -> bool {
        self.local_can(NAMES_CAP) && !self.observe_only()
    }

    /// pocketd names a session and its Worktree or Local again from its latest conversation.
    pub fn retitle_offered(&self) -> bool {
        self.local_can(RETITLE_CAP) && !self.observe_only()
    }

    /// pocketd streams this machine's devices and simulators to a page.
    pub fn sim_offered(&self) -> bool {
        self.local_can(SIM_CAP) && !self.observe_only()
    }

    /// pocketd keeps Locals and takes this client's changes to them.
    pub fn locals_offered(&self) -> bool {
        self.local_can(LOCALS_CAP) && !self.observe_only()
    }

    /// Whether the pocketd on `host`, this Mac's for `None`, keeps Locals and takes this client's changes to them.
    pub fn locals_offered_on(&self, host: Option<&str>) -> bool {
        match host {
            None => self.locals_offered(),
            Some(host) => !host.is_empty() && self.machine_can(host, LOCALS_CAP),
        }
    }

    /// The pocketds that keep Locals and take this client's changes to them: this Mac's as "", a host's by its id.
    pub fn locals_offered_by(&self) -> HashSet<String> {
        self.machine_caps
            .iter()
            .filter(|(host, caps)| caps.contains(LOCALS_CAP) && (!host.is_empty() || !self.observe_only()))
            .map(|(host, _)| host.clone())
            .collect()
    }

    /// Whether pocketd can rename the tree `key`, a Local's id or a worktree's path.
    pub fn renames_offered(&self, key: &str) -> bool {
        if locals::is_local(key) { self.locals_offered_on(host_of_id(key)) } else { self.names_offered() }
    }

    pub fn local(&self, id: &str) -> Option<&Local> {
        self.locals.iter().find(|l| l.id == id)
    }

    /// The tree `key`'s name, if it has one: a Local's own, else a worktree's from renaming or naming.
    pub fn given_name(&self, key: &str) -> Option<&str> {
        self.local(key).map(|l| l.name.as_str()).or_else(|| self.names.get(key).map(String::as_str).filter(|n| !n.is_empty()))
    }

    pub fn locals_in<'a>(&'a self, project: &'a str) -> impl Iterator<Item = &'a Local> {
        self.locals.iter().filter(move |l| l.project == project)
    }

    /// The ids of the Locals removing `project` deletes: none when pocketd won't take this client's deletes.
    pub fn locals_removed_with<'a>(&'a self, project: &'a str) -> impl Iterator<Item = &'a str> {
        self.locals_offered_on(host_of_path(project)).then(|| self.locals_in(project)).into_iter().flatten().map(|l| l.id.as_str())
    }

    /// Shows a new Local before pocketd lists it.
    pub fn add_local(&mut self, local: Local) {
        self.locals.push(local);
    }

    /// Shows a Local's new name before pocketd lists it; a blank one changes nothing.
    pub fn rename_local(&mut self, id: &str, title: &str) {
        if let Some(l) = self.locals.iter_mut().find(|l| l.id == id).filter(|_| !title.trim().is_empty()) {
            l.name = title.trim().to_string();
        }
    }

    pub fn remove_local(&mut self, id: &str) {
        self.locals.retain(|l| l.id != id);
    }

    /// Whether any pocketd has listed its bots.
    pub fn bots_offered(&self) -> bool {
        self.bots.any()
    }

    /// pocketd keeps the Board and takes its messages.
    pub fn board_offered(&self) -> bool {
        self.local_can(BOARD_CAP)
    }

    pub fn board_run_offered(&self) -> bool {
        self.local_can(crate::caps::BOARD_RUN_CAP)
    }

    pub fn board_comments_offered(&self) -> bool {
        self.local_can(crate::caps::BOARD_COMMENTS_CAP)
    }

    pub fn board_comment_files_offered(&self) -> bool {
        self.local_can(crate::caps::BOARD_COMMENT_FILES_CAP)
    }

    pub fn board_pick_offered(&self) -> bool {
        self.local_can(crate::caps::BOARD_PICK_CAP)
    }

    pub fn board_comment_storage_offered(&self) -> bool {
        self.local_can(crate::caps::BOARD_COMMENT_STORAGE_CAP)
    }

    /// Whether the pocketd that runs `agent` keeps checkpoints and rewinds its chats.
    pub fn rewinds(&self, agent: &str) -> bool {
        self.agent_can(agent, checkpoints::CHECKPOINT_CAP)
    }

    /// Whether `host`'s pocketd (this Mac's for `None`) said hello without taking registry changes: it needs updating.
    pub fn registry_outdated(&self, host: Option<&str>) -> bool {
        self.missing_cap(host, REGISTRY_CAP)
    }

    /// Whether `host`'s pocketd (this Mac's for `None`) guesses a session's next message for this client.
    pub fn suggest_offered(&self, host: Option<&str>) -> bool {
        self.machine_can(host.unwrap_or_default(), SUGGEST_CAP) && !self.observe_only()
    }

    /// Whether `host`'s pocketd (this Mac's for `None`) said hello without deleting worktrees for this client: it needs updating.
    pub fn deletes_outdated(&self, host: Option<&str>) -> bool {
        self.missing_cap(host, WORKTREES_CAP)
    }

    /// Takes a deleted worktree off its project's list before its pocketd lists them again.
    pub fn unlist(&mut self, tree: &str) {
        self.projects.values_mut().for_each(|trees| trees.retain(|t| t.path != tree));
    }

    /// The pocketd holding `agent_id`'s session keeps its queue: a send while the agent works goes there, not held here.
    pub fn holds_queue(&self, agent_id: &str) -> bool {
        self.agent_can(agent_id, ORCHESTRATOR_CAP) && !self.observe_only()
    }

    /// The pocketd for `agent_id` publishes state even when its summaries omit the off URL.
    pub fn reports_remote_control(&self, agent_id: &str) -> bool {
        self.agent_can(agent_id, REMOTE_CONTROL_STATE_CAP)
    }

    /// pocketd links the SSH hosts and takes their messages.
    pub fn hosts_offered(&self) -> bool {
        self.local_can(HOSTS_CAP)
    }

    pub fn said_hello(&self) -> bool {
        self.machine_caps.get("").is_some_and(|caps| !caps.is_empty())
    }

    pub fn sandboxes_offered(&self) -> bool {
        self.local_can(SANDBOX_CAP)
    }

    pub fn cloud_offered(&self) -> bool {
        self.local_can(CLOUD_CAP)
    }

    /// pocketd runs automations and takes their messages.
    pub fn automations_offered(&self) -> bool {
        self.local_can(AUTOMATIONS_CAP)
    }

    /// Whether the pocketd on `machine` ("" for this Mac) runs automations; none until it has said hello, and while a host's channel is down.
    pub fn automations_on(&self, machine: &str) -> Option<bool> {
        self.machine_caps.get(machine).filter(|_| !self.down.contains(machine)).map(|caps| caps.contains(AUTOMATIONS_CAP))
    }

    /// pocketd starts a session as a copy of a provider session.
    pub fn fork_offered(&self) -> bool {
        self.local_can(FORK_CAP)
    }

    /// pocketd switches a running agent's model or effort.
    pub fn settings_offered(&self) -> bool {
        self.local_can(SETTINGS_CAP) && !self.observe_only()
    }

    /// pocketd switches a chat agent's access.
    pub fn access_offered(&self) -> bool {
        self.local_can(ACCESS_CAP) && !self.observe_only()
    }

    /// Shows a rename before pocketd echoes it; a blank title clears the name.
    pub fn set_name(&mut self, path: &str, title: &str) {
        match title.trim() {
            "" => self.names.remove(path),
            t => self.names.insert(path.to_string(), t.to_string()),
        };
    }

    /// Scopes arrived and exclude owner. Before hello.ok, or from a pocketd
    /// that predates scopes, nothing is known, so nothing is disabled.
    pub fn observe_only(&self) -> bool {
        !self.scopes.is_empty() && !self.owner()
    }

    /// The agent whose timeline last edited or wrote `path`, and when; tool paths may be absolute or relative to its cwd.
    pub fn last_edit(&self, path: &str) -> Option<(&Summary, i64)> {
        let touches = |d: &Detail, cwd: &str| {
            (d.kind == "edit" || d.kind == "write")
                && !d.path.is_empty()
                && (d.path == path || path.strip_prefix(cwd).and_then(|p| p.strip_prefix('/')).is_some_and(|rel| rel == d.path))
        };
        self.list
            .iter()
            .filter_map(|a| {
                let t = self.timelines.get(&a.id)?;
                let ts = t.iter().rev().find(|i| i.call.as_ref().is_some_and(|c| touches(&c.detail, &a.cwd)))?.ts;
                Some((a, ts))
            })
            .max_by_key(|(_, ts)| *ts)
    }

    /// Every path an agent's timeline edited or wrote, absolute: the paths `last_edit` finds an agent for.
    pub fn edited_paths(&self) -> HashSet<String> {
        let mut paths = HashSet::new();
        for a in &self.list {
            for d in self.timelines.get(&a.id).into_iter().flatten().filter_map(|i| i.call.as_ref()).map(|c| &c.detail) {
                if (d.kind == "edit" || d.kind == "write") && !d.path.is_empty() {
                    paths.insert(format!("{}/{}", a.cwd, d.path));
                    paths.insert(d.path.clone());
                }
            }
        }
        paths
    }

    /// Differs whenever `edited_paths` may: an agent came or went, moved folders, or took timeline items.
    pub fn edits_stamp(&self) -> u64 {
        let mut hasher = std::hash::DefaultHasher::new();
        for a in &self.list {
            (&a.id, &a.cwd, self.revision(&a.id)).hash(&mut hasher);
        }
        hasher.finish()
    }
}

/// The host tag of a session, request or Local id. This Mac's ids have no tag.
pub fn host_of_id(id: &str) -> Option<&str> {
    id.split_once('/').map(|(host, _)| host)
}

/// The host in a `//host/path` key; `None` for this Mac's paths.
fn host_of_path(path: &str) -> Option<&str> {
    path.strip_prefix("//").and_then(|p| p.split_once('/')).map(|(h, _)| h)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::delegations::Delegation;
    use crate::event::{delegation_event, names_event};

    fn hello(caps: &[&str]) -> Event {
        Event::Connected { scopes: vec!["owner".into()], caps: caps.iter().map(|c| c.to_string()).collect(), version: String::new() }
    }

    #[test]
    fn a_host_runs_automations_only_while_its_pocketd_is_connected() {
        let mut a = Agents::default();
        a.apply(hello(&[AUTOMATIONS_CAP]));
        assert_eq!(a.automations_on("vps"), None, "it hasn't said hello");
        a.apply_from(Some("vps"), hello(&[AUTOMATIONS_CAP]));
        a.apply_from(Some("old"), hello(&[]));
        assert_eq!((a.automations_on("vps"), a.automations_on("old")), (Some(true), Some(false)));
        a.apply_from(Some("vps"), Event::Down);
        assert_eq!((a.automations_on("vps"), a.automations_on("old"), a.automations_on("")), (None, Some(false), Some(true)));
        a.apply_from(Some("vps"), hello(&[AUTOMATIONS_CAP]));
        assert_eq!(a.automations_on("vps"), Some(true));
    }

    #[test]
    fn a_hosts_agents_are_kept_apart_from_this_macs_and_go_when_the_host_does() {
        let found = |ids: &[&str]| Event::Providers {
            providers: ["claude", "pi"].map(|id| ProviderInfo { id: id.into(), available: ids.contains(&id), ..Default::default() }).to_vec(),
        };
        let mut a = Agents::default();
        a.apply(found(&["claude", "pi"]));
        assert_eq!(a.host_has("gpu", "claude"), None, "the host hasn't said");
        a.apply_from(Some("gpu"), found(&["pi"]));
        assert_eq!([a.host_has("gpu", "claude"), a.host_has("gpu", "pi")], [Some(false), Some(true)]);
        assert!(a.provider_info("claude").available, "this Mac's own list is untouched");
        a.forget("gpu");
        assert_eq!(a.host_has("gpu", "pi"), None);
    }

    #[test]
    fn reconnecting_one_machine_replaces_only_its_capabilities_and_asks() {
        let mut a = Agents::default();
        let caps = [LOCALS_CAP, SUGGEST_CAP, REMOTE_CONTROL_STATE_CAP, setup::SETUP_CAP];
        a.apply(hello(&caps));
        a.apply_from(Some("box"), hello(&caps));
        assert_eq!(a.locals_offered_by(), HashSet::from([String::new(), "box".into()]));
        assert!(a.suggest_offered(Some("box")) && a.reports_remote_control("box/a") && a.machine_can("box", setup::SETUP_CAP));
        for id in ["a", "box/a"] {
            assert!(a.queues.ask(id) && a.checkpoints.ask(id));
        }

        a.apply_from(Some("box"), hello(&[]));
        assert_eq!(a.locals_offered_by(), HashSet::from([String::new()]));
        assert!(!a.suggest_offered(Some("box")) && !a.reports_remote_control("box/a") && !a.machine_can("box", setup::SETUP_CAP));
        assert!(a.suggest_offered(None) && a.reports_remote_control("a") && a.machine_can("", setup::SETUP_CAP));
        assert!(a.queues.ask("box/a") && a.checkpoints.ask("box/a"));
        assert!(!a.queues.ask("a") && !a.checkpoints.ask("a"));
    }

    #[test]
    fn only_a_pocketd_with_the_orchestrator_holds_its_sessions_queues() {
        let mut a = Agents::default();
        assert!(!a.holds_queue("a1"));
        a.apply_from(Some("new"), hello(&[ORCHESTRATOR_CAP]));
        a.apply_from(Some("old"), hello(&["pair.v1"]));
        assert_eq!([a.holds_queue("a1"), a.holds_queue("new/a1"), a.holds_queue("old/a1")], [false, true, false]);
        a.apply(hello(&[ORCHESTRATOR_CAP]));
        assert!(a.holds_queue("a1"));
        a.forget("new");
        assert_eq!([a.holds_queue("a1"), a.holds_queue("new/a1")], [true, false]);
    }

    #[test]
    fn only_a_pocketd_that_agreed_to_checkpoints_rewinds_its_chats_and_this_client_asks_for_them() {
        assert!(crate::caps::CAPS.contains(&checkpoints::CHECKPOINT_CAP), "pocketd answers only the caps the hello lists");
        let mut a = Agents::default();
        a.apply_from(Some("new"), hello(&[checkpoints::CHECKPOINT_CAP]));
        a.apply_from(Some("old"), hello(&["pair.v1"]));
        assert_eq!([a.rewinds("a1"), a.rewinds("new/a1"), a.rewinds("old/a1")], [false, true, false]);
        a.apply(hello(&[checkpoints::CHECKPOINT_CAP]));
        assert!(a.rewinds("a1"));
    }

    #[test]
    fn delegation_events_fill_the_model_and_a_forgotten_host_takes_its_own() {
        let mut a = Agents::default();
        let Some(Event::Delegations { agent, items }) = delegation_event("agent.delegations", golden_text!("server/agent_delegations.json")) else { panic!() };
        a.apply(Event::Delegations { agent, items });
        let Some(Event::Delegated { agent, delegation }) = delegation_event("delegation.update", golden_text!("server/delegation_update.json")) else {
            panic!()
        };
        a.apply(Event::Delegated { agent, delegation });
        assert_eq!((a.delegations.of("a1").len(), a.delegations.counts("a1").asking), (2, 1));
        a.apply_from(Some("h"), Event::Delegations { agent: "h/a1".into(), items: a.delegations.of("a1").to_vec() });
        a.forget("h");
        assert_eq!((a.delegations.of("a1").len(), a.delegations.of("h/a1").len()), (2, 0));
    }

    #[test]
    fn a_child_on_a_linked_host_is_its_parents_whichever_of_its_listing_and_its_delegation_comes_first() {
        let delegation = Delegation { task_id: "t".into(), parent_id: "p".into(), child_id: "devbox/c".into(), ..Default::default() };
        let listed = || Event::Agents(vec![Summary { id: "devbox/c".into(), ..Default::default() }]);
        let lineage = |a: &Agents| a.get("devbox/c").map(|c| (c.parent.clone(), c.relationship.clone()));
        let child = Some(("p".to_string(), "subagent".to_string()));

        let mut listing_first = Agents::default();
        listing_first.apply_from(Some("devbox"), listed());
        assert_eq!(lineage(&listing_first), Some((String::new(), String::new())));
        listing_first.apply(Event::Delegated { agent: "p".into(), delegation: delegation.clone() });
        assert_eq!(lineage(&listing_first), child);

        let mut delegation_first = Agents::default();
        delegation_first.apply(Event::Delegations { agent: "p".into(), items: vec![delegation] });
        delegation_first.apply_from(Some("devbox"), listed());
        assert_eq!(lineage(&delegation_first), child);
        delegation_first.apply_from(Some("devbox"), Event::Agent(Box::new(Summary { id: "devbox/c".into(), status: "working".into(), ..Default::default() })));
        assert_eq!(lineage(&delegation_first), child, "the host's next update of it doesn't undo that");
    }

    #[test]
    fn an_exited_agent_leaves_the_list() {
        let mut a = Agents::default();
        let agent = |id: &str, status: &str| Summary { id: id.into(), status: status.into(), ..Default::default() };
        a.apply(Event::Agents(vec![agent("a", "idle"), agent("b", "working")]));
        a.apply(Event::Agent(Box::new(agent("a", "closed"))));
        a.apply(Event::Agent(Box::new(agent("c", "closed"))));
        assert_eq!(a.list, vec![agent("b", "working")]);
    }

    #[test]
    fn an_agent_is_found_by_the_terminal_it_runs_in() {
        let agent = |id: &str, terminal: &str| Summary { id: id.into(), terminal_id: terminal.into(), ..Default::default() };
        let a = Agents { list: vec![agent("a", "t1"), agent("b", "t2")], ..Default::default() };
        assert_eq!(a.in_terminal("t2"), Some(&agent("b", "t2")));
        assert_eq!(a.in_terminal("shell"), None);
    }

    #[test]
    fn stream_items_upsert_in_seq_order() {
        let mut a = Agents::default();
        let item = |id: &str, seq, text: &str| Item { id: id.into(), seq, kind: "assistant".into(), text: text.into(), ..Default::default() };
        a.apply(Event::Items("a".into(), vec![item("2", 2, "b"), item("1", 1, "a")]));
        a.apply(Event::Items("a".into(), vec![item("2", 2, "b!")]));
        let t: Vec<_> = a.timelines["a"].iter().map(|i| i.text.as_str()).collect();
        assert_eq!(t, vec!["a", "b!"]);
    }

    #[test]
    fn a_batch_keeps_each_items_last_version_in_the_order_first_named() {
        let mut a = Agents::default();
        let item = |id: &str, seq, text: &str| Item { id: id.into(), seq, kind: "assistant".into(), text: text.into(), ..Default::default() };
        a.apply(Event::Items("a".into(), vec![item("1", 1, "held")]));
        a.apply(Event::Items("a".into(), vec![item("1", 1, "a"), item("2", 2, "b"), item("1", 1, "a!"), item("2", 2, "b!")]));
        let t: Vec<_> = a.timelines["a"].iter().map(|i| i.text.as_str()).collect();
        assert_eq!(t, vec!["a!", "b!"]);
        a.apply(Event::Items("b".into(), (0..6).map(|n| item(&format!("x{n}"), 5, "")).collect()));
        assert_eq!(
            a.timelines["b"].iter().map(|i| i.id.as_str()).collect::<Vec<_>>(),
            ["x0", "x1", "x2", "x3", "x4", "x5"],
            "items of one seq keep their order"
        );
    }

    #[test]
    fn a_page_drops_held_items_it_no_longer_covers_and_keeps_those_streamed_since() {
        let mut a = Agents::default();
        let item = |id: &str, seq, text: &str| Item { id: id.into(), seq, kind: "assistant".into(), text: text.into(), ..Default::default() };
        let texts = |a: &Agents| a.timelines["a"].iter().map(|i| i.text.clone()).collect::<Vec<_>>();
        a.apply(Event::Items("a".into(), vec![item("1", 1, "still running"), item("5", 5, "old")]));
        a.apply(Event::Items("a".into(), vec![item("8", 8, "streamed")]));
        a.apply(Event::Page { agent: "a".into(), items: vec![item("5", 5, "new"), item("6", 6, "more")], max_seq: 7 });
        assert_eq!(texts(&a), ["new", "more", "streamed"], "an item older than the page went stale while the link was down");
        a.apply(Event::Page { agent: "a".into(), items: Vec::new(), max_seq: 7 });
        assert_eq!(texts(&a), ["streamed"], "an empty page keeps only what came after it");
    }

    #[test]
    fn a_chat_is_loaded_once_its_newest_page_came_not_by_what_streamed_in() {
        let mut a = Agents::default();
        let item = |seq: i64| Item { id: seq.to_string(), seq, ..Default::default() };
        a.apply(Event::Items("a".into(), vec![item(3)]));
        assert!(!a.loaded.contains("a"));
        a.apply(Event::Page { agent: "b".into(), items: Vec::new(), max_seq: 0 });
        assert!(a.loaded.contains("b"), "an empty conversation is loaded too");
        a.apply(Event::Page { agent: "devbox/c".into(), items: Vec::new(), max_seq: 0 });
        a.apply(Event::Agents(vec![Summary { id: "b".into(), ..Default::default() }]));
        a.apply(Event::Agent(Box::new(Summary { id: "b".into(), resets: 1, ..Default::default() })));
        assert!(!a.loaded.contains("b"), "a conversation that started over has no page behind it");
        a.forget("devbox");
        assert!(a.loaded.is_empty());
    }

    #[test]
    fn a_new_conversation_drops_the_old_items() {
        let mut a = Agents::default();
        let agent = |id: &str, resets| Summary { id: id.into(), resets, ..Default::default() };
        let item = |id: &str, seq, text: &str| Item { id: id.into(), seq, kind: "assistant".into(), text: text.into(), ..Default::default() };
        a.apply(Event::Agents(vec![agent("a", 0), agent("b", 0)]));
        a.apply(Event::Items("a".into(), vec![item("1", 1, "old")]));
        a.apply(Event::Items("b".into(), vec![item("1", 1, "kept")]));
        a.apply(Event::Agent(Box::new(agent("a", 0))));
        assert_eq!(a.timelines["a"].len(), 1, "the same conversation keeps its items");
        let before = a.revision("a");
        a.apply(Event::Agent(Box::new(agent("a", 1))));
        assert!(!a.timelines.contains_key("a") && a.revision("a") > before, "the old conversation is gone and views refold");
        a.apply(Event::Items("a".into(), vec![item("2", 2, "new")]));
        a.apply(Event::Agents(vec![agent("a", 1), agent("b", 2)]));
        let texts = |id: &str| a.timelines.get(id).map(|t| t.iter().map(|i| i.text.clone()).collect::<Vec<_>>()).unwrap_or_default();
        assert_eq!(texts("a"), ["new"]);
        assert!(texts("b").is_empty(), "a reset seen in a whole list drops too");
    }

    #[test]
    fn a_rewind_cuts_the_chat_at_its_prompt_rather_than_dropping_it() {
        let mut a = Agents::default();
        let agent = |resets| Summary { id: "a".into(), resets, ..Default::default() };
        let item = |seq: i64| Item { id: seq.to_string(), seq, kind: "assistant".into(), ..Default::default() };
        let seqs = |a: &Agents| a.timelines["a"].iter().map(|i| i.seq).collect::<Vec<_>>();
        a.apply(Event::Agents(vec![agent(0)]));
        a.apply(Event::Page { agent: "a".into(), items: (1..=6).map(item).collect(), max_seq: 6 });
        a.rewinding("a", 4);
        let before = a.revision("a");
        a.apply(Event::Agent(Box::new(agent(1))));
        assert_eq!(seqs(&a), [1, 2, 3], "the items before the prompt stay on screen");
        assert!(a.revision("a") > before && a.loaded.contains("a"));
        a.apply(Event::Agent(Box::new(agent(2))));
        assert!(!a.timelines.contains_key("a"), "a later reset starts the chat over");
    }

    #[test]
    fn permissions_stay_pending_until_resolved_or_reconnected() {
        let f: Frame = serde_json::from_str(
            r#"{"type":"permission.request","request":{"requestId":"r1","agentId":"a","toolName":"Bash","detail":{"kind":"shell","command":"pnpm test"}}}"#,
        )
        .unwrap();
        let p = f.request.unwrap();
        assert_eq!(p.ask(), "Wants to run pnpm test");
        let mut a = Agents::default();
        a.apply(Event::Asked(p.clone()));
        a.apply(Event::Asked(p));
        assert_eq!(a.pending.len(), 1);
        a.apply(Event::Resolved("r1".into()));
        assert!(a.pending.is_empty());
        a.apply(Event::Asked(Permission { request_id: "r2".into(), ..Default::default() }));
        a.apply(Event::Connected { scopes: vec![], caps: vec![], version: String::new() });
        assert!(a.pending.is_empty());
    }

    #[test]
    fn an_observer_is_offered_no_renames_or_locals_pocketd_would_refuse() {
        let mut a = Agents::default();
        let caps = vec![NAMES_CAP.to_string(), LOCALS_CAP.to_string()];
        a.apply(Event::Connected { scopes: vec!["owner".into()], caps: caps.clone(), version: String::new() });
        assert!(a.names_offered() && a.locals_offered());
        a.apply(Event::Connected { scopes: vec!["observe".into()], caps, version: String::new() });
        assert!(!a.names_offered() && !a.locals_offered());
    }

    #[test]
    fn regenerating_a_title_is_offered_only_by_a_pocketd_with_retitle_to_an_owner() {
        let mut a = Agents::default();
        a.apply(Event::Connected { scopes: vec!["owner".into()], caps: vec![NAMES_CAP.to_string()], version: String::new() });
        assert!(a.names_offered() && !a.retitle_offered());
        let caps = vec![NAMES_CAP.to_string(), RETITLE_CAP.to_string()];
        a.apply(Event::Connected { scopes: vec!["owner".into()], caps: caps.clone(), version: String::new() });
        assert!(a.retitle_offered());
        a.apply(Event::Connected { scopes: vec!["observe".into()], caps, version: String::new() });
        assert!(!a.retitle_offered());
    }

    #[test]
    fn a_tree_is_given_its_locals_name_else_its_rename() {
        let mut a = Agents::default();
        a.add_local(Local { id: "l1".into(), project: "/p".into(), name: "Review".into() });
        a.set_name("/p", "Hotfix");
        assert_eq!((a.given_name("l1"), a.given_name("/p"), a.given_name("/p-login")), (Some("Review"), Some("Hotfix"), None));
    }

    #[test]
    fn removing_a_project_deletes_its_locals_only_when_pocketd_takes_the_deletes() {
        let mut a = Agents::default();
        let locals = vec![
            Local { id: "l1".into(), project: "/p".into(), name: "Local 2".into() },
            Local { id: "l2".into(), project: "/q".into(), name: "Local 2".into() },
        ];
        let caps = vec![LOCALS_CAP.to_string()];
        a.apply(Event::Connected { scopes: vec!["owner".into()], caps: caps.clone(), version: String::new() });
        a.apply(Event::Locals(locals.clone()));
        assert_eq!(a.locals_removed_with("/p").collect::<Vec<_>>(), ["l1"]);
        a.apply(Event::Connected { scopes: vec!["observe".into()], caps, version: String::new() });
        a.apply(Event::Locals(locals));
        assert_eq!(a.locals_removed_with("/p").count(), 0);
    }

    #[test]
    fn opening_branches_waits_for_pocketd_to_offer_it() {
        let mut a = Agents::default();
        assert!(!a.opens());
        a.apply(Event::Connected { scopes: vec![], caps: vec!["open.v1".into()], version: String::new() });
        assert!(a.opens());
    }

    #[test]
    fn connecting_clears_the_host() {
        let mut a = Agents { host: Some(Host::default()), ..Default::default() };
        a.apply(Event::Connected { scopes: vec![], caps: vec![], version: String::new() });
        assert_eq!(a.host, None);
    }

    #[test]
    fn names_start_over_on_each_connect_and_wait_for_pocketd_to_offer_them() {
        let mut a = Agents::default();
        a.apply(Event::Names([("/w".to_string(), "Fix".to_string())].into()));
        assert!(!a.names_offered());
        a.apply(Event::Connected { scopes: vec![], caps: vec!["names.v1".into()], version: String::new() });
        assert!(a.names.is_empty() && a.names_offered());
    }

    #[test]
    fn a_rename_shows_at_once_and_a_blank_one_clears_it() {
        let mut a = Agents::default();
        a.set_name("/w", " Mine ");
        assert_eq!(a.names["/w"], "Mine");
        a.set_name("/w", "  ");
        assert!(!a.names.contains_key("/w"));
    }

    #[test]
    fn locals_start_over_on_each_connect_and_show_a_rename_at_once() {
        let mut a = Agents::default();
        let frame = serde_json::from_str::<Frame>(
            r#"{"type":"local.list","locals":[{"id":"l1","project":"/p","name":"Local 2"},{"id":"l2","project":"/q","name":"Local 2"}]}"#,
        )
        .unwrap();
        a.apply(names_event(&frame).unwrap());
        assert_eq!(a.locals_in("/p").map(|l| l.id.as_str()).collect::<Vec<_>>(), ["l1"]);
        a.rename_local("l1", " Fix ");
        a.rename_local("l2", "  ");
        assert_eq!((a.local("l1").unwrap().name.as_str(), a.local("l2").unwrap().name.as_str()), ("Fix", "Local 2"));
        a.apply(Event::Connected { scopes: vec![], caps: vec!["locals.v1".into()], version: String::new() });
        assert!(a.locals.is_empty() && a.locals_offered());
    }

    #[test]
    fn a_hosts_locals_live_beside_this_macs_until_that_host_reconnects_or_is_forgotten() {
        let local = |id: &str, project: &str| Local { id: id.into(), project: project.into(), name: "Local 2".into() };
        let ids = |a: &Agents| a.locals.iter().map(|l| l.id.clone()).collect::<Vec<_>>();
        let mut a = Agents::default();
        a.apply_from(Some("devbox"), Event::Connected { scopes: vec![], caps: vec![LOCALS_CAP.into()], version: String::new() });
        a.apply_from(Some("devbox"), Event::Locals(vec![local("devbox/l1", "//devbox/home/me/app")]));
        a.apply(Event::Connected { scopes: vec![], caps: vec![], version: String::new() });
        a.apply(Event::Locals(vec![local("l2", "/src/app")]));
        assert_eq!(ids(&a), ["devbox/l1", "l2"]);
        assert!(a.locals_offered_on(Some("devbox")) && !a.locals_offered_on(None) && !a.locals_offered_on(Some("laptop")));
        assert!(a.renames_offered("devbox/l1") && !a.renames_offered("l2"));
        assert_eq!(a.locals_removed_with("//devbox/home/me/app").collect::<Vec<_>>(), ["devbox/l1"]);

        a.apply_from(Some("devbox"), Event::Connected { scopes: vec![], caps: vec![LOCALS_CAP.into()], version: String::new() });
        assert_eq!(ids(&a), ["l2"]);
        a.apply_from(Some("devbox"), Event::Locals(vec![local("devbox/l1", "//devbox/home/me/app")]));
        a.forget("devbox");
        assert_eq!(ids(&a), ["l2"]);
        assert!(!a.locals_offered_on(Some("devbox")));
    }

    #[test]
    fn automations_wait_for_pocketd_to_offer_them() {
        let mut a = Agents::default();
        assert!(!a.automations_offered());
        a.apply(Event::Connected { scopes: vec![], caps: vec!["automations.v1".into()], version: String::new() });
        assert!(a.automations_offered());
    }

    #[test]
    fn each_pocketds_agents_asks_and_names_survive_the_others_snapshots_and_reconnects() {
        let agent = |id: &str| Summary { id: id.into(), ..Default::default() };
        let ask = |id: &str| Permission { request_id: id.into(), ..Default::default() };
        let mut a = Agents::default();
        a.apply(Event::Agents(vec![agent("a1")]));
        a.apply(Event::Asked(ask("q1")));
        a.apply(Event::Names(HashMap::from([("/src/app".into(), "App".into())])));
        a.apply_from(Some("devbox"), Event::Agents(vec![agent("devbox/b1")]));
        a.apply_from(Some("devbox"), Event::Asked(ask("devbox/q2")));
        a.apply_from(Some("devbox"), Event::Names(HashMap::from([("//devbox/home/me/app".into(), "Box".into())])));

        a.apply(Event::Agents(vec![agent("a2")]));
        a.apply(Event::Connected { scopes: vec!["owner".into()], caps: vec![], version: "v1".into() });
        assert_eq!(a.list.iter().map(|x| x.id.as_str()).collect::<Vec<_>>(), ["devbox/b1", "a2"]);
        assert_eq!(a.pending.iter().map(|p| p.request_id.as_str()).collect::<Vec<_>>(), ["devbox/q2"]);
        assert_eq!(a.names.keys().collect::<Vec<_>>(), ["//devbox/home/me/app"]);

        a.apply(Event::Asked(ask("q3")));
        a.apply_from(Some("devbox"), Event::Connected { scopes: vec![], caps: vec![], version: "v0".into() });
        a.apply_from(Some("devbox"), Event::Agents(vec![]));
        assert_eq!(a.list.iter().map(|x| x.id.as_str()).collect::<Vec<_>>(), ["a2"]);
        assert_eq!(a.pending.iter().map(|p| p.request_id.as_str()).collect::<Vec<_>>(), ["q3"]);
        assert!(a.names.is_empty());
        assert_eq!((a.owner(), a.version.as_str()), (true, "v1"), "a host's hello says nothing about this Mac's");

        a.apply_from(Some("devbox"), Event::Agents(vec![agent("devbox/b2")]));
        a.forget("devbox");
        assert_eq!(a.list.iter().map(|x| x.id.as_str()).collect::<Vec<_>>(), ["a2"]);
    }

    #[test]
    fn only_a_pocketd_that_said_hello_without_registry_v2_needs_updating() {
        let mut a = Agents::default();
        assert!(!a.registry_outdated(Some("devbox")), "a host not yet heard from isn't known to be old");
        a.apply_from(Some("devbox"), hello(&["hosts.v1"]));
        a.apply(hello(&[REGISTRY_CAP]));
        assert!(a.registry_outdated(Some("devbox")) && !a.registry_outdated(None));
        a.apply_from(Some("devbox"), hello(&[REGISTRY_CAP]));
        assert!(!a.registry_outdated(Some("devbox")));
        a.apply_from(Some("old"), hello(&[]));
        a.forget("old");
        assert!(!a.registry_outdated(Some("old")));
    }

    #[test]
    fn only_a_pocketd_that_said_hello_without_worktrees_v1_cant_delete_its_worktrees() {
        let mut a = Agents::default();
        assert!(!a.deletes_outdated(Some("devbox")), "a host not yet heard from isn't known to be old");
        a.apply_from(Some("devbox"), hello(&["workspace.v1"]));
        a.apply(hello(&[WORKTREES_CAP]));
        assert!(a.deletes_outdated(Some("devbox")) && !a.deletes_outdated(None));
        a.forget("devbox");
        assert!(!a.deletes_outdated(Some("devbox")));
    }

    #[test]
    fn each_pocketds_project_list_replaces_only_its_own_projects_worktrees() {
        let tree = |path: &str| worktrees::Tree { path: path.into(), ..Default::default() };
        let project = |path: &str, trees: &[&str]| worktrees::Project { path: path.into(), worktrees: trees.iter().map(|t| tree(t)).collect() };
        let mut a = Agents::default();
        a.apply(Event::Projects(vec![project("/r/app", &["/r/app", "/wt/fix"])]));
        a.apply_from(Some("devbox"), Event::Projects(vec![project("//devbox/r/api", &["//devbox/r/api"])]));
        a.apply(Event::Projects(vec![project("/r/web", &["/r/web"])]));
        let mut keys: Vec<&str> = a.projects.keys().map(String::as_str).collect();
        keys.sort();
        assert_eq!(keys, ["//devbox/r/api", "/r/web"]);
        a.unlist("/r/web");
        assert!(a.projects["/r/web"].is_empty());
        a.forget("devbox");
        assert_eq!(a.projects.keys().collect::<Vec<_>>(), ["/r/web"]);
    }

    #[test]
    fn an_edit_is_found_by_absolute_path_or_by_one_relative_to_the_agents_cwd() {
        let mut a = Agents::default();
        a.list.push(Summary { id: "a".into(), cwd: "/r".into(), ..Default::default() });
        let edit = |path: &str| Item {
            ts: 1,
            call: Some(Call { detail: Detail { kind: "edit".into(), path: path.into(), ..Default::default() }, ..Default::default() }),
            ..Default::default()
        };
        a.timelines.insert("a".into(), vec![edit("src/a.rs"), edit("/elsewhere/b.rs")]);
        assert!(a.last_edit("/r/src/a.rs").is_some());
        assert!(a.last_edit("/elsewhere/b.rs").is_some());
        assert!(a.last_edit("/r/src/b.rs").is_none());
        assert!(a.last_edit("/rr/src/a.rs").is_none());
    }

    #[test]
    fn the_edited_paths_are_those_last_edit_finds_an_agent_for() {
        let mut a = Agents::default();
        a.list.push(Summary { id: "a".into(), cwd: "/r".into(), ..Default::default() });
        let edit = |path: &str| Item {
            ts: 1,
            call: Some(Call { detail: Detail { kind: "edit".into(), path: path.into(), ..Default::default() }, ..Default::default() }),
            ..Default::default()
        };
        a.timelines.insert("a".into(), vec![edit("src/a.rs"), edit("/elsewhere/b.rs")]);
        let paths = a.edited_paths();
        for path in ["/r/src/a.rs", "/elsewhere/b.rs", "/r/src/b.rs", "/rr/src/a.rs"] {
            assert_eq!(paths.contains(path), a.last_edit(path).is_some(), "{path}");
        }
    }

    #[test]
    fn the_edits_stamp_moves_when_an_agent_takes_items_or_comes() {
        let mut a = Agents::default();
        let first = a.edits_stamp();
        a.list.push(Summary { id: "a".into(), cwd: "/r".into(), ..Default::default() });
        let listed = a.edits_stamp();
        a.revisions.insert("a".into(), 1);
        assert!(first != listed && listed != a.edits_stamp());
    }

    #[test]
    fn applying_items_bumps_only_that_agents_revision() {
        let mut a = Agents::default();
        let item = |id: &str| Item { id: id.into(), ..Default::default() };
        a.apply(Event::Items("a".into(), vec![item("1")]));
        a.apply(Event::Items("a".into(), vec![item("2")]));
        a.apply(Event::Agents(vec![]));
        assert_eq!((a.revision("a"), a.revision("b")), (2, 0));
    }
}
