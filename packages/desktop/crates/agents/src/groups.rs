//! The groups a pocketd keeps, each a chat of the user with several bots, and how what is said there reads.

use crate::Item;
use crate::bot_chat::{Chat, From, Gap, Message, PAUSE, Row, Says};
use crate::bots::{Bot, BotEvent, Page, Sending, paged};
use crate::ids::{BOT, BOT_SEND, GROUP_CREATE, NEXT};
use crate::outbox::Outbox;
use serde::{Deserialize, Serialize};
use serde_json::json;
use std::collections::HashMap;
use std::sync::atomic::Ordering;

/// The most bots a group has.
pub const MOST: usize = 8;
pub const MOST_FACTS: usize = 32;
pub const LONGEST_FACT: usize = 500;

#[derive(Deserialize, Default, Clone, Debug, PartialEq)]
#[serde(default, rename_all = "camelCase")]
pub struct Group {
    pub id: String,
    /// Empty for one that goes by its bots' names.
    pub name: String,
    pub purpose: String,
    /// The bot that answers what is for no other; empty once every bot has left.
    pub lead: String,
    /// The user is told when a bot answers or needs them.
    pub notify: bool,
    /// Unix ms.
    pub created_at: i64,
    pub members: Vec<Member>,
}

/// A bot of a group, or one that left, with the name and looks it had then.
#[derive(Deserialize, Default, Clone, Debug, PartialEq)]
#[serde(default, rename_all = "camelCase")]
pub struct Member {
    pub bot_id: String,
    /// Its session in the group; empty while it has none.
    pub agent_id: String,
    /// As [`Bot::limited_until`].
    pub limited_until: i64,
    pub left: bool,
    pub name: String,
    pub shape: String,
    pub color: String,
}

impl Group {
    /// The ids of the bots in it now.
    pub fn bots(&self) -> impl Iterator<Item = &str> {
        self.members.iter().filter(|m| !m.left).map(|m| m.bot_id.as_str())
    }

    /// The bots that wait for their account's usage limit to reset.
    pub fn limited(&self) -> impl Iterator<Item = &Member> {
        self.members.iter().filter(|m| !m.left && m.limited_until > 0)
    }

    /// When the first of them goes on, in unix ms.
    pub fn limited_until(&self) -> Option<i64> {
        self.limited().map(|m| m.limited_until).min()
    }

    pub fn member(&self, bot: &str) -> Option<&Member> {
        self.members.iter().find(|m| m.bot_id == bot)
    }
}

/// What a group remembers, told to each of its bots.
#[derive(Deserialize, Default, Clone, Debug, PartialEq)]
#[serde(default, rename_all = "camelCase")]
pub struct Fact {
    pub id: String,
    pub text: String,
    /// The bot that wrote it down, or "user".
    pub by: String,
    /// Unix ms.
    pub at: i64,
}

/// All that goes on in a group.
#[derive(Deserialize, Default, Clone, Debug, PartialEq)]
#[serde(default, rename_all = "camelCase")]
pub struct GroupWork {
    /// It is being worked out whom a message is for.
    pub choosing: bool,
    pub bots: Vec<SeatWork>,
}

#[derive(Deserialize, Default, Clone, Debug, PartialEq)]
#[serde(default, rename_all = "camelCase")]
pub struct SeatWork {
    pub bot_id: String,
    /// It has yet to get its turn.
    pub waits: bool,
    /// What it does now, when that has a name.
    pub item: Option<Box<Item>>,
}

/// What `groups.update` changes; `None` leaves a field as it is.
#[derive(Serialize, Default, Clone, Debug, PartialEq)]
#[serde(rename_all = "camelCase")]
pub struct GroupEdit {
    #[serde(skip_serializing_if = "Option::is_none")]
    pub name: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub purpose: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub lead: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub notify: Option<bool>,
    /// Every bot that is to be in it.
    #[serde(skip_serializing_if = "Option::is_none")]
    pub bot_ids: Option<Vec<String>>,
}

