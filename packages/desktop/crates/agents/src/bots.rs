//! The bots a pocketd keeps, from `bots.list`, and what the desktop asks of them.

use crate::automations::{Automation, Automations, Run};
use crate::bot_chat::{Chat, From, Message, Said, Waiting};
use crate::bot_tools::{self, ServerTool, Tools};
use crate::folders::Folder;
use crate::groups::{self, Fact, Group, GroupWork};
use crate::ids::{BOT, BOT_CREATE, BOT_FIND, BOT_OLDER, BOT_REMEMBER, BOT_SEND, BOT_TEST, BOT_THREAD, BOT_TIDY, BOT_TOOL, GROUP_CREATE, NEXT};
use crate::outbox::Outbox;
use crate::{Event, Item};
use serde::{Deserialize, Serialize};
use serde_json::{Value, json};
use std::collections::{BTreeMap, HashMap, HashSet};
use std::sync::Arc;
use std::sync::atomic::Ordering;

/// A teammate with one lasting main chat.
#[derive(Deserialize, Default, Clone, Debug, PartialEq)]
#[serde(default, rename_all = "camelCase")]
pub struct Bot {
    pub id: String,
    pub name: String,
    /// The path of the project it works on; empty for none.
    pub project: String,
    pub provider: String,
    pub model: String,
    pub effort: String,
    pub access: String,
    /// Its main chat; empty until that has started.
    pub agent_id: String,
    /// What is written to it waits, and its automations are skipped.
    pub paused: bool,
    pub notify_needs: bool,
    pub notify_done: bool,
    /// The user's messages wait for the end of its turn, rather than join the turn under way.
    pub queue: bool,
    /// How its mascot looks, by name; empty for the usual one.
    pub shape: String,
    pub color: String,
    /// How often it tidies its memory.
    pub tidy: TidyEvery,
    /// It brings up what the user promised or waits for.
    pub follow_ups: bool,
    /// It looks around in the daytime for what needs the user, last at `checked_at`, in unix ms.
    pub check_in: bool,
    pub checked_at: i64,
    /// When its main chat, whose turn the account's usage limit ended, goes on by itself, in unix ms; 0 while it doesn't wait.
    pub limited_until: i64,
}

/// One piece of a bot's work, with its own chat, session and worktree.
#[derive(Deserialize, Default, Clone, Debug, PartialEq)]
#[serde(default, rename_all = "camelCase")]
pub struct Thread {
    pub id: String,
    pub bot_id: String,
    /// The session that runs it; empty until that has started.
    pub agent_id: String,
    /// Why it never started.
    pub error: String,
    /// Empty for the session's own.
    pub title: String,
    /// The chat that started it hasn't had its report.
    pub owed: bool,
    pub done: bool,
    /// Unix ms.
    pub created_at: i64,
    /// As [`Bot::limited_until`].
    pub limited_until: i64,
}

/// One thing a bot remembers.
#[derive(Deserialize, Default, Clone, Debug, PartialEq)]
#[serde(default, rename_all = "camelCase")]
pub struct MemoryLine {
    pub id: String,
    pub text: String,
    /// Who wrote it, `user` or `bot`; empty when the file was edited by hand.
    pub by: String,
    /// The session it was written in.
    pub agent_id: String,
    /// Unix ms; 0 when it isn't known.
    pub at: i64,
}

#[derive(Serialize, Deserialize, Default, Clone, Copy, Debug, PartialEq)]
#[serde(rename_all = "camelCase")]
pub enum TidyEvery {
    Week,
    Off,
    #[default]
    #[serde(other)]
    Night,
}

/// One time a bot tidied its memory, which is undone whole.
#[derive(Deserialize, Default, Clone, Debug, PartialEq)]
#[serde(default, rename_all = "camelCase")]
pub struct Tidy {
    pub id: String,
    /// Unix ms.
    pub at: i64,
    pub changes: Vec<TidyChange>,
    pub undone: bool,
}

#[derive(Deserialize, Default, Clone, Debug, PartialEq)]
#[serde(default, rename_all = "camelCase")]
pub struct TidyChange {
    pub kind: TidyKind,
    pub text: String,
    /// The line it was merged into, or the note it was filed in.
    pub into: String,
}

/// What a tidy did to a line.
#[derive(Deserialize, Default, Clone, Copy, Debug, PartialEq)]
#[serde(rename_all = "camelCase")]
pub enum TidyKind {
    Merged,
    Filed,
    Retired,
    #[default]
    #[serde(other)]
    Added,
}

/// A bot's soul and what it remembers, as last asked for.
#[derive(Default, Clone, Debug, PartialEq)]
pub struct Memory {
    pub soul: String,
    pub lines: Vec<MemoryLine>,
    /// Newest first.
    pub tidies: Vec<Tidy>,
}

/// Something a bot brings up when its time comes.
#[derive(Deserialize, Default, Clone, Debug, PartialEq)]
#[serde(default, rename_all = "camelCase")]
pub struct FollowUp {
    pub id: String,
    pub kind: FollowUpKind,
    pub title: String,
    /// The user's words it came from.
    pub quote: String,
    /// Unix ms, 0 for none; noon of the day when `due_day`.
    pub due: i64,
    pub due_day: bool,
    pub state: FollowUpState,
    /// When one that was put off comes back, in unix ms.
    pub until: i64,
}

#[derive(Deserialize, Default, Clone, Copy, Debug, PartialEq)]
#[serde(rename_all = "camelCase")]
pub enum FollowUpKind {
    Waiting,
    Goal,
    Reminder,
    #[default]
    #[serde(other)]
    Promise,
}

#[derive(Serialize, Deserialize, Default, Clone, Copy, Debug, PartialEq)]
#[serde(rename_all = "camelCase")]
pub enum FollowUpState {
    #[default]
    Open,
    Done,
    Dismissed,
}

/// One pocketd's bots.
#[derive(Default)]
pub struct Hold {
    /// `None` until its first list.
    pub list: Option<Vec<Bot>>,
    /// The bots asked for that it doesn't list yet.
    made: Vec<Bot>,
    pub threads: Vec<Thread>,
    /// `None` from a pocketd that keeps none.
    groups: Option<Vec<Group>>,
    /// In the order they were made.
    pub(crate) folders: Vec<Folder>,
    /// By the group.
    group_work: HashMap<String, GroupWork>,
    /// What was said, by the bot whose main chat, the thread or the group it was said in.
    chats: HashMap<String, Chat>,
    /// What each chat's agent does now, by the chat: its latest thought, or the tool it runs.
    doing: HashMap<String, Item>,
    /// The bots' and the groups' automations; the other automations are the Automations page's.
    pub automations: Arc<Automations>,
    /// By the bot.
    follow_ups: HashMap<String, Vec<FollowUp>>,
    /// The bots the user asked to tidy their memory just now.
    tidying: HashSet<String>,
    /// What the user wrote to paused bots and groups, in the order written.
    waiting: Vec<Waiting>,
}

impl Hold {
    fn bots(&self) -> impl Iterator<Item = &Bot> {
        self.list.iter().flatten().chain(&self.made)
    }

    /// Whether `chat` is a bot's main chat, a thread or a group.
    fn holds(&self, chat: &str) -> bool {
        self.bots().any(|b| b.id == chat) || self.threads.iter().any(|t| t.id == chat) || self.groups.iter().flatten().any(|g| g.id == chat)
    }

    fn drop_gone_chats(&mut self) {
        let mut chats = std::mem::take(&mut self.chats);
        chats.retain(|id, _| self.holds(id));
        self.chats = chats;
    }
}

/// Every pocketd's bots, this Mac's under "" and a host's under its id.
#[derive(Default)]
pub struct Bots(pub(crate) BTreeMap<String, Hold>);