#[derive(Serialize, Clone, Debug, PartialEq)]
#[serde(tag = "type", rename_all_fields = "camelCase")]
pub enum GroupVerb {
    #[serde(rename = "groups.create")]
    Create(GroupEdit),
    #[serde(rename = "groups.update")]
    Update(GroupEdit),
    #[serde(rename = "groups.delete")]
    Delete {},
    #[serde(rename = "groups.chat.get")]
    Chat(Page),
    /// Sent again with the same `message_id`, it is said once.
    #[serde(rename = "groups.send")]
    Send {
        message_id: String,
        #[serde(flatten)]
        said: Sending,
    },
    #[serde(rename = "groups.unsend")]
    Unsend { message_id: String },
    #[serde(rename = "groups.pin")]
    Pin { message_id: String, pinned: bool },
    #[serde(rename = "groups.stop")]
    Stop {},
    /// Has every bot that waits for its usage limit go on now.
    #[serde(rename = "groups.goOn")]
    GoOn {},
    /// As `bots.react`.
    #[serde(rename = "groups.react")]
    React { message_id: String, emoji: String },
    #[serde(rename = "groups.facts.get")]
    Facts {},
    /// Without `fact_id` a new one; an empty text takes the one it names away.
    #[serde(rename = "groups.fact.set")]
    SetFact {
        #[serde(skip_serializing_if = "String::is_empty")]
        fact_id: String,
        text: String,
    },
}

impl Outbox {
    /// Asks pocketd to do `verb` to its group `group`.
    pub fn group(&self, group: &str, verb: &GroupVerb) {
        let next = || NEXT.fetch_add(1, Ordering::Relaxed);
        let id = match verb {
            GroupVerb::Create(_) => format!("{GROUP_CREATE}{group}"),
            GroupVerb::Send { message_id, .. } => format!("{BOT_SEND}{message_id}"),
            GroupVerb::Chat(page) => page.request(),
            _ => format!("{BOT}{}", next()),
        };
        let mut m = json!(verb);
        (m["id"], m["groupId"]) = (id.into(), group.into());
        let _ = self.0.send(m);
    }
}

#[derive(Deserialize, Default)]
#[serde(default, rename_all = "camelCase")]
struct Frame {
    id: String,
    group_id: String,
    groups: Vec<Group>,
    messages: Vec<Message>,
    older: bool,
    message: Message,
    facts: Vec<Fact>,
    #[serde(flatten)]
    work: GroupWork,
}

pub(crate) fn decode(kind: &str, raw: &str) -> Option<BotEvent> {
    let f: Frame = serde_json::from_str(raw).ok()?;
    Some(match kind {
        "groups.list" => BotEvent::Groups(f.groups),
        "groups.chat" => paged(&f.id, f.group_id, f.messages, f.older),
        "groups.message" => BotEvent::GroupSaid { group: f.group_id, message: Box::new(f.message) },
        "groups.doing" => BotEvent::GroupDoing { group: f.group_id, work: f.work },
        "groups.facts" => BotEvent::Facts { group: f.group_id, facts: f.facts },
        "groups.facts.changed" => BotEvent::FactsChanged(f.group_id),
        _ => return None,
    })
}

impl Message {
    /// Whether it is between two bots, and so read where the one asked the other.
    fn between(&self) -> bool {
        !self.under.is_empty() && matches!(self.kind, Says::Text | Says::Threads | Says::Passed)
    }

    /// Whether the group shows the user's answer to it as their own message. One given late is a message already.
    fn answered_here(&self) -> bool {
        let one = self.ask.as_ref().is_some_and(|a| a.questions().len() == 1);
        one && self.closed && !self.late && self.answer.as_ref().is_some_and(|a| !a.answers.is_empty())
    }

    /// Whose bubble it is, "" for the user's; `None` for a line between the bubbles.
    fn speaker(&self) -> Option<&str> {
        match self.kind {
            _ if self.is_line(false) || self.from == From::Automation => None,
            _ if self.from == From::User => Some(""),
            _ => Some(&self.author),
        }
    }
}

/// The rows of a group's chat. A run is one author's bubbles in a row, each but its first `Gap::Near`.
pub fn rows(messages: &[Message]) -> Vec<Row> {
    lay_out(messages.iter().enumerate().filter(|(_, m)| !m.between()))
}