impl Bots {
    pub(crate) fn apply(&mut self, source: &str, event: BotEvent) {
        let hold = self.0.entry(source.into()).or_default();
        match event {
            BotEvent::List { bots, threads } => {
                hold.made.retain(|b| bots.iter().all(|listed| listed.id != b.id));
                (hold.list, hold.threads) = (Some(bots), threads);
                hold.drop_gone_chats();
            }
            BotEvent::Groups(groups) => {
                hold.groups = Some(groups);
                hold.drop_gone_chats();
            }
            BotEvent::Folders { folders, .. } => hold.folders = folders,
            BotEvent::GroupSaid { group, message } => {
                if let Some(c) = hold.chats.get_mut(&group) {
                    c.put(*message);
                }
            }
            BotEvent::GroupDoing { group, work } => _ = hold.group_work.insert(group, work),
            BotEvent::Chat { chat, messages, older, earlier } => {
                if let Some(c) = hold.chats.get_mut(&chat) {
                    if earlier { c.before(messages, older) } else { c.newest(messages, older) }
                }
            }
            BotEvent::Said { bot, message } => {
                if !message.thread_id.is_empty()
                    && let Some(c) = hold.chats.get_mut(&message.thread_id)
                {
                    c.put((*message).clone());
                }
                if (message.thread_id.is_empty() || message.main)
                    && let Some(c) = hold.chats.get_mut(&bot)
                {
                    c.put(*message);
                }
            }
            BotEvent::Doing { chat, item } => match item {
                Some(item) => _ = hold.doing.insert(chat, *item),
                None => _ = hold.doing.remove(&chat),
            },
            BotEvent::Unsent { message, reason } => {
                for c in hold.chats.values_mut() {
                    if let Some(m) = c.messages.iter().find(|m| m.id == message).cloned() {
                        c.put(Message { unsent: true, error: reason.clone(), ..m });
                    }
                }
            }
            BotEvent::Waiting(messages) => {
                // One that was shown as sent isn't yet.
                for c in hold.chats.values_mut() {
                    c.take_back(|id| messages.iter().any(|w| w.id == id));
                }
                hold.waiting = messages;
            }
            BotEvent::FollowUps { bot, items } => _ = hold.follow_ups.insert(bot, items),
            BotEvent::Tidied { bot, .. } => _ = hold.tidying.remove(&bot),
            BotEvent::Created { .. }
            | BotEvent::CreateFailed { .. }
            | BotEvent::GroupNotCreated { .. }
            | BotEvent::Sent(_)
            | BotEvent::Found { .. }
            | BotEvent::Failed(_)
            | BotEvent::Refused { .. }
            | BotEvent::Remembered(_)
            | BotEvent::Memory { .. }
            | BotEvent::MemoryChanged(_)
            | BotEvent::Facts { .. }
            | BotEvent::FactsChanged(_)
            | BotEvent::Tools { .. }
            | BotEvent::ToolsChanged(_)
            | BotEvent::ToolSaved { .. }
            | BotEvent::ServerTested { .. } => {}
        }
    }

    /// Shows `bot`, just asked of `source`, with a chat nothing was said in, until its pocketd lists it.
    pub fn making(&mut self, source: &str, bot: Bot) {
        let hold = self.0.entry(source.into()).or_default();
        hold.chats.insert(bot.id.clone(), Chat { loaded: true, asked: true, ..Chat::default() });
        hold.made.push(bot);
    }

    /// Takes back the bot `id`, which couldn't be made.
    pub fn unmake(&mut self, id: &str) {
        self.0.values_mut().for_each(|h| h.made.retain(|b| b.id != id));
    }

    /// `source`'s link opened again, and may have missed what was said meanwhile.
    pub(crate) fn relinked(&mut self, source: &str) {
        let Some(hold) = self.0.get_mut(source) else { return };
        // Its pocketd says again what each does.
        hold.doing.clear();
        hold.group_work.clear();
        hold.follow_ups.clear();
        // The answer went to the old link.
        hold.tidying.clear();
        for c in hold.chats.values_mut() {
            (c.asked, c.asked_older) = (false, false);
        }
    }

    fn hold_of(&mut self, chat: &str) -> Option<&mut Hold> {
        self.0.values_mut().find(|h| h.holds(chat))
    }

    /// What was said in the main chat of the bot `id`, the thread `id` or the group `id`, once it was asked for.
    pub fn chat(&self, id: &str) -> Option<&Chat> {
        self.0.values().find_map(|h| h.chats.get(id))
    }

    /// Every chat held, by its id.
    pub fn chats(&self) -> impl Iterator<Item = (&str, &Chat)> {
        self.0.values().flat_map(|h| &h.chats).map(|(id, c)| (id.as_str(), c))
    }

    /// Lets go of the messages of `chat` before `at`, as `Chat::let_go`.
    pub fn let_go(&mut self, chat: &str, at: usize) -> bool {
        self.hold_of(chat).and_then(|h| h.chats.get_mut(chat)).is_some_and(|c| c.let_go(at))
    }

    /// Whether the newest page of `chat` is still to be asked for, which counts as asking.
    pub fn wants_page(&mut self, chat: &str) -> bool {
        let Some(hold) = self.hold_of(chat) else { return false };
        !std::mem::replace(&mut hold.chats.entry(chat.into()).or_default().asked, true)
    }

    /// The message to ask for the page before, unless there is none or it is on its way; asking counts.
    pub fn wants_older(&mut self, chat: &str) -> Option<i64> {
        let c = self.hold_of(chat)?.chats.get_mut(chat)?;
        let before = c.messages.first().map(|m| m.seq).filter(|_| c.older && c.loaded && !c.asked_older)?;
        c.asked_older = true;
        Some(before)
    }

    /// What was written in `chat` that its pocketd sends once the bot or the group is resumed, in the order written.
    pub fn waiting(&self, chat: &str) -> impl Iterator<Item = &Waiting> {
        self.0.values().flat_map(|h| &h.waiting).filter(move |w| w.chat_id == chat)
    }

    /// Whether `source`'s pocketd listed all it has, and `chat` isn't there.
    pub fn is_gone(&self, source: &str, chat: &str) -> bool {
        self.0.get(source).is_some_and(|h| h.list.is_some() && h.groups.is_some() && !h.holds(chat))
    }

    /// Shows what the user wrote in `chat` until its pocketd says it has it.
    pub fn sending(&mut self, chat: &str, thread: &str, id: &str, said: &Said, now: i64) {
        let Some(hold) = self.hold_of(chat) else { return };
        let c = hold.chats.entry(chat.into()).or_default();
        let seq = c.messages.iter().find(|m| m.id == id).map_or(i64::MAX, |m| m.seq);
        c.put(Message { id: id.into(), seq, thread_id: thread.into(), from: From::User, at: now, ..said.clone().into() });
    }

    /// Drops the user's message `id` from `chat`, unless its pocketd has it.
    pub fn unshow(&mut self, chat: &str, id: &str) {
        if let Some(c) = self.hold_of(chat).and_then(|h| h.chats.get_mut(chat)) {
            c.take_back(|m| m == id);
        }
    }

    /// Drops the message `id` from what waits, as its pocketd was asked to.
    pub fn unwait(&mut self, id: &str) -> Option<Waiting> {
        let waiting = self.0.values_mut().map(|h| &mut h.waiting).find(|w| w.iter().any(|w| w.id == id))?;
        let at = waiting.iter().position(|w| w.id == id)?;
        Some(waiting.remove(at))
    }

    /// Marks the user's message `id`, which `chat` shows, as not sent for `reason`.
    pub fn refuse(&mut self, chat: &str, id: &str, reason: &str) {
        let Some(c) = self.hold_of(chat).and_then(|h| h.chats.get_mut(chat)) else { return };
        if let Some(m) = c.messages.iter().find(|m| m.id == id).cloned() {
            c.put(Message { unsent: true, error: reason.into(), ..m });
        }
    }

    /// What the agent of `chat` does now, when that has a name.
    pub fn doing(&self, chat: &str) -> Option<&Item> {
        self.0.values().find_map(|h| h.doing.get(chat))
    }

    pub(crate) fn automate(&mut self, source: &str, automations: Vec<Automation>, runs: Vec<Run>) {
        let mut snapshot = Automations::default();
        snapshot.apply(None, automations, runs);
        self.0.entry(source.into()).or_default().automations = Arc::new(snapshot);
    }

    pub(crate) fn drop_from(&mut self, source: &str) {
        self.0.remove(source);
    }

    pub(crate) fn any(&self) -> bool {
        self.0.values().any(|h| h.list.is_some())
    }

    /// Whether `source`'s pocketd has listed its bots.
    pub fn listed(&self, source: &str) -> bool {
        self.0.get(source).is_some_and(|h| h.list.is_some())
    }

    pub fn iter(&self) -> impl Iterator<Item = &Bot> {
        self.0.values().flat_map(Hold::bots)
    }

    pub fn get(&self, id: &str) -> Option<&Bot> {
        self.iter().find(|b| b.id == id)
    }

    /// Whether `source`'s pocketd can have groups.
    pub fn keeps_groups(&self, source: &str) -> bool {
        self.0.get(source).is_some_and(|h| h.groups.is_some())
    }

    pub fn groups(&self) -> impl Iterator<Item = &Group> {
        self.0.values().flat_map(|h| h.groups.iter().flatten())
    }

    pub fn group(&self, id: &str) -> Option<&Group> {
        self.groups().find(|g| g.id == id)
    }

    /// The group in which a bot runs the session `agent`.
    pub fn group_of(&self, agent: &str) -> Option<&Group> {
        self.groups().find(|g| !agent.is_empty() && g.members.iter().any(|m| m.agent_id == agent))
    }

    pub fn group_work(&self, group: &str) -> Option<&GroupWork> {
        self.0.values().find_map(|h| h.group_work.get(group))
    }

    /// `bot`'s threads, oldest first.
    pub fn threads<'a>(&'a self, bot: &'a str) -> impl Iterator<Item = &'a Thread> {
        self.0.values().flat_map(|h| &h.threads).filter(move |t| t.bot_id == bot)
    }

    pub fn thread(&self, id: &str) -> Option<&Thread> {
        self.0.values().flat_map(|h| &h.threads).find(|t| t.id == id)
    }

    /// When the bot's session `agent` goes on by itself, as [`Bot::limited_until`]; `None` while it doesn't wait.
    pub fn limited_until(&self, agent: &str) -> Option<i64> {
        let seat = || self.group_of(agent)?.members.iter().find(|m| m.agent_id == agent).map(|m| m.limited_until);
        let main = self.iter().find(|b| !agent.is_empty() && b.agent_id == agent).map(|b| b.limited_until);
        main.or_else(|| self.thread_of(agent).map(|t| t.limited_until)).or_else(seat).filter(|at| *at > 0)
    }

    /// The thread the session `agent` runs.
    pub fn thread_of(&self, agent: &str) -> Option<&Thread> {
        self.0.values().flat_map(|h| &h.threads).find(|t| !agent.is_empty() && t.agent_id == agent)
    }

    /// What `bot` keeps in mind for the user: open ones first, then those closed lately.
    pub fn follow_ups(&self, bot: &str) -> &[FollowUp] {
        self.0.values().find_map(|h| h.follow_ups.get(bot)).map_or(&[], Vec::as_slice)
    }

    /// Notes that `bot` was asked to tidy its memory, until it has.
    pub fn tidy(&mut self, bot: &str) {
        if let Some(hold) = self.hold_of(bot) {
            hold.tidying.insert(bot.into());
        }
    }

    pub fn tidying(&self, bot: &str) -> bool {
        self.0.values().any(|h| h.tidying.contains(bot))
    }

    pub fn automations<'a>(&'a self, of: &'a str) -> impl Iterator<Item = &'a Automation> {
        self.0.values().flat_map(|h| &h.automations.items).filter(move |a| a.bot_id == of || a.group_id == of)
    }

    /// The runs of `automation`, newest first.
    pub fn runs<'a>(&'a self, automation: &'a str) -> impl Iterator<Item = &'a Run> {
        self.0.values().flat_map(move |h| h.automations.runs_of(automation))
    }
}

#[derive(Clone, Debug, PartialEq)]
pub enum BotEvent {
    List {
        bots: Vec<Bot>,
        threads: Vec<Thread>,
    },
    /// Every group.
    Groups(Vec<Group>),
    /// Every folder of the pocketd `source`, "" for this Mac's.
    Folders {
        source: String,
        folders: Vec<Folder>,
    },
    /// What the user asked for isn't done: to start the thread `of`, or to have the bot `of` remember something.
    Refused {
        of: String,
        reason: String,
    },
    /// This bot remembers what the user asked it to.
    Remembered(String),
    /// A message of `group` added or changed.
    GroupSaid {
        group: String,
        message: Box<Message>,
    },
    GroupDoing {
        group: String,
        work: GroupWork,
    },
    GroupNotCreated {
        group: String,
        reason: String,
    },
    /// A page of the bot's main chat, the thread or the group that `chat` names; the one before what is held when `earlier`.
    Chat {
        chat: String,
        messages: Vec<Message>,
        older: bool,
        earlier: bool,
    },
    /// A message added or changed.
    Said {
        bot: String,
        message: Box<Message>,
    },
    /// What the agent of the main chat or the thread that `chat` names does now.
    Doing {
        chat: String,
        item: Option<Box<Item>>,
    },
    /// The user's message its pocketd has now, whether the bot got it or it waits.
    Sent(String),
    /// Every message that waits for a paused bot or group.
    Waiting(Vec<Waiting>),
    /// What the search `search` found, oldest first.
    Found {
        search: u64,
        messages: Vec<Message>,
        /// There is more before.
        older: bool,
    },
    /// The user's `message` that its pocketd refused.
    Unsent {
        message: String,
        reason: String,
    },
    Created {
        bot: String,
        agent: String,
    },
    CreateFailed {
        bot: String,
        reason: String,
    },
    Failed(String),
    Memory {
        bot: String,
        memory: Memory,
    },
    MemoryChanged(String),
    Facts {
        group: String,
        facts: Vec<Fact>,
    },
    FactsChanged(String),
    Tools {
        bot: String,
        tools: Box<Tools>,
    },
    ToolsChanged(String),
    ToolSaved {
        bot: String,
        name: String,
        failed: Option<String>,
    },
    ServerTested {
        bot: String,
        server: String,
        tools: Result<Vec<ServerTool>, String>,
    },
    /// The bot tidied its memory as the user asked, or couldn't for the reason `failed`.
    Tidied {
        bot: String,
        failed: Option<String>,
    },
    FollowUps {
        bot: String,
        items: Vec<FollowUp>,
    },
}

#[derive(Serialize, Default, Clone, Debug, PartialEq)]
#[serde(rename_all = "camelCase")]
pub struct NewBot {
    pub name: String,
    #[serde(skip_serializing_if = "String::is_empty")]
    pub purpose: String,
    #[serde(skip_serializing_if = "String::is_empty")]
    pub project: String,
    pub provider: String,
    #[serde(skip_serializing_if = "String::is_empty")]
    pub model: String,
    #[serde(skip_serializing_if = "String::is_empty")]
    pub effort: String,
    pub access: String,
    pub shape: String,
    pub color: String,
    /// The language to speak first in, as a BCP 47 tag; empty for a bot that waits to be spoken to.
    #[serde(skip_serializing_if = "String::is_empty")]
    pub greet_in: String,
}

/// What `bots.duplicate` asks for.
#[derive(Serialize, Default, Clone, Debug, PartialEq)]
#[serde(rename_all = "camelCase")]
pub struct Duplicate {
    pub from: String,
    pub name: String,
    pub shape: String,
    pub color: String,
    /// Whether it remembers what `from` does.
    #[serde(skip_serializing_if = "std::ops::Not::not")]
    pub memory: bool,
    #[serde(skip_serializing_if = "String::is_empty")]
    pub greet_in: String,
}

/// What `bots.update` changes; `None` leaves a field as it is.
#[derive(Serialize, Default, Clone, Debug, PartialEq)]
#[serde(rename_all = "camelCase")]
pub struct Edit {
    #[serde(skip_serializing_if = "Option::is_none")]
    pub name: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub project: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub provider: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub model: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub effort: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub access: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub notify_needs: Option<bool>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub notify_done: Option<bool>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub queue: Option<bool>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub tidy: Option<TidyEvery>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub follow_ups: Option<bool>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub check_in: Option<bool>,
}