fn lay_out<'a>(messages: impl Iterator<Item = (usize, &'a Message)>) -> Vec<Row> {
    let mut rows = Vec::new();
    // Who spoke last and when.
    let mut before: Option<(Option<&str>, i64)> = None;
    for (ix, m) in messages.filter(|(_, m)| m.has_row(false)) {
        let paused = before.is_none_or(|(_, at)| m.at - at >= PAUSE);
        if paused && m.at > 0 {
            rows.push(Row::Time { ix, at: m.at });
        }
        let who = m.speaker();
        let near = !paused && who.is_some() && before.is_some_and(|(last, _)| last == who);
        rows.push(Row::Said { ix, gap: if near { Gap::Near } else { Gap::Wide } });
        before = Some((who, m.at));
        if m.answered_here() {
            rows.push(Row::Answered(ix));
            before = Some((Some(""), m.at));
        }
    }
    rows
}

/// Those of `bots` that some other of them can't ask for work, as they may do more than it, in pocketd's order of access.
pub fn wider<'a>(bots: &[&'a Bot]) -> Vec<&'a Bot> {
    let rank = |b: &Bot| ["edits", "auto", "full"].iter().position(|a| *a == b.access).map_or(0, |i| i + 1);
    let least = bots.iter().map(|b| rank(b)).min().unwrap_or(0);
    bots.iter().copied().filter(|b| rank(b) > least).collect()
}

/// The threads whose work is shown under each message, by its id: under the last word of the bot that started them, or that
/// had them started, before the user writes again.
pub fn reports(messages: &[Message]) -> HashMap<String, Vec<String>> {
    let mut out: HashMap<String, Vec<String>> = HashMap::new();
    for (ix, m) in messages.iter().enumerate().filter(|(_, m)| m.kind == Says::Threads) {
        let asked = messages.iter().find(|x| x.id == m.under);
        let owner = asked.map_or(&m.author, |x| &x.author);
        let after = messages[ix + 1..].iter().take_while(|x| x.from != From::User);
        let said = after.filter(|x| !x.between() && x.kind == Says::Text && x.author == *owner).last();
        if let Some(under) = said.or(Some(m).filter(|m| !m.between())) {
            out.entry(under.id.clone()).or_default().extend(m.thread_ids.iter().cloned());
        }
    }
    out
}

impl Chat {
    /// The message `asked`, with which a bot asked others.
    pub fn asking(&self, asked: &str) -> Option<&Message> {
        self.exchanged(asked).next().map(|(_, m)| m)
    }

    fn exchanged(&self, asked: &str) -> impl Iterator<Item = (usize, &Message)> {
        self.digest.under.get(asked).into_iter().flatten().filter_map(|ix| Some((*ix, self.messages.get(*ix)?)))
    }

    /// The rows of what the message `asked` had the other bots say.
    pub fn exchange(&self, asked: &str) -> Vec<Row> {
        lay_out(self.exchanged(asked))
    }

    /// How many of the bots that `m` asks have answered, or never will.
    pub fn answered(&self, m: &Message) -> usize {
        m.to.iter().filter(|bot| self.is_over(m, bot)).count()
    }

    /// Whether `bot` has answered what `m` asks, or never will.
    pub fn is_over(&self, m: &Message, bot: &str) -> bool {
        self.exchanged(&m.id).any(|(_, x)| x.under == m.id && x.author == bot && (x.told || x.kind == Says::Ended))
    }

    /// What waits for the user's answer, oldest first.
    pub fn open_asks(&self) -> impl DoubleEndedIterator<Item = &Message> {
        self.digest.asks.iter().filter_map(|ix| self.messages.get(*ix))
    }

    /// The threads that work done in it started.
    pub fn thread_ids(&self) -> &[String] {
        &self.digest.threads
    }

    /// What was said last in a group, for its row in the list.
    pub fn last_in_group(&self) -> Option<&Message> {
        self.messages.iter().rev().find(|m| m.kind == Says::Text && m.from != From::Automation && !m.between())
    }