/// Which messages of a chat are asked for: the newest page, or the one before the seq `before`.
#[derive(Serialize, Default, Clone, Debug, PartialEq)]
pub struct Page {
    #[serde(skip_serializing_if = "Option::is_none")]
    pub before: Option<i64>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub limit: Option<u32>,
    /// Only the messages with these words, in any case.
    #[serde(skip_serializing_if = "String::is_empty")]
    pub words: String,
    /// Only those the user pinned.
    #[serde(skip_serializing_if = "std::ops::Not::not")]
    pub pinned: bool,
    /// The search it is for, which `BotEvent::Found` answers.
    #[serde(skip)]
    pub search: Option<u64>,
}

impl Page {
    pub fn older(before: i64) -> Self {
        Self { before: Some(before), ..Self::default() }
    }

    /// The request id that has the answer read for what it is.
    pub(crate) fn request(&self) -> String {
        match (self.search, self.before) {
            (Some(n), _) => format!("{BOT_FIND}{n}"),
            (None, Some(_)) => format!("{BOT_OLDER}{}", NEXT.fetch_add(1, Ordering::Relaxed)),
            (None, None) => format!("{BOT}{}", NEXT.fetch_add(1, Ordering::Relaxed)),
        }
    }
}

/// `Said` as pocketd takes it: `images` are paths there.
#[derive(Serialize, Default, Clone, Debug, PartialEq)]
#[serde(rename_all = "camelCase")]
pub struct Sending {
    #[serde(skip_serializing_if = "String::is_empty")]
    pub text: String,
    #[serde(skip_serializing_if = "Vec::is_empty")]
    pub images: Vec<String>,
    #[serde(skip_serializing_if = "String::is_empty")]
    pub reply_to: String,
}

impl std::convert::From<Said> for Sending {
    fn from(said: Said) -> Self {
        Self { text: said.text, images: said.images, reply_to: said.reply.map(|q| q.id).unwrap_or_default() }
    }
}

impl std::convert::From<Said> for Message {
    fn from(said: Said) -> Self {
        Self { text: said.text, images: said.images, reply: said.reply, ..Self::default() }
    }
}

#[derive(Serialize, Clone, Debug, PartialEq)]
#[serde(tag = "type", rename_all_fields = "camelCase")]
pub enum Verb {
    #[serde(rename = "bots.create")]
    Create(NewBot),
    #[serde(rename = "bots.duplicate")]
    Duplicate(Duplicate),
    #[serde(rename = "bots.update")]
    Update(Edit),
    #[serde(rename = "bots.pause")]
    Pause { paused: bool },
    #[serde(rename = "bots.delete")]
    Delete {},
    #[serde(rename = "bots.memory.get")]
    Memory {},
    #[serde(rename = "bots.soul.set")]
    Soul { text: String },
    /// Adds a line; with `line_id` replaces that one, or forgets it when `text` is empty.
    #[serde(rename = "bots.memory.set")]
    Remember {
        #[serde(skip_serializing_if = "String::is_empty")]
        line_id: String,
        text: String,
    },
    #[serde(rename = "bots.memory.undo")]
    Undo { line_id: String },
    /// Answered once it has.
    #[serde(rename = "bots.memory.tidy")]
    Tidy {},
    #[serde(rename = "bots.tidy.undo")]
    UndoTidy { tidy_id: String },
    #[serde(rename = "bots.tools.get")]
    Tools {},
    /// Starts the bot's sessions that run with its servers as they were before again, each once it is between turns.
    #[serde(rename = "bots.tools.restart")]
    RestartBehind {},
    #[serde(rename = "bots.skill.set")]
    Skill { name: String, when: String, text: String },
    #[serde(rename = "bots.skill.delete")]
    DeleteSkill { name: String },
    #[serde(rename = "bots.skill.answer")]
    AnswerSkill { proposal_id: String, add: bool },
    #[serde(rename = "bots.server.set")]
    Server { server: bot_tools::Server },
    #[serde(rename = "bots.server.delete")]
    DeleteServer { name: String },
    #[serde(rename = "bots.server.test")]
    TestServer { name: String },
    /// An open one with `until`, in unix ms, comes back then.
    #[serde(rename = "bots.followup.set")]
    FollowUp {
        follow_up_id: String,
        state: FollowUpState,
        #[serde(skip_serializing_if = "Option::is_none")]
        until: Option<i64>,
    },
    /// Asks for a page of the thread, or of the main chat for "".
    #[serde(rename = "bots.chat.get")]
    Chat {
        #[serde(skip_serializing_if = "String::is_empty")]
        thread_id: String,
        #[serde(flatten)]
        page: Page,
    },
    /// Writes to the bot. Sent again with the same `message_id`, it is said once.
    #[serde(rename = "bots.send")]
    Send {
        #[serde(skip_serializing_if = "String::is_empty")]
        thread_id: String,
        message_id: String,
        #[serde(flatten)]
        said: Sending,
    },
    /// Takes back a message that still waits for the bot.
    #[serde(rename = "bots.unsend")]
    Unsend { message_id: String },
    #[serde(rename = "bots.pin")]
    Pin { message_id: String, pinned: bool },
    /// Stops the turn of the thread, or of the main chat for "".
    #[serde(rename = "bots.stop")]
    Stop {
        #[serde(skip_serializing_if = "String::is_empty")]
        thread_id: String,
    },
    /// Has the thread, or the main chat for "", go on now instead of when its usage limit resets.
    #[serde(rename = "bots.goOn")]
    GoOn {
        #[serde(skip_serializing_if = "String::is_empty")]
        thread_id: String,
    },
    /// Puts the user's `emoji` on a message in the place of the one there, or takes it off for "".
    #[serde(rename = "bots.react")]
    React { message_id: String, emoji: String },
    /// Has the bot work on `title` in a new thread. Sent again with the same `thread_id`, it starts once.
    #[serde(rename = "bots.thread.start")]
    ThreadStart { thread_id: String, title: String },
    #[serde(rename = "bots.thread.rename")]
    ThreadRename { thread_id: String, title: String },
    #[serde(rename = "bots.thread.done")]
    ThreadDone { thread_id: String, done: bool },
    #[serde(rename = "bots.thread.delete")]
    ThreadDelete { thread_id: String },
}

#[derive(Deserialize, Default)]
#[serde(default, rename_all = "camelCase")]
struct Frame {
    id: String,
    bot_id: String,
    agent_id: String,
    bots: Vec<Bot>,
    threads: Vec<Thread>,
    folders: Vec<Folder>,
    thread_id: String,
    messages: Vec<Message>,
    older: bool,
    item: Option<Box<Item>>,
    soul: String,
    lines: Vec<MemoryLine>,
    tidies: Vec<Tidy>,
    /// An error's words, or what was said.
    message: Value,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct FollowUpsFrame {
    bot_id: String,
    items: Vec<FollowUp>,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct ToolsFrame {
    bot_id: String,
    #[serde(flatten)]
    tools: Tools,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct TestedFrame {
    bot_id: String,
    name: String,
    tools: Vec<ServerTool>,
}

#[derive(Deserialize)]
struct WaitingFrame {
    messages: Vec<Waiting>,
}

/// A page of `chat`, or what a search found in it, by the request `id` it answers.
pub(crate) fn paged(id: &str, chat: String, messages: Vec<Message>, older: bool) -> BotEvent {
    match id.strip_prefix(BOT_FIND).and_then(|n| n.parse().ok()) {
        Some(search) => BotEvent::Found { search, messages, older },
        None => BotEvent::Chat { chat, messages, older, earlier: id.starts_with(BOT_OLDER) },
    }
}

/// The bot that the request `id` asks to remember something.
fn remembering(id: &str) -> Option<&str> {
    id.strip_prefix(BOT_REMEMBER)?.rsplit_once(':').map(|(bot, _)| bot)
}

/// The bot the request `id` keeps a skill or a server for, and the name of that.
fn keeping(id: &str) -> Option<(&str, &str)> {
    id.strip_prefix(BOT_TOOL)?.rsplit_once(':')?.0.split_once(':')
}

pub(super) fn decode(kind: &str, raw: &str) -> Option<Event> {
    if kind.starts_with("groups.") {
        return groups::decode(kind, raw).map(Event::Bot);
    }
    if !kind.starts_with("bots.") && !matches!(kind, "error" | "ack") {
        return None;
    }
    if kind == "bots.followups" {
        let f: FollowUpsFrame = serde_json::from_str(raw).ok()?;
        return Some(Event::Bot(BotEvent::FollowUps { bot: f.bot_id, items: f.items }));
    }
    if kind == "bots.tools" {
        let f: ToolsFrame = serde_json::from_str(raw).ok()?;
        return Some(Event::Bot(BotEvent::Tools { bot: f.bot_id, tools: Box::new(f.tools) }));
    }
    if kind == "bots.server.tested" {
        let f: TestedFrame = serde_json::from_str(raw).ok()?;
        return Some(Event::Bot(BotEvent::ServerTested { bot: f.bot_id, server: f.name, tools: Ok(f.tools) }));
    }
    if kind == "bots.waiting" {
        let f: WaitingFrame = serde_json::from_str(raw).ok()?;
        return Some(Event::Bot(BotEvent::Waiting(f.messages)));
    }
    let f: Frame = serde_json::from_str(raw).ok()?;
    let reason = || f.message.as_str().unwrap_or_default().to_string();
    let chat = if f.thread_id.is_empty() { &f.bot_id } else { &f.thread_id };
    let event = match kind {
        "bots.list" => BotEvent::List { bots: f.bots, threads: f.threads },
        "bots.folders" => BotEvent::Folders { source: String::new(), folders: f.folders },
        "bots.chat" => paged(&f.id, chat.clone(), f.messages, f.older),
        "bots.doing" => BotEvent::Doing { chat: chat.clone(), item: f.item },
        "bots.message" => BotEvent::Said { bot: f.bot_id, message: serde_json::from_value(f.message).ok()? },
        "bots.created" => BotEvent::Created { bot: f.bot_id, agent: f.agent_id },
        "bots.memory" => BotEvent::Memory { bot: f.bot_id, memory: Memory { soul: f.soul, lines: f.lines, tidies: f.tidies } },
        "bots.memory.changed" => BotEvent::MemoryChanged(f.bot_id),
        "bots.tools.changed" => BotEvent::ToolsChanged(f.bot_id),
        "ack" => {
            if let Some(message) = f.id.strip_prefix(BOT_SEND) {
                BotEvent::Sent(message.into())
            } else if let Some(bot) = remembering(&f.id) {
                BotEvent::Remembered(bot.into())
            } else if let Some((bot, name)) = keeping(&f.id) {
                BotEvent::ToolSaved { bot: bot.into(), name: name.into(), failed: None }
            } else {
                BotEvent::Tidied { bot: f.id.strip_prefix(BOT_TIDY)?.into(), failed: None }
            }
        }
        "error" => {
            if let Some(bot) = f.id.strip_prefix(BOT_TIDY) {
                BotEvent::Tidied { bot: bot.into(), failed: Some(reason()) }
            } else if let Some((bot, name)) = keeping(&f.id) {
                BotEvent::ToolSaved { bot: bot.into(), name: name.into(), failed: Some(reason()) }
            } else if let Some((bot, server)) = f.id.strip_prefix(BOT_TEST).and_then(|of| of.rsplit_once(':')) {
                BotEvent::ServerTested { bot: bot.into(), server: server.into(), tools: Err(reason()) }
            } else if let Some(bot) = f.id.strip_prefix(BOT_CREATE) {
                BotEvent::CreateFailed { bot: bot.into(), reason: reason() }
            } else if let Some(of) = f.id.strip_prefix(BOT_THREAD).or(remembering(&f.id)) {
                BotEvent::Refused { of: of.into(), reason: reason() }
            } else if let Some(group) = f.id.strip_prefix(GROUP_CREATE) {
                BotEvent::GroupNotCreated { group: group.into(), reason: reason() }
            } else if let Some(message) = f.id.strip_prefix(BOT_SEND) {
                BotEvent::Unsent { message: message.into(), reason: reason() }
            } else if f.id.starts_with(BOT) {
                BotEvent::Failed(reason())
            } else {
                return None;
            }
        }
        _ => return None,
    };
    Some(Event::Bot(event))
}

/// An id for a new bot or a message to one, which pocketd keeps, so one sent twice counts once.
pub fn new_id() -> String {
    crate::request_id().replace(|c: char| !c.is_ascii_alphanumeric(), "")
}

impl Outbox {
    /// Asks pocketd to do `verb` to its bot `bot`.
    pub fn bot(&self, bot: &str, verb: &Verb) {
        let id = match verb {
            Verb::Create(_) | Verb::Duplicate(_) => format!("{BOT_CREATE}{bot}"),
            Verb::ThreadStart { thread_id, .. } => format!("{BOT_THREAD}{thread_id}"),
            Verb::Remember { line_id, .. } if line_id.is_empty() => format!("{BOT_REMEMBER}{bot}:{}", NEXT.fetch_add(1, Ordering::Relaxed)),
            Verb::Skill { name, .. } | Verb::Server { server: bot_tools::Server { name, .. } } => {
                format!("{BOT_TOOL}{bot}:{name}:{}", NEXT.fetch_add(1, Ordering::Relaxed))
            }
            Verb::TestServer { name } => format!("{BOT_TEST}{bot}:{name}"),
            Verb::Tidy {} => format!("{BOT_TIDY}{bot}"),
            Verb::Send { message_id, .. } => format!("{BOT_SEND}{message_id}"),
            Verb::Chat { page, .. } => page.request(),
            _ => format!("{BOT}{}", NEXT.fetch_add(1, Ordering::Relaxed)),
        };
        let mut m = json!(verb);
        (m["id"], m["botId"]) = (id.into(), bot.into());
        let _ = self.0.send(m);
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::Agents;
    use crate::bot_chat::Quote;
    use crate::bot_tools::{Server, ServerValue};
    use std::path::Path;

    fn wrote(text: &str) -> Said {
        Said { text: text.into(), ..Said::default() }
    }

    fn golden(side: &str, name: &str) -> String {
        let root = Path::new(env!("CARGO_MANIFEST_DIR")).join("../../../pocketd/internal/proto/testdata/golden");
        std::fs::read_to_string(root.join(side).join(name)).unwrap()
    }

    #[test]
    fn every_bot_message_reaches_its_decoder_through_the_links_own_frame() {
        let dir = Path::new(env!("CARGO_MANIFEST_DIR")).join("../../../pocketd/internal/proto/testdata/golden/server");
        let names = std::fs::read_dir(dir).unwrap().map(|e| e.unwrap().file_name().into_string().unwrap());
        // The phone alone asks for a message's steps.
        let bots: Vec<String> = names.filter(|n| n.starts_with("bots_") && n != "bots_steps.json").collect();
        assert!(bots.len() > 5);
        bots.iter().for_each(|name| _ = event(name));
    }

    fn event(name: &str) -> BotEvent {
        let raw = golden("server", name);
        // The link reads every message as this first, and drops one that isn't.
        let frame: crate::event::Frame = serde_json::from_str(&raw).unwrap();
        match decode(&frame.kind, &raw) {
            Some(Event::Bot(ev)) => ev,
            _ => panic!("{name} didn't decode"),
        }
    }

    #[test]
    fn the_bots_a_pocketd_lists_decode_with_their_threads() {
        let BotEvent::List { bots, threads } = event("bots_list.json") else { panic!("no list") };
        assert_eq!((bots[0].name.as_str(), bots[0].agent_id.as_str(), bots[0].notify_needs), ("Scout", "a1", true));
        assert_eq!((bots[1].project.as_str(), bots[1].paused), ("", true));
        assert_eq!((bots[0].shape.as_str(), bots[0].color.as_str(), bots[1].color.as_str()), ("cloud", "green", ""));
        assert_eq!((threads[0].agent_id.as_str(), threads[0].done, threads[1].error.as_str()), ("a4", true, "no git here"));
        assert_eq!(event("bots_created.json"), BotEvent::Created { bot: "b1".into(), agent: "a1".into() });
        let BotEvent::Memory { memory, .. } = event("bots_memory.json") else { panic!("no memory") };
        assert_eq!((memory.lines.len(), memory.lines[2].by.as_str()), (3, ""));
        let merged = &memory.tidies[0].changes[0];
        assert_eq!((merged.kind, merged.into.as_str(), memory.tidies[1].undone), (TidyKind::Merged, "Branch from main", true));
        assert_eq!((bots[0].tidy, bots[0].follow_ups, bots[0].check_in, bots[0].checked_at), (TidyEvery::Night, true, true, 7));
        assert_eq!((bots[1].tidy, bots[1].follow_ups, bots[1].check_in), (TidyEvery::Off, false, false));
        assert_eq!(event("bots_memory_changed.json"), BotEvent::MemoryChanged("b1".into()));
    }

    #[test]
    fn a_refused_create_names_its_bot_and_other_errors_are_left_to_their_senders() {
        let said = |id: &str| decode("error", &json!({"type": "error", "id": id, "message": "No"}).to_string());
        assert!(matches!(said("botcreate-b9"), Some(Event::Bot(BotEvent::CreateFailed { bot, .. })) if bot == "b9"));
        assert!(matches!(said("groupcreate-g9"), Some(Event::Bot(BotEvent::GroupNotCreated { group, .. })) if group == "g9"));
        assert!(matches!(said("bot-4"), Some(Event::Bot(BotEvent::Failed(m))) if m == "No"));
        assert!(matches!(said("botsend-m9"), Some(Event::Bot(BotEvent::Unsent { message, .. })) if message == "m9"));
        assert!(matches!(said("bottidy-b9"), Some(Event::Bot(BotEvent::Tidied { bot, failed: Some(m) })) if (bot.as_str(), m.as_str()) == ("b9", "No")));
        let acked = |id: &str| decode("ack", &json!({"type": "ack", "id": id}).to_string());
        assert!(matches!(acked("bottidy-b9"), Some(Event::Bot(BotEvent::Tidied { bot, failed: None })) if bot == "b9"));
        assert!(matches!(acked("botsend-m9"), Some(Event::Bot(BotEvent::Sent(message))) if message == "m9"));
        assert!(said("board-4").is_none() && acked("bot-4").is_none() && acked("board-4").is_none());
    }

    #[test]
    fn every_verb_goes_out_as_pocketd_reads_it() {
        let (tx, rx) = std::sync::mpsc::channel();
        let outbox = Outbox::from(tx);
        let edit = Edit {
            name: Some("Scout 2".into()),
            project: Some(String::new()),
            provider: Some("codex".into()),
            model: Some(String::new()),
            effort: Some("high".into()),
            access: Some("ask".into()),
            notify_needs: Some(false),
            notify_done: Some(true),
            queue: Some(true),
            tidy: Some(TidyEvery::Week),
            follow_ups: Some(false),
            check_in: Some(true),
        };
        let new = NewBot {
            name: "Scout".into(),
            purpose: "Take bug reports and fix them".into(),
            project: "/Users/me/dev/pocket".into(),
            provider: "claude".into(),
            model: "opus".into(),
            effort: "medium".into(),
            access: "auto".into(),
            shape: "cloud".into(),
            color: "green".into(),
            greet_in: "en".into(),
        };
        let copy = Duplicate { from: "b1".into(), name: "Scout 2".into(), shape: "cloud".into(), color: "blue".into(), memory: true, greet_in: "en".into() };
        let reply = Some(Quote { id: "a2/7".into(), ..Quote::default() });
        let with_image = Said { images: vec!["/Users/me/.anywhere/attachments/a.png".into()], reply, ..Said::default() };
        let value = |name: &str, value: &str, secret: bool| ServerValue { name: name.into(), value: value.into(), secret };
        let linear = Server {
            name: "linear".into(),
            url: "https://mcp.linear.app/mcp".into(),
            headers: vec![value("Authorization", "Bearer lin_example", true), value("X-Team", "core", false)],
            allowed: vec!["list_issues".into()],
            ..Server::default()
        };
        let github = Server {
            name: "github".into(),
            command: "npx".into(),
            args: vec!["-y".into(), "github-mcp".into()],
            env: vec![value("GITHUB_TOKEN", "", true)],
            ..Server::default()
        };
        let verbs = [
            ("bots_create.json", Verb::Create(new)),
            ("bots_thread_start.json", Verb::ThreadStart { thread_id: "bt1".into(), title: "Fix the login redirect".into() }),
            ("bots_update.json", Verb::Update(edit)),
            ("bots_pause.json", Verb::Pause { paused: true }),
            ("bots_delete.json", Verb::Delete {}),
            ("bots_memory_get.json", Verb::Memory {}),
            ("bots_soul_set.json", Verb::Soul { text: "# Scout\n\nTake bug reports.".into() }),
            ("bots_memory_set.json", Verb::Remember { line_id: "4f1c".into(), text: "Branch from main".into() }),
            ("bots_memory_undo.json", Verb::Undo { line_id: "4f1c".into() }),
            ("bots_memory_tidy.json", Verb::Tidy {}),
            ("bots_tidy_undo.json", Verb::UndoTidy { tidy_id: "tidy_1".into() }),
            ("bots_tools_get.json", Verb::Tools {}),
            ("bots_tools_restart.json", Verb::RestartBehind {}),
            (
                "bots_skill_set.json",
                Verb::Skill {
                    name: "release-notes".into(),
                    when: "When the user wants release notes".into(),
                    text: "Group them under Added and Fixed.".into(),
                },
            ),
            ("bots_skill_delete.json", Verb::DeleteSkill { name: "release-notes".into() }),
            ("bots_skill_answer.json", Verb::AnswerSkill { proposal_id: "sp1".into(), add: false }),
            ("bots_server_set.json", Verb::Server { server: linear }),
            ("bots_server_set_command.json", Verb::Server { server: github }),
            ("bots_server_delete.json", Verb::DeleteServer { name: "linear".into() }),
            ("bots_server_test.json", Verb::TestServer { name: "linear".into() }),
            ("bots_followup_set.json", Verb::FollowUp { follow_up_id: "fu_1".into(), state: FollowUpState::Open, until: Some(1_790_000_000_000) }),
            ("bots_chat_get.json", Verb::Chat { thread_id: String::new(), page: Page::default() }),
            ("bots_chat_get_words.json", Verb::Chat { thread_id: String::new(), page: Page { words: "crash".into(), limit: Some(50), ..Page::default() } }),
            ("bots_send.json", Verb::Send { thread_id: "bt1".into(), message_id: "m1".into(), said: wrote("on tablets too").into() }),
            ("bots_send_images.json", Verb::Send { thread_id: String::new(), message_id: "m2".into(), said: with_image.into() }),
            ("bots_unsend.json", Verb::Unsend { message_id: "m1".into() }),
            ("bots_pin.json", Verb::Pin { message_id: "a2/7".into(), pinned: true }),
            ("bots_stop.json", Verb::Stop { thread_id: String::new() }),
            ("bots_goOn.json", Verb::GoOn { thread_id: String::new() }),
            ("bots_react.json", Verb::React { message_id: "a2/7".into(), emoji: "🎉".into() }),
            ("bots_thread_rename.json", Verb::ThreadRename { thread_id: "bt1".into(), title: "Uploads stall".into() }),
            ("bots_thread_done.json", Verb::ThreadDone { thread_id: "bt1".into(), done: true }),
            ("bots_thread_delete.json", Verb::ThreadDelete { thread_id: "bt1".into() }),
        ];
        for (name, verb) in verbs {
            outbox.bot("b1", &verb);
            let mut sent = rx.try_recv().unwrap();
            let mut want: Value = serde_json::from_str(&golden("client", name)).unwrap();
            (sent["id"], want["id"]) = (Value::Null, Value::Null);
            assert_eq!(sent, want, "{name}");
        }
        outbox.bot("b2", &Verb::Duplicate(copy));
        let mut want: Value = serde_json::from_str(&golden("client", "bots_duplicate.json")).unwrap();
        let sent = rx.try_recv().unwrap();
        want["id"] = sent["id"].clone();
        assert_eq!(sent, want);
    }

    #[test]
    fn a_bots_tools_are_read_and_a_refusal_goes_to_what_asked() {
        let BotEvent::Tools { bot, tools } = event("bots_tools.json") else { panic!("no tools") };
        assert_eq!((bot.as_str(), tools.skills[0].by.as_str(), tools.proposals[0].id.as_str()), ("b1", "user", "sp1"));
        assert_eq!(tools.servers.iter().map(Server::place).collect::<Vec<_>>(), ["https://mcp.linear.app/mcp", "npx -y github-mcp"]);
        assert!(tools.servers[0].headers[0].secret && tools.servers[0].headers[0].value.is_empty());
        assert_eq!((tools.behind.len(), &tools.restarting[..]), (2, &["a4".to_string()][..]));
        assert_eq!(event("bots_tools_changed.json"), BotEvent::ToolsChanged("b1".into()));
        let BotEvent::ServerTested { server, tools: Ok(tools), .. } = event("bots_server_tested.json") else { panic!("not tested") };
        assert_eq!((server.as_str(), tools.len(), tools[0].name.as_str()), ("linear", 2, "list_issues"));

        let answered = |kind: &str, id: &str| match decode(kind, &json!({"type": kind, "id": id, "message": "No"}).to_string()) {
            Some(Event::Bot(ev)) => ev,
            _ => panic!("{id} didn't decode"),
        };
        assert_eq!(answered("error", "bottool-b1:triage:4"), BotEvent::ToolSaved { bot: "b1".into(), name: "triage".into(), failed: Some("No".into()) });
        assert_eq!(answered("error", "bottest-b1:linear"), BotEvent::ServerTested { bot: "b1".into(), server: "linear".into(), tools: Err("No".into()) });
        assert_eq!(answered("ack", "bottool-b1:triage:4"), BotEvent::ToolSaved { bot: "b1".into(), name: "triage".into(), failed: None });
    }

    #[test]
    fn a_refused_thread_or_memory_is_told_from_any_other_refusal() {
        let refused = |id: &str| decode("error", &json!({"type": "error", "id": id, "message": "This bot is paused"}).to_string());
        assert!(matches!(refused("botthread-t1"), Some(Event::Bot(BotEvent::Refused { of, reason })) if of == "t1" && reason == "This bot is paused"));
        assert!(matches!(refused("botremember-b1:4"), Some(Event::Bot(BotEvent::Refused { of, .. })) if of == "b1"));
        assert!(matches!(decode("ack", r#"{"type":"ack","id":"botremember-b1:4"}"#), Some(Event::Bot(BotEvent::Remembered(bot))) if bot == "b1"));
        assert!(matches!(refused("bot-7"), Some(Event::Bot(BotEvent::Failed(_)))));
    }

    #[test]
    fn each_pocketd_keeps_its_own_bots_through_a_reconnect_but_not_one_to_a_pocketd_without_them() {
        let mut a = Agents::default();
        let list = |id: &str| Event::Bot(BotEvent::List { bots: vec![Bot { id: id.into(), ..Default::default() }], threads: vec![] });
        a.apply(list("b1"));
        a.apply_from(Some("devbox"), list("devbox/b2"));
        assert_eq!(a.bots.iter().map(|b| b.id.as_str()).collect::<Vec<_>>(), ["b1", "devbox/b2"]);
        let connected = |caps: Vec<String>| Event::Connected { scopes: vec![], caps, version: String::new() };
        a.apply(connected(vec!["bots.v3".into()]));
        assert_eq!(a.bots.iter().count(), 2);
        a.apply(connected(vec![]));
        assert_eq!(a.bots.iter().map(|b| b.id.as_str()).collect::<Vec<_>>(), ["devbox/b2"]);
    }

    #[test]
    fn a_threads_message_the_main_chat_shows_is_in_both_chats_and_others_in_their_own() {
        let mut a = Agents::default();
        a.apply(Event::Bot(event("bots_list.json")));
        a.apply(Event::Bot(event("bots_message_ask.json")));
        assert!(a.bots.chat("b1").is_none(), "nothing is held of a chat nobody asked for");
        assert!(a.bots.wants_page("b1") && a.bots.wants_page("bt1") && !a.bots.wants_page("b1") && !a.bots.wants_page("b9"));
        a.apply(Event::Bot(event("bots_chat.json")));
        a.apply(Event::Bot(event("bots_message_ask.json")));
        let count = |a: &Agents, id: &str| a.bots.chat(id).unwrap().messages.len();
        assert_eq!((count(&a, "b1"), count(&a, "bt1")), (9, 1));
        assert_eq!((a.bots.wants_older("b1"), a.bots.wants_older("b1")), (Some(4), None));
        let answer = a.bots.chat("bt1").unwrap().messages[0].answer.clone().unwrap();
        assert_eq!(answer.answers["Behind a flag?"], "Yes");
        a.apply(Event::Connected { scopes: vec![], caps: vec!["bots.v3".into()], version: String::new() });
        assert!(a.bots.wants_page("b1"), "a new link asks again");
    }

    #[test]
    fn a_chat_lets_go_of_nothing_while_an_older_page_is_on_its_way() {
        let mut a = Agents::default();
        a.apply(Event::Bot(event("bots_list.json")));
        assert!(a.bots.wants_page("b1"));
        a.apply(Event::Bot(event("bots_chat.json")));
        let count = |a: &Agents| a.bots.chat("b1").unwrap().messages.len();
        let held = count(&a);
        assert!(a.bots.wants_older("b1").is_some());
        a.bots.let_go("b1", 1);
        assert_eq!(count(&a), held, "the page ends where they begin");
        a.apply(Event::Bot(BotEvent::Chat { chat: "b1".into(), messages: vec![], older: true, earlier: true }));
        a.bots.let_go("b1", 1);
        assert_eq!(count(&a), held - 1);
    }

    #[test]
    fn what_bots_say_to_each_other_and_the_emoji_on_messages_are_read() {
        let mut a = Agents::default();
        a.apply(Event::Bot(event("bots_list.json")));
        assert!(a.bots.wants_page("b1"));
        a.apply(Event::Bot(event("bots_chat_teammates.json")));
        let all = &a.bots.chat("b1").unwrap().messages;
        assert_eq!((all[0].my_reaction(), all[0].reacted().len()), (Some("🎉"), 2));
        assert_eq!(
            all[1..6].iter().map(|m| m.kind).collect::<Vec<_>>(),
            [
                crate::bot_chat::Says::Passed,
                crate::bot_chat::Says::Waits,
                crate::bot_chat::Says::Answer,
                crate::bot_chat::Says::Ended,
                crate::bot_chat::Says::Text
            ]
        );
        assert!(all[1..7].iter().all(|m| m.peer_id == "b2" && m.title == "Tally"));
        assert_eq!((all[7].kind, all[8].kind), (crate::bot_chat::Says::Made, crate::bot_chat::Says::Changed));
        assert!(all[7..9].iter().all(|m| m.peer_id == "b3" && m.relayed(true)));
        assert_eq!((all[9].kind, all[9].relayed(true)), (crate::bot_chat::Says::Moved, false));
        assert_eq!((all[4].error.as_str(), all[5].from, all[6].told), ("The user paused it", From::Teammate, true));
    }

    #[test]
    fn a_bots_follow_ups_are_those_its_pocketd_sent_last() {
        let mut a = Agents::default();
        a.apply(Event::Bot(event("bots_list.json")));
        a.apply(Event::Bot(event("bots_followups.json")));
        let items = a.bots.follow_ups("b1");
        assert_eq!((items[0].quote.as_str(), items[0].due_day, items[1].until), ("I'll send Maya the quote on Friday", true, 10));
        assert_eq!((items[1].state, items[2].state), (FollowUpState::Open, FollowUpState::Done));
        assert_eq!([items[0].kind, items[1].kind, items[2].kind], [FollowUpKind::Promise, FollowUpKind::Reminder, FollowUpKind::Waiting]);
        assert!(a.bots.follow_ups("b2").is_empty());
        a.apply(Event::Connected { scopes: vec![], caps: vec!["bots.v3".into()], version: String::new() });
        assert!(a.bots.follow_ups("b1").is_empty(), "a new link is sent only those there are");
    }

    #[test]
    fn a_bot_tidies_until_its_pocketd_answers_or_the_link_opens_again() {
        let mut a = Agents::default();
        a.apply(Event::Bot(event("bots_list.json")));
        let answers = [
            Event::Bot(BotEvent::Tidied { bot: "b1".into(), failed: None }),
            Event::Connected { scopes: vec![], caps: vec!["bots.v3".into()], version: String::new() },
        ];
        for answer in answers {
            a.bots.tidy("b1");
            assert!(a.bots.tidying("b1") && !a.bots.tidying("b2"));
            a.apply(answer);
            assert!(!a.bots.tidying("b1"));
        }
    }

    #[test]
    fn what_a_chats_agent_does_shows_until_it_does_nothing_or_the_link_opens_again() {
        let mut a = Agents::default();
        a.apply(Event::Bot(event("bots_list.json")));
        a.apply(Event::Bot(event("bots_doing.json")));
        assert_eq!(a.bots.doing("bt1").unwrap().call.as_ref().unwrap().name, "Bash");
        a.apply(Event::Bot(event("bots_doing_nothing.json")));
        assert!(a.bots.doing("bt1").is_some() && a.bots.doing("b1").is_none(), "each chat has its own");
        a.apply(Event::Connected { scopes: vec![], caps: vec!["bots.v3".into()], version: String::new() });
        assert!(a.bots.doing("bt1").is_none());
    }

    #[test]
    fn what_the_user_wrote_shows_until_pocketd_has_it_or_refuses_it() {
        let mut a = Agents::default();
        a.apply(Event::Bot(event("bots_list.json")));
        a.bots.sending("bt1", "bt1", "m1", &wrote("on tablets too"), 9);
        a.apply(Event::Bot(BotEvent::Unsent { message: "m1".into(), reason: "Scout is paused".into() }));
        assert!(a.bots.chat("bt1").unwrap().messages[0].unsent);
        a.bots.sending("bt1", "bt1", "m1", &wrote("on tablets too"), 10);
        let m = &a.bots.chat("bt1").unwrap().messages[0];
        assert_eq!((m.unsent, m.seq), (false, i64::MAX));
        let stored = [("m1", 1), ("m2", 2)].map(|(id, seq)| Message { id: id.into(), seq, ..Default::default() });
        a.apply(Event::Bot(BotEvent::Chat { chat: "bt1".into(), messages: stored.into(), older: false, earlier: false }));
        let held: Vec<_> = a.bots.chat("bt1").unwrap().messages.iter().map(|m| (m.id.as_str(), m.seq)).collect();
        assert_eq!(held, [("m1", 1), ("m2", 2)], "pocketd's own stands for what was held");
    }

    #[test]
    fn what_waits_for_a_paused_bot_is_not_in_its_chat() {
        let mut a = Agents::default();
        a.apply(Event::Bot(event("bots_list.json")));
        a.bots.sending("b1", "", "m1", &wrote("hello?"), 9);
        a.apply(Event::Bot(event("bots_waiting.json")));
        assert!(a.bots.chat("b1").unwrap().messages.is_empty());
        assert_eq!(a.bots.waiting("b1").map(|w| w.said.text.as_str()).collect::<Vec<_>>(), ["hello?"]);
        let quoted = a.bots.waiting("g1").next().unwrap().said.reply.clone().unwrap();
        assert_eq!((quoted.by.as_str(), quoted.image.is_empty()), ("user", false));
        a.apply(Event::Bot(event("bots_waiting_none.json")));
        assert_eq!(a.bots.waiting("b1").count(), 0);
    }

    #[test]
    fn what_a_search_finds_is_kept_out_of_the_chat() {
        let raw = golden("server", "bots_chat_replies.json");
        let request = Page { search: Some(7), before: Some(3), ..Page::default() }.request();
        let mut frame: Value = serde_json::from_str(&raw).unwrap();
        frame["id"] = json!(request);
        let Some(Event::Bot(BotEvent::Found { search, messages, .. })) = decode("bots.chat", &frame.to_string()) else { panic!("not found") };
        assert_eq!((search, messages[0].pinned_at, messages[1].images.len()), (7, 15, 1));
        assert_eq!(messages[1].reply.as_ref().map(|q| q.text.as_str()), Some("Both are fixed."));
    }

    #[test]
    fn a_chat_is_gone_only_once_its_pocketd_listed_the_bots_and_the_groups() {
        let mut a = Agents::default();
        assert!(!a.bots.is_gone("", "b9"));
        a.apply(Event::Bot(event("bots_list.json")));
        assert!(!a.bots.is_gone("", "g1"));
        a.apply(Event::Bot(event("groups_list.json")));
        assert_eq!(["b9", "b1", "bt1", "g1"].map(|c| a.bots.is_gone("", c)), [true, false, false, false]);
    }

    #[test]
    fn a_bot_being_made_can_be_written_to_until_it_is_listed_or_taken_back() {
        let mut a = Agents::default();
        let bot = |id: &str| Bot { id: id.into(), name: "Scout".into(), ..Default::default() };
        let list = |ids: &[&str]| Event::Bot(BotEvent::List { bots: ids.iter().map(|id| bot(id)).collect(), threads: vec![] });
        a.apply(list(&["b1"]));
        a.bots.making("", bot("b2"));
        a.bots.making("", bot("b3"));
        assert!(a.bots.chat("b2").unwrap().loaded && !a.bots.wants_page("b2"), "its chat is empty, not on its way");
        a.bots.sending("b2", "", "m1", &wrote("hello"), 9);
        a.apply(list(&["b1"]));
        a.apply(list(&["b1", "b2"]));
        assert_eq!(a.bots.iter().map(|b| b.id.as_str()).collect::<Vec<_>>(), ["b1", "b2", "b3"]);
        assert_eq!(a.bots.chat("b2").unwrap().messages.len(), 1);
        a.bots.unmake("b3");
        assert_eq!(a.bots.iter().count(), 2);
    }

    #[test]
    fn the_automations_of_bots_and_groups_stay_off_the_automations_page() {
        let auto = |id: &str, of: &str| -> Automation {
            let (bot, group) = if of.contains('g') { ("", of) } else { (of, "") };
            let raw = json!({"id": id, "name": id, "prompt": "p", "provider": "claude", "folder": "", "botId": bot, "groupId": group, "schedule": {"kind": "interval", "everyMin": 5}, "enabled": true});
            serde_json::from_value(raw).unwrap()
        };
        let mut a = Agents::default();
        a.apply(Event::Automations { automations: vec![auto("mine", ""), auto("bots", "b1"), auto("crews", "g1")], runs: vec![] });
        assert_eq!(a.automations.items.iter().map(|a| a.id.as_str()).collect::<Vec<_>>(), ["mine"]);
        assert_eq!(a.bots.automations("b1").map(|a| a.id.as_str()).collect::<Vec<_>>(), ["bots"]);
        assert_eq!(a.bots.automations("g1").map(|a| a.id.as_str()).collect::<Vec<_>>(), ["crews"]);
        a.apply_from(Some("devbox"), Event::Automations { automations: vec![auto("theirs", ""), auto("far", "devbox/b2")], runs: vec![] });
        assert_eq!((a.automations.items.len(), a.bots.automations("devbox/b2").count()), (2, 1));
    }
}