    /// Whether `bot` last worked for another bot of the group, and not for the user.
    pub fn worked_for_mate(&self, bot: &str) -> bool {
        self.messages.iter().rev().find(|m| m.author == bot && m.kind == Says::Text).is_some_and(Message::between)
    }
}

/// The `@` word that ends `text`: where it starts, and what follows its `@`.
pub fn naming(text: &str) -> Option<(usize, &str)> {
    let at = text.rfind('@')?;
    let word = &text[at + 1..];
    let starts = text[..at].chars().next_back().is_none_or(|c| !c.is_alphanumeric());
    (starts && !word.contains(char::is_whitespace)).then_some((at, word))
}

/// Whether `a` and `b` are one name, whatever their case.
pub fn same_name(a: &str, b: &str) -> bool {
    said(b, a) == Some(b.len())
}

/// How much of the start of `text` is `name`, whatever its case.
fn said(text: &str, name: &str) -> Option<usize> {
    let mut rest = text.chars();
    name.chars().all(|n| rest.next().is_some_and(|r| r == n || r.to_lowercase().eq(n.to_lowercase()))).then(|| text.len() - rest.as_str().len())
}

/// Where `text` names one of `names`, or everyone, with an `@`. A quoted line calls nobody.
pub fn named(text: &str, names: &[&str]) -> Vec<std::ops::Range<usize>> {
    let mut names: Vec<&str> = names.iter().copied().chain(["all", "everyone"]).filter(|n| !n.is_empty()).collect();
    names.sort_by_key(|n| std::cmp::Reverse(n.len()));
    let ends = |rest: &str| rest.chars().next().is_none_or(|c| !c.is_alphanumeric() && c != '_');
    let quoted = |at: usize| text[text[..at].rfind('\n').map_or(0, |n| n + 1)..].starts_with('>');
    let starts = |at: usize| text[..at].chars().next_back().is_none_or(|c| !c.is_alphanumeric() && c != '_');
    let found = text.match_indices('@').filter(|(at, _)| starts(*at) && !quoted(*at));
    found
        .filter_map(|(at, _)| {
            let rest = &text[at + 1..];
            names.iter().filter_map(|n| said(rest, n)).find(|n| ends(&rest[*n..])).map(|n| at..at + 1 + n)
        })
        .collect()
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::bots::{Bot, new_id};
    use crate::{Agents, Event, Permission};
    use serde_json::Value;
    use std::path::Path;

    fn golden(side: &str, name: &str) -> String {
        let root = Path::new(env!("CARGO_MANIFEST_DIR")).join("../../../pocketd/internal/proto/testdata/golden");
        std::fs::read_to_string(root.join(side).join(name)).unwrap()
    }

    fn event(name: &str) -> BotEvent {
        let raw = golden("server", name);
        let frame: crate::event::Frame = serde_json::from_str(&raw).unwrap();
        match crate::bots::decode(&frame.kind, &raw) {
            Some(Event::Bot(ev)) => ev,
            _ => panic!("{name} didn't decode"),
        }
    }

    #[test]
    fn a_group_goes_on_when_the_first_of_its_bots_at_their_limit_does() {
        let member = |limited_until, left| Member { limited_until, left, ..Default::default() };
        let back = |members| Group { members, ..Default::default() }.limited_until();
        assert_eq!(back(vec![member(0, false), member(9, false), member(7, false), member(3, true)]), Some(7));
        assert_eq!(back(vec![member(0, false)]), None);
    }

    fn by(author: &str, id: &str, kind: Says) -> Message {
        let from = if author.is_empty() { From::User } else { From::Bot };
        Message { id: id.into(), from, kind, author: author.into(), at: 1, ..Default::default() }
    }

    fn under(asked: &str, m: Message) -> Message {
        Message { under: asked.into(), ..m }
    }

    fn chat(messages: &[Message]) -> Chat {
        let mut c = Chat::default();
        c.newest(messages.to_vec(), false);
        c
    }

    /// Scout asks Patch and Tally, Patch starts a thread for it, and only Patch has answered.
    fn talk() -> Vec<Message> {
        let mut all = vec![
            by("", "m1", Says::Text),
            by("scout", "on it", Says::Text),
            Message { to: vec!["patch".into(), "tally".into()], ..by("scout", "asks", Says::Passed) },
            under("asks", Message { thread_ids: vec!["t1".into()], ..by("patch", "starts", Says::Threads) }),
            under("asks", Message { told: true, ..by("patch", "fixed", Says::Text) }),
            by("scout", "so far", Says::Text),
        ];
        all.iter_mut().zip(1..).for_each(|(m, seq)| m.seq = seq);
        all
    }

    fn shown(messages: &[Message], rows: Vec<Row>) -> Vec<(&str, bool)> {
        let said = |r: Row| match r {
            Row::Said { ix, gap } => Some((messages[ix].id.as_str(), gap == Gap::Near)),
            _ => None,
        };
        rows.into_iter().filter_map(said).collect()
    }

    #[test]
    fn every_group_message_decodes() {
        let BotEvent::Groups(groups) = event("groups_list.json") else { panic!("no list") };
        let g = &groups[0];
        assert_eq!((g.name.as_str(), g.lead.as_str(), g.notify, g.bots().collect::<Vec<_>>()), ("Release crew", "b1", true, vec!["b1", "b2"]));
        assert_eq!(g.member("b3").map(|m| (m.name.as_str(), m.color.as_str())), Some(("Wren", "green")));
        let BotEvent::GroupDoing { work, .. } = event("groups_doing.json") else { panic!("no work") };
        assert!(work.choosing && work.bots[0].item.is_some() && work.bots[1].waits);
        assert_eq!(event("groups_doing_nothing.json"), BotEvent::GroupDoing { group: "g1".into(), work: GroupWork::default() });
        let BotEvent::GroupSaid { group, message } = event("groups_message.json") else { panic!("nothing said") };
        assert_eq!((group.as_str(), message.author.as_str(), message.error.as_str()), ("g1", "b2", "The user paused it"));
        let BotEvent::Chat { chat, messages, older, .. } = event("groups_chat.json") else { panic!("no chat") };
        assert_eq!((chat.as_str(), messages[1].to.as_slice(), messages[2].under.as_str(), older), ("g1", &["b2".to_string()][..], "exp_1", true));
        let BotEvent::Facts { group, facts } = event("groups_facts.json") else { panic!("no facts") };
        assert_eq!((group.as_str(), facts[0].by.as_str(), facts[1].id.as_str(), facts[1].text.as_str()), ("g1", "user", "f2", "Always give times in UTC"));
        assert_eq!(event("groups_facts_empty.json"), BotEvent::Facts { group: "g1".into(), facts: vec![] });
        assert_eq!(event("groups_facts_changed.json"), BotEvent::FactsChanged("g1".into()));
    }

    #[test]
    fn every_verb_goes_out_as_pocketd_reads_it() {
        let (tx, rx) = std::sync::mpsc::channel();
        let outbox = Outbox::from(tx);
        let ids = |ids: [&str; 2]| Some(ids.map(String::from).to_vec());
        let new = GroupEdit { name: Some("Release crew".into()), purpose: Some("Get 2.4 out".into()), bot_ids: ids(["b1", "b2"]), ..Default::default() };
        let edit = GroupEdit { name: Some(String::new()), lead: Some("b2".into()), notify: Some(false), bot_ids: ids(["b2", "b3"]), purpose: None };
        let said = |text: &str| Sending { text: text.into(), ..Sending::default() };
        let verbs = [
            ("groups_create.json", GroupVerb::Create(new)),
            ("groups_update.json", GroupVerb::Update(edit)),
            ("groups_delete.json", GroupVerb::Delete {}),
            ("groups_chat_get.json", GroupVerb::Chat(Page { limit: Some(60), ..Page::older(40) })),
            ("groups_chat_get_pinned.json", GroupVerb::Chat(Page { pinned: true, ..Page::default() })),
            ("groups_send.json", GroupVerb::Send { message_id: "m1".into(), said: said("@Tally how many are open?") }),
            ("groups_unsend.json", GroupVerb::Unsend { message_id: "m1".into() }),
            ("groups_pin.json", GroupVerb::Pin { message_id: "a8/2".into(), pinned: false }),
            ("groups_stop.json", GroupVerb::Stop {}),
            ("groups_goOn.json", GroupVerb::GoOn {}),
            ("groups_facts_get.json", GroupVerb::Facts {}),
            ("groups_fact_set_new.json", GroupVerb::SetFact { fact_id: String::new(), text: "We ship on Fridays".into() }),
            ("groups_fact_set.json", GroupVerb::SetFact { fact_id: "f1".into(), text: "We ship on Mondays".into() }),
            ("groups_fact_set_gone.json", GroupVerb::SetFact { fact_id: "f1".into(), text: String::new() }),
            ("groups_react.json", GroupVerb::React { message_id: "a8/2".into(), emoji: "🎉".into() }),
        ];
        for (name, verb) in verbs {
            outbox.group("g1", &verb);
            let mut sent = rx.try_recv().unwrap();
            let mut want: Value = serde_json::from_str(&golden("client", name)).unwrap();
            (sent["id"], want["id"]) = (Value::Null, Value::Null);
            assert_eq!(sent, want, "{name}");
        }
    }

    #[test]
    fn a_groups_chat_is_kept_while_the_bots_are_listed_again_and_goes_with_the_group() {
        let mut a = Agents::default();
        let (id, bots) = (new_id(), || Event::Bot(BotEvent::List { bots: vec![Bot { id: "b1".into(), ..Default::default() }], threads: vec![] }));
        a.apply(bots());
        assert!(!a.bots.keeps_groups(""));
        a.apply(Event::Bot(BotEvent::Groups(vec![Group { id: id.clone(), ..Default::default() }])));
        assert!(a.bots.keeps_groups("") && a.bots.wants_page(&id) && !a.bots.wants_page(&id));
        a.bots.sending(&id, "", "m1", &crate::bot_chat::Said::default(), 1);
        a.apply(Event::Bot(BotEvent::GroupSaid { group: id.clone(), message: Box::new(Message { seq: 1, ..by("", "m1", Says::Text) }) }));
        a.apply(bots());
        assert_eq!(a.bots.chat(&id).map(|c| c.messages.len()), Some(1));
        a.apply(Event::Bot(BotEvent::Groups(vec![])));
        assert!(a.bots.chat(&id).is_none() && a.bots.group(&id).is_none());
    }

    #[test]
    fn what_bots_say_to_each_other_is_left_to_the_line_that_asked_for_it() {
        let all = talk();
        assert_eq!(shown(&all, rows(&all)), [("m1", false), ("on it", false), ("asks", true), ("so far", true)]);
        assert_eq!(shown(&all, chat(&all).exchange("asks")), [("asks", false), ("starts", false), ("fixed", true)]);
    }

    #[test]
    fn what_an_automation_asked_is_a_line_of_its_own_and_not_the_last_word() {
        let asked = |id: &str| Message { from: From::Automation, title: "Morning".into(), ..by("", id, Says::Text) };
        let all = [by("", "m1", Says::Text), asked("run1"), asked("run2"), by("scout", "two are open", Says::Text)];
        assert_eq!(shown(&all, rows(&all)), [("m1", false), ("run1", false), ("run2", false), ("two are open", false)]);
        assert_eq!(chat(&all[..3]).last_in_group().map(|m| m.id.as_str()), Some("m1"));
    }

    #[test]
    fn a_question_and_a_failure_of_a_bot_another_asked_are_shown_to_the_user() {
        let all = [by("scout", "asks", Says::Passed), under("asks", by("patch", "which?", Says::Ask)), under("asks", by("tally", "failed", Says::Ended))];
        assert_eq!(shown(&all, rows(&all)), [("asks", false), ("which?", false), ("failed", false)]);
    }

    #[test]
    fn a_bot_has_answered_once_it_told_or_ended() {
        let mut all = talk();
        assert_eq!(chat(&all).answered(&all[2]), 1);
        all.push(under("asks", by("tally", "counting", Says::Text)));
        assert_eq!(chat(&all).answered(&all[2]), 1, "it is still at it");
        all.push(under("asks", by("tally", "stopped", Says::Ended)));
        assert_eq!(chat(&all).answered(&all[2]), 2);
    }

    #[test]
    fn what_a_draw_looks_for_follows_every_change_to_the_messages() {
        let all = talk();
        let mut c = chat(&all[3..]);
        assert_eq!((c.asking("asks").is_some(), c.thread_ids()), (false, &["t1".to_string()][..]));
        c.before(all[..3].to_vec(), false);
        assert_eq!((c.asking("asks").map(|m| m.id.as_str()), c.answered(&all[2])), (Some("asks"), 1));
        let ask = Message { seq: 9, ask: Some(Permission::default()), ..by("patch", "which?", Says::Ask) };
        c.put(ask.clone());
        assert_eq!(c.open_asks().map(|m| m.id.as_str()).collect::<Vec<_>>(), ["which?"]);
        c.put(Message { closed: true, ..ask });
        assert_eq!(c.open_asks().count(), 0);
    }

    #[test]
    fn the_users_pick_reads_as_their_own_message_unless_it_already_is_one() {
        let input = json!({"questions": [{"question": "To whom?", "options": [{"label": "All"}]}]});
        let ask = Permission { tool_name: "AskUserQuestion".into(), detail: crate::Detail { input, ..Default::default() }, ..Default::default() };
        let answer = serde_json::from_value(json!({"answers": {"To whom?": "All"}})).unwrap();
        let mut m = Message { ask: Some(ask), closed: true, answer: Some(answer), ..by("patch", "asks", Says::Ask) };
        assert!(rows(std::slice::from_ref(&m)).contains(&Row::Answered(0)));
        m.late = true;
        assert!(!rows(std::slice::from_ref(&m)).contains(&Row::Answered(0)));
    }

    #[test]
    fn what_a_thread_made_goes_under_the_last_word_of_the_bot_the_user_hears_it_from() {
        let mut all = talk();
        assert_eq!(reports(&all), HashMap::from([("so far".to_string(), vec!["t1".to_string()])]));
        all.extend([by("", "m2", Says::Text), by("scout", "later", Says::Text)]);
        assert_eq!(reports(&all).keys().collect::<Vec<_>>(), ["so far"]);
        let own = [Message { thread_ids: vec!["t2".into()], ..by("patch", "card", Says::Threads) }];
        assert_eq!(reports(&own), HashMap::from([("card".to_string(), vec!["t2".to_string()])]));
    }

    #[test]
    fn a_name_is_offered_only_for_the_word_being_typed_after_an_at() {
        assert_eq!(naming("@"), Some((0, "")));
        assert_eq!(naming("ask @Pa"), Some((4, "Pa")));
        assert_eq!([naming("me@example"), naming("@Patch can"), naming("no")], [None, None, None]);
    }

    #[test]
    fn the_longest_name_that_fits_is_the_one_named() {
        let names = ["Pat", "Pat Two"];
        let found = |text: &'static str| named(text, &names).into_iter().map(|r| &text[r]).collect::<Vec<_>>();
        assert_eq!(found("@pat two and @Pat, @ALL"), ["@pat two", "@Pat", "@ALL"]);
        assert!(found("me@pat.com @Patrick @é").is_empty());
        assert_eq!(named("@đạt, @ĐẠT", &["Đạt"]).len(), 2, "a name pocketd calls shows as one");
        assert!(same_name("đạt", "Đạt") && !same_name("Đạt", "Đạt 2") && !same_name("Đạt 2", "Đạt"));
        assert_eq!(found("> @Pat Two did\n\n@Pat ok?"), ["@Pat"], "a quoted line calls nobody");
    }

    #[test]
    fn bots_that_may_do_more_than_another_of_the_group_are_told_apart() {
        let bots = ["", "ask", "auto", "full"].map(|access| Bot { id: access.into(), access: access.into(), ..Bot::default() });
        let ids = |of: &[&Bot]| wider(of).iter().map(|b| b.id.clone()).collect::<Vec<_>>();
        assert_eq!(ids(&bots.iter().collect::<Vec<_>>()), ["auto", "full"]);
        assert_eq!(ids(&[&bots[2], &bots[3]]), ["full"]);
        assert!(ids(&[&bots[0], &bots[1]]).is_empty());
        assert!(ids(&[]).is_empty());
    }
}
