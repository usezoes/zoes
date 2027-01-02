//! What is said in a bot's main chat and in its threads, and how that reads as a chat.

use crate::{Permission, Question};
use serde::{Deserialize, Serialize};
use std::collections::{BTreeMap, HashMap, HashSet};

/// Who wrote a message.
#[derive(Deserialize, Default, Clone, Copy, Debug, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub enum From {
    User,
    /// The agent of the chat the message is in.
    #[default]
    Bot,
    /// The main chat, writing in a thread.
    Main,
    /// Another thread.
    Thread,
    Automation,
    /// The bot `peer_id`.
    Teammate,
    #[serde(other)]
    Unknown,
}

#[derive(Deserialize, Default, Clone, Copy, Debug, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub enum Says {
    #[default]
    Text,
    /// Shows the threads the bot started in one turn.
    Threads,
    /// The bot passed something on to a thread, or to the bot `peer_id`.
    Passed,
    Ask,
    /// A thread's work, or a teammate's, ended without an answer.
    Ended,
    /// What a teammate answered.
    Answer,
    /// A teammate waits for the user, in its own chat.
    Waits,
    /// The bot made the bot `peer_id`, or changed it.
    Made,
    Changed,
    /// The chat went on with a backup model at its usage limit, or came back from one.
    Moved,
    #[serde(other)]
    Unknown,
}

/// One message of a bot's main chat or of a thread. One that comes again with the same id changed.
#[derive(Deserialize, Default, Clone, Debug, PartialEq)]
#[serde(default, rename_all = "camelCase")]
pub struct Message {
    pub id: String,
    pub seq: i64,
    /// The thread it was said in; empty in the main chat.
    pub thread_id: String,
    /// A thread's message that the main chat shows too.
    pub main: bool,
    pub from: From,
    pub kind: Says,
    /// The automation a message is from, or what the bot `peer_id` was called.
    pub title: String,
    pub text: String,
    /// Unix ms.
    pub at: i64,
    /// The threads it is about.
    pub thread_ids: Vec<String>,
    /// The bot on the other side of a message between two, which may be gone.
    pub peer_id: String,
    /// In a group, the bot that wrote it; empty for the user's.
    pub author: String,
    /// In a group, the bots it was for.
    pub to: Vec<String>,
    /// In a group, the message in which one bot asked others for what this is part of.
    pub under: String,
    /// A thread's answer that the main chat was told of, or the bot's that `peer_id` was.
    pub told: bool,
    /// A message of the user's the bot didn't get, for the reason in `error`.
    pub unsent: bool,
    /// A message of the user's that waits for the end of the bot's turn.
    pub queued: bool,
    pub error: String,
    pub ask: Option<Permission>,
    /// A question the bot went on without an answer to, which still takes one until it is closed.
    pub late: bool,
    pub closed: bool,
    pub answer: Option<Answer>,
    /// At most one of each author.
    pub reactions: Vec<Reaction>,
    /// The images the user sent with it, by the desktop's keys for them.
    pub images: Vec<String>,
    /// The message the user answers with it.
    pub reply: Option<Quote>,
    /// When the user pinned it, in unix ms; 0 for one that isn't pinned.
    pub pinned_at: i64,
}

/// `text` with its line breaks and runs of spaces as one space each.
pub fn one_line(text: &str) -> String {
    text.split_whitespace().collect::<Vec<_>>().join(" ")
}

/// What a message was when it was answered.
#[derive(Serialize, Deserialize, Default, Clone, Debug, PartialEq)]
#[serde(default)]
pub struct Quote {
    pub id: String,
    /// "user", or a bot's id.
    pub by: String,
    /// Its start.
    pub text: String,
    /// Its first image.
    pub image: String,
}

/// What the user writes to a bot or a group.
#[derive(Serialize, Deserialize, Default, Clone, Debug, PartialEq)]
#[serde(default)]
pub struct Said {
    pub text: String,
    /// By the desktop's keys for them.
    pub images: Vec<String>,
    pub reply: Option<Quote>,
}

impl Said {
    pub fn of(m: &Message) -> Self {
        Self { text: m.text.clone(), images: m.images.clone(), reply: m.reply.clone() }
    }

    pub fn is_empty(&self) -> bool {
        self.text.is_empty() && self.images.is_empty()
    }
}

/// A message of the user's that its pocketd sends once the bot or the group it is for is resumed.
#[derive(Deserialize, Default, Clone, Debug, PartialEq)]
#[serde(default, rename_all = "camelCase")]
pub struct Waiting {
    pub id: String,
    /// The bot whose main chat it is for, or the thread or the group.
    pub chat_id: String,
    #[serde(flatten)]
    pub said: Said,
}

/// An emoji on a message, `by` "user" or a bot's id.
#[derive(Deserialize, Default, Clone, Debug, PartialEq)]
#[serde(default)]
pub struct Reaction {
    pub emoji: String,
    pub by: String,
}

impl Reaction {
    fn mine(&self) -> bool {
        self.by == "user"
    }
}

/// An emoji on a message, with who put it there and whether the user did.
#[derive(Clone, Debug, PartialEq)]
pub struct Reacted {
    pub emoji: String,
    pub by: Vec<String>,
    pub mine: bool,
}

/// How the user answered an ask; none on a closed one is an ask that went away.
#[derive(Deserialize, Default, Clone, Debug, PartialEq)]
#[serde(default)]
pub struct Answer {
    pub decision: String,
    pub option: String,
    pub message: String,
    pub answers: HashMap<String, String>,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Side {
    /// Said to the chat's agent.
    Right,
    Left,
}

impl Message {
    /// What it says in a line, or asks; empty for images alone.
    pub fn gist(&self) -> String {
        let asked = self.ask.as_ref().filter(|_| self.text.is_empty()).and_then(|a| a.questions().into_iter().next());
        one_line(&asked.map_or_else(|| self.text.clone(), |q| q.question))
    }

    /// Its reactions with the same emoji as one, in the order each emoji came.
    pub fn reacted(&self) -> Vec<Reacted> {
        let mut out: Vec<Reacted> = Vec::new();
        for r in &self.reactions {
            match out.iter_mut().find(|x| x.emoji == r.emoji) {
                Some(x) => {
                    x.by.push(r.by.clone());
                    x.mine |= r.mine();
                }
                None => out.push(Reacted { emoji: r.emoji.clone(), by: vec![r.by.clone()], mine: r.mine() }),
            }
        }
        out
    }

    pub fn my_reaction(&self) -> Option<&str> {
        self.reactions.iter().find(|r| r.mine()).map(|r| r.emoji.as_str())
    }

    /// Whether it is a thread's answer, where `main` is whether the main chat shows it.
    pub fn answers(&self, main: bool) -> bool {
        main && self.kind == Says::Text && self.from == From::Bot && !self.thread_id.is_empty()
    }

    /// Whether it passed between a thread and the main chat or another thread, or between two bots, not to or from the user, or says what
    /// became of a bot.
    pub fn relayed(&self, main: bool) -> bool {
        matches!(self.kind, Says::Passed | Says::Made | Says::Changed) || matches!(self.from, From::Main | From::Thread | From::Teammate) || self.answers(main)
    }

    /// Whether it is a line that says how something ended, a permission that was answered or a thread's own stop, or which model goes on.
    pub(crate) fn is_line(&self, main: bool) -> bool {
        let answered = self.closed && self.ask.as_ref().is_some_and(|a| a.questions().is_empty());
        (self.kind == Says::Ask && answered) || (self.kind == Says::Ended && !main) || self.kind == Says::Moved
    }

    /// Whether it is a line that names another bot.
    fn names_peer(&self, main: bool) -> bool {
        self.relayed(main) && !self.peer_id.is_empty()
    }

    /// `None` for a line between the bubbles.
    fn side(&self, main: bool) -> Option<Side> {
        match self.from {
            _ if self.relayed(main) || self.is_line(main) => None,
            From::Automation => None,
            From::User => Some(Side::Right),
            _ => Some(Side::Left),
        }
    }

    /// Whether the chat has a row for it: what a thread was asked is on its card in the main chat, and a permission that
    /// went away unanswered is nothing to read.
    pub(crate) fn has_row(&self, main: bool) -> bool {
        let gone = self.kind == Says::Ask && self.is_line(main) && self.answer.is_none();
        self.kind != Says::Unknown && self.from != From::Unknown && !(main && self.from == From::Main) && !gone
    }

    /// What it asks, while the bot waits for the user.
    pub fn open_ask(&self) -> Option<&Permission> {
        self.ask.as_ref().filter(|_| self.kind == Says::Ask && !self.closed && !self.late)
    }
}

/// How many messages an unanswered question keeps held, itself included.
const ASKED: usize = 2000;

/// The messages of a main chat or a thread that this desktop holds, oldest first.
#[derive(Default, Debug)]
pub struct Chat {
    pub messages: Vec<Message>,
    /// Whether there are messages before these.
    pub older: bool,
    /// Whether its newest page has come.
    pub loaded: bool,
    /// Goes up with each change to the messages.
    pub revision: u64,
    /// What a group draws from all of the messages, worked out as they change and not at each draw.
    pub(crate) digest: Digest,
    /// Asked for since this link opened.
    pub(crate) asked: bool,
    pub(crate) asked_older: bool,
}

/// Where the messages that a draw looks for are, so that it costs what it shows and not what is held.
#[derive(Default, Debug, PartialEq)]
pub(crate) struct Digest {
    /// Those that wait for the user's answer.
    pub asks: Vec<usize>,
    /// The threads started by any, in no order.
    pub threads: Vec<String>,
    /// What a bot asked others, by its id: itself, then all that was said under it.
    pub under: HashMap<String, Vec<usize>>,
    /// Whether what each bot said last was to another bot, by the bot's id.
    pub to_mate: HashMap<String, bool>,
}

impl Digest {
    fn of(messages: &[Message]) -> Self {
        let mut d = Self::default();
        for (ix, m) in messages.iter().enumerate() {
            if m.open_ask().is_some() {
                d.asks.push(ix);
            }
            d.threads.extend(m.thread_ids.iter().cloned());
            if m.kind == Says::Text {
                match d.to_mate.get_mut(&m.author) {
                    Some(last) => *last = m.between(),
                    None => _ = d.to_mate.insert(m.author.clone(), m.between()),
                }
            }
            // One said under another that isn't held goes with none.
            if let Some(all) = d.under.get_mut(&m.under) {
                all.push(ix);
            }
            if m.kind == Says::Passed {
                d.under.insert(m.id.clone(), vec![ix]);
            }
        }
        d
    }
}

impl Chat {
    fn changed(&mut self) {
        self.revision += 1;
        let known = std::mem::replace(&mut self.digest, Digest::of(&self.messages));
        // What messages let go of since began or said last still counts.
        let gone: Vec<String> = known.threads.into_iter().filter(|t| !self.digest.threads.contains(t)).collect();
        self.digest.threads.extend(gone);
        for (bot, last) in known.to_mate {
            self.digest.to_mate.entry(bot).or_insert(last);
        }
    }

    /// Adds `m`, or puts it in the place of the one it changed.
    pub(crate) fn put(&mut self, m: Message) {
        let seq = m.seq;
        // One that changed before those held comes with its own page.
        if self.older && self.messages.first().is_some_and(|first| seq < first.seq) {
            return;
        }
        // What changes is nearly always the last.
        match self.messages.iter_mut().rev().find(|x| x.id == m.id) {
            Some(x) if x.seq == seq => *x = m,
            Some(x) => {
                *x = m;
                self.messages.sort_by_key(|m| m.seq);
            }
            None => {
                let at = self.messages.partition_point(|x| x.seq <= seq);
                self.messages.insert(at, m);
            }
        }
        self.changed();
    }

    /// Takes the newest page, which stands for all held up to its last message: a link that was down may have missed some.
    pub(crate) fn newest(&mut self, page: Vec<Message>, older: bool) {
        let last = page.last().map_or(0, |m| m.seq);
        // What the user wrote is held as the newest until pocketd has it.
        let after: Vec<Message> = self.messages.drain(..).filter(|m| m.seq > last && !page.iter().any(|p| p.id == m.id)).collect();
        self.messages = page;
        after.into_iter().for_each(|m| self.put(m));
        (self.older, self.loaded) = (older, true);
        self.changed();
    }

    /// Drops the messages shown before pocketd had them whose id `is_it` says so of.
    pub(crate) fn take_back(&mut self, is_it: impl Fn(&str) -> bool) {
        let held = self.messages.len();
        self.messages.retain(|m| m.seq != i64::MAX || !is_it(&m.id));
        if held != self.messages.len() {
            self.changed();
        }
    }

    pub(crate) fn before(&mut self, page: Vec<Message>, older: bool) {
        self.asked_older = false;
        self.older = older;
        let first = self.messages.first().map_or(i64::MAX, |m| m.seq);
        self.messages.splice(0..0, page.into_iter().filter(|m| m.seq < first));
        self.changed();
    }

    /// Lets go of the messages before `at`, which are asked for again once they are scrolled to, and says whether it did.
    /// One that waits for the user's answer stays, with up to `ASKED` in all.
    pub(crate) fn let_go(&mut self, at: usize) -> bool {
        let ask = self.digest.asks.first().filter(|_| self.messages.len() <= ASKED);
        let at = ask.map_or(at, |ask| at.min(*ask));
        // The page on its way goes before the first held now.
        if at == 0 || !self.loaded || self.asked_older {
            return false;
        }
        self.messages.drain(..at);
        self.messages.shrink_to_fit();
        self.older = true;
        self.changed();
        true
    }

    /// What the bot said or was told last in its main chat, for its row in the list.
    pub fn last_said(&self) -> Option<&Message> {
        self.messages.iter().rev().find(|m| m.kind == Says::Text && !matches!(m.from, From::Automation | From::Teammate) && m.thread_id.is_empty())
    }

    /// What `thread` was started with, which comes with the main chat.
    pub fn brief(&self, thread: &str) -> Option<&Message> {
        self.messages.iter().find(|m| m.from == From::Main && m.thread_id == thread)
    }

    /// Whether its bot last worked for a teammate, which hears of it, and not for the user.
    pub fn worked_for_teammate(&self) -> bool {
        let mut own = self.messages.iter().rev().filter(|m| m.thread_id.is_empty());
        let Some(last) = own.next() else { return false };
        if last.from == From::Bot && last.told {
            return true;
        }
        let asked = [last].into_iter().chain(own).find(|m| matches!(m.from, From::User | From::Automation | From::Teammate) || m.told);
        asked.is_some_and(|m| m.from == From::Teammate && m.kind == Says::Text)
    }

    /// The row of `rows` that shows the message `id`.
    pub fn row_of(&self, rows: &[Row], id: &str) -> Option<usize> {
        let at = self.messages.iter().position(|m| m.id == id)?;
        rows.iter().position(|r| match r {
            Row::Said { ix, .. } => *ix == at,
            Row::Answers { first, last, .. } => (*first..=*last).contains(&at),
            Row::Time { .. } | Row::Answered(_) => false,
        })
    }

    /// The ask of the thread `thread`, or of the main chat for "", that waits for the user.
    pub fn asks(&self, thread: &str) -> Option<&Permission> {
        self.messages.iter().rev().filter(|m| m.thread_id == thread).find_map(Message::open_ask)
    }
}

/// One row of a chat.
#[derive(Clone, Copy, Debug, PartialEq)]
pub enum Row {
    /// When the message `ix` under it was said, in unix ms.
    Time { ix: usize, at: i64 },
    /// The message `ix`.
    Said { ix: usize, gap: Gap },
    /// The threads' answers among the messages `first` to `last`, as one line.
    Answers { first: usize, last: usize, gap: Gap },
    /// In a group, how the user answered what the message `ix` asks.
    Answered(usize),
}

/// How far a row is from the one above.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Gap {
    Wide,
    /// Under a thread's answer, which the row goes on from.
    After,
    /// Under a bubble of the same side, or a line between two bots under another.
    Near,
}

/// How long a silence is before the chat says the time again.
pub(crate) const PAUSE: i64 = 30 * 60_000;

/// How many answers in a row become one line.
const MANY: usize = 3;

/// The rows of a main chat, for `main`, or of a thread.
pub fn rows(messages: &[Message], main: bool) -> Vec<Row> {
    let mut rows = Vec::with_capacity(messages.len() + 1);
    let mut before: Option<&Message> = None;
    // Where the answers that end `rows` start.
    let mut run = 0;
    for (ix, m) in messages.iter().enumerate().filter(|(_, m)| m.has_row(main)) {
        let paused = before.is_none_or(|b| m.at - b.at >= PAUSE);
        if paused && m.at > 0 {
            rows.push(Row::Time { ix, at: m.at });
        }
        let gap = match before.filter(|_| !paused) {
            Some(b) if b.answers(main) && m.from == From::Bot => Gap::After,
            Some(b) if m.side(main).is_some() && b.side(main) == m.side(main) => Gap::Near,
            Some(b) if m.names_peer(main) && b.names_peer(main) => Gap::Near,
            _ => Gap::Wide,
        };
        if !m.answers(main) || gap != Gap::After {
            run = rows.len();
        }
        rows.push(Row::Said { ix, gap });
        before = Some(m);
        if m.answers(main) && (rows.len() - run >= MANY || matches!(rows[run], Row::Answers { .. })) {
            let (first, gap) = match rows[run] {
                Row::Said { ix, gap } | Row::Answers { first: ix, gap, .. } => (ix, gap),
                Row::Time { .. } | Row::Answered(_) => unreachable!("a run starts at an answer"),
            };
            rows.truncate(run);
            rows.push(Row::Answers { first, last: ix, gap });
        }
    }
    rows
}

/// The messages that what a thread made is shown under, by id: each thread's last answer in a main chat, for `main`; in a
/// thread, its agent's last word while nothing came after it.
pub fn reports(messages: &[Message], main: bool) -> HashSet<String> {
    if !main {
        let last = messages.iter().rev().find(|m| m.has_row(false));
        return last.filter(|m| m.kind == Says::Text && m.from == From::Bot).map(|m| m.id.clone()).into_iter().collect();
    }
    let mut threads = HashSet::new();
    messages.iter().rev().filter(|m| m.answers(true) && threads.insert(m.thread_id.as_str())).map(|m| m.id.clone()).collect()
}

/// A row's name, the same while the messages around it change.
pub fn row_id(messages: &[Message], row: Row) -> String {
    match row {
        Row::Time { ix, .. } => format!("over {}", messages[ix].id),
        Row::Said { ix, .. } => messages[ix].id.clone(),
        Row::Answered(ix) => format!("{} answered", messages[ix].id),
        Row::Answers { first, last, .. } => format!("{} to {}", messages[first].id, messages[last].id),
    }
}

/// What the user said so far to an ask's questions, by the question's place, and the one they are at.
#[derive(Default, Clone, Debug, PartialEq)]
pub struct Picks {
    said: BTreeMap<usize, Vec<String>>,
    at: usize,
}

impl Picks {
    /// The question to show.
    pub fn at(&self) -> usize {
        self.at
    }

    pub fn has(&self, question: usize, label: &str) -> bool {
        self.said.get(&question).is_some_and(|p| p.iter().any(|l| l == label))
    }

    /// What was said to `question` in one line; `None` before it was.
    pub fn said(&self, question: usize) -> Option<String> {
        self.said.get(&question).map(|p| p.join(", "))
    }

    /// Picks `label` for the question shown, or takes it back where several can be picked.
    pub fn pick(&mut self, questions: &[Question], label: &str) {
        let picked = self.said.entry(self.at).or_default();
        let multi = questions.get(self.at).is_some_and(|q| q.multi_select);
        match picked.iter().position(|l| l == label) {
            Some(at) if multi => _ = picked.remove(at),
            _ if multi => picked.push(label.into()),
            _ => *picked = vec![label.into()],
        }
        if picked.is_empty() {
            self.said.remove(&self.at);
        }
    }

    /// Says `text` to the question shown, beside the picks of one that takes several.
    pub fn write(&mut self, questions: &[Question], text: &str) {
        let said = self.said.entry(self.at).or_default();
        let options = questions.get(self.at).filter(|q| q.multi_select).map(|q| q.options.as_slice()).unwrap_or_default();
        said.retain(|s| options.iter().any(|o| o.label == *s));
        said.push(text.into());
    }

    /// Goes on from the question shown once it has an answer; the answers when it was the last.
    pub fn next(&mut self, questions: &[Question]) -> Option<HashMap<String, String>> {
        if self.said.contains_key(&self.at) && self.at + 1 < questions.len() {
            self.at += 1;
            return None;
        }
        self.answers(questions)
    }

    pub fn back(&mut self) {
        self.at = self.at.saturating_sub(1);
    }

    /// Each answer by its question, once every question has one.
    fn answers(&self, questions: &[Question]) -> Option<HashMap<String, String>> {
        questions.iter().enumerate().map(|(i, q)| Some((q.question.clone(), self.said(i)?))).collect()
    }
}

/// Whether a pick answers `questions` at once, with nothing more to say.
pub fn answers_at_once(questions: &[Question]) -> bool {
    matches!(questions, [q] if !q.multi_select)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::Choice;

    fn says(id: &str, seq: i64, from: From, at_min: i64) -> Message {
        Message { id: id.into(), seq, from, at: at_min * 60_000 + 1, ..Default::default() }
    }

    fn ids(c: &Chat) -> Vec<&str> {
        c.messages.iter().map(|m| m.id.as_str()).collect()
    }

    #[test]
    fn a_message_that_comes_again_takes_its_own_place() {
        let mut c = Chat::default();
        c.put(says("sent", i64::MAX, From::User, 0));
        c.put(says("a", 2, From::Bot, 0));
        c.put(Message { text: "more".into(), ..says("a", 2, From::Bot, 0) });
        c.put(says("sent", 1, From::User, 0));
        assert_eq!((ids(&c), c.messages[1].text.as_str()), (vec!["sent", "a"], "more"));
    }

    #[test]
    fn a_page_replaces_what_is_held_but_what_was_said_after_it() {
        let mut c = Chat::default();
        [says("gone", 1, From::Bot, 0), says("new", 9, From::Bot, 0), says("mine", i64::MAX, From::User, 0)].into_iter().for_each(|m| c.put(m));
        c.newest(vec![says("x", 7, From::Bot, 0), says("y", 8, From::Bot, 0)], true);
        assert_eq!((ids(&c), c.older), (vec!["x", "y", "new", "mine"], true));
        c.before(vec![says("w", 6, From::Bot, 0), says("x", 7, From::Bot, 0)], false);
        assert_eq!((ids(&c), c.older), (vec!["w", "x", "y", "new", "mine"], false));
    }

    #[test]
    fn what_a_chat_let_go_of_comes_back_as_older_messages() {
        let mut c = Chat::default();
        c.newest((1..=6).map(|n| says(&n.to_string(), n, From::Bot, 0)).collect(), false);
        c.let_go(4);
        assert_eq!((ids(&c), c.older), (vec!["5", "6"], true));
        c.put(says("2", 2, From::Bot, 0));
        assert_eq!(ids(&c), ["5", "6"], "one that changed before them would hide what is between");
        c.before(vec![says("3", 3, From::Bot, 0), says("4", 4, From::Bot, 0)], true);
        assert_eq!(ids(&c), ["3", "4", "5", "6"]);
    }

    #[test]
    fn a_group_still_knows_the_threads_and_the_last_words_it_let_go_of() {
        let to_mate = Message { author: "b1".into(), to: vec!["b2".into()], under: "x".into(), thread_ids: vec!["t".into()], ..says("1", 1, From::Bot, 0) };
        let mut c = Chat::default();
        c.newest(vec![to_mate, says("2", 2, From::User, 0)], false);
        assert!(c.worked_for_mate("b1"));
        c.let_go(1);
        assert_eq!((c.thread_ids(), c.worked_for_mate("b1")), (&["t".to_string()][..], true));
        c.put(Message { author: "b1".into(), ..says("3", 3, From::Bot, 0) });
        assert!(!c.worked_for_mate("b1"));
    }

    #[test]
    fn a_chat_keeps_what_still_waits_for_the_users_answer() {
        let mut c = Chat::default();
        let ask = Message { kind: Says::Ask, ask: Some(Permission::default()), ..says("2", 2, From::Bot, 0) };
        c.newest(vec![says("1", 1, From::Bot, 0), ask, says("3", 3, From::Bot, 0)], false);
        c.let_go(2);
        assert_eq!(ids(&c), ["2", "3"]);
        assert!(!c.let_go(1));
        c.newest(c.messages.clone().into_iter().chain((4..=ASKED as i64 + 2).map(|n| says(&n.to_string(), n, From::Bot, 0))).collect(), true);
        c.let_go(ASKED - 1);
        assert_eq!(c.messages.len(), 2, "but not without end");
    }

    #[test]
    fn what_a_thread_made_goes_under_its_last_answer_or_its_last_word() {
        let answer = |id: &str, seq, thread: &str| Message { thread_id: thread.into(), ..says(id, seq, From::Bot, 0) };
        let main = [answer("a1", 1, "a"), answer("b1", 2, "b"), answer("a2", 3, "a"), says("own", 4, From::Bot, 0)];
        assert_eq!(reports(&main, true), HashSet::from(["b1".to_string(), "a2".into()]));

        let mut thread = vec![answer("x", 1, "a"), answer("y", 2, "a")];
        assert_eq!(reports(&thread, false), HashSet::from(["y".to_string()]));
        thread.push(Message { thread_id: "a".into(), ..says("more", 3, From::User, 0) });
        assert!(reports(&thread, false).is_empty(), "it was given more to do");
    }

    #[test]
    fn neighbours_of_one_side_close_up_until_the_other_speaks_or_time_passes() {
        let list = [
            says("a", 1, From::User, 0),
            says("b", 2, From::Bot, 1),
            says("c", 3, From::Bot, 1),
            Message { kind: Says::Passed, ..says("d", 4, From::Bot, 1) },
            says("e", 5, From::Bot, 1),
            says("f", 6, From::Bot, 40),
        ];
        let near = |r: &Row| matches!(r, Row::Said { gap: Gap::Near, .. });
        let rows = rows(&list, true);
        assert_eq!(rows.iter().filter(|r| matches!(r, Row::Time { .. })).count(), 2);
        let close: Vec<String> = rows.iter().filter(|r| near(r)).map(|r| row_id(&list, *r)).collect();
        assert_eq!(close, ["c"]);
    }

    #[test]
    fn the_time_over_a_message_just_sent_stays_the_same_row_once_pocketd_says_when_it_came() {
        let ids = |at: i64| {
            let list = [says("a", 1, From::Bot, 0), Message { at, ..says("b", 2, From::User, 0) }];
            rows(&list, true).iter().map(|r| row_id(&list, *r)).collect::<Vec<_>>()
        };
        let sent = ids(PAUSE * 2);
        assert_eq!((sent.len(), &sent), (4, &ids(PAUSE * 2 + 40)));
    }

    #[test]
    fn a_line_that_says_how_something_ended_parts_the_bubbles_around_it() {
        let ask = Message { kind: Says::Ask, ask: Some(Permission::default()), ..says("b", 2, From::Bot, 0) };
        let near = |m: Message, main| {
            let list = [says("a", 1, From::Bot, 0), m, says("c", 3, From::Bot, 0)];
            rows(&list, main).iter().filter(|r| matches!(r, Row::Said { gap: Gap::Near, .. })).count()
        };
        assert_eq!(near(ask.clone(), true), 2);
        assert_eq!(near(Message { closed: true, answer: Some(Answer::default()), ..ask }, true), 0);
        let ended = Message { kind: Says::Ended, ..says("b", 2, From::Bot, 0) };
        assert_eq!((near(ended.clone(), true), near(ended, false)), (2, 0));
        let moved = Message { kind: Says::Moved, ..says("b", 2, From::Bot, 0) };
        assert_eq!((near(moved.clone(), true), near(moved, false)), (0, 0));
    }

    #[test]
    fn a_permission_that_went_away_unanswered_leaves_no_row_and_no_time() {
        let ask = Message { kind: Says::Ask, ask: Some(Permission::default()), closed: true, ..says("b", 2, From::Bot, 40) };
        let of = |ask: Message| rows(&[says("a", 1, From::Bot, 0), ask], false).len();
        assert_eq!((of(ask.clone()), of(Message { answer: Some(Answer::default()), ..ask })), (2, 4));
    }

    #[test]
    fn the_same_emoji_of_two_authors_is_one_with_a_count() {
        let by = |emoji: &str, by: &str| Reaction { emoji: emoji.into(), by: by.into() };
        let m = Message { reactions: vec![by("🎉", "b1"), by("🎉", "user")], ..Default::default() };
        assert_eq!((m.reacted(), m.my_reaction()), (vec![Reacted { emoji: "🎉".into(), by: vec!["b1".into(), "user".into()], mine: true }], Some("🎉")));
        let m = Message { reactions: vec![by("👀", "b1")], ..Default::default() };
        assert_eq!((m.reacted()[0].mine, m.my_reaction()), (false, None));
    }

    #[test]
    fn a_turn_for_a_teammate_is_told_from_one_for_the_user() {
        let request = || says("q", 1, From::Teammate, 0);
        let answered = || Message { told: true, ..says("a", 2, From::Bot, 0) };
        let chat = |list: Vec<Message>| Chat { messages: list, ..Default::default() }.worked_for_teammate();
        assert!(chat(vec![request()]) && chat(vec![request(), says("w", 2, From::Bot, 0)]) && chat(vec![request(), answered()]));
        assert!(!chat(vec![request(), answered(), says("nudge", 3, From::Bot, 0)]), "it spoke up on its own since");
        assert!(!chat(vec![request(), says("u", 2, From::User, 0), says("w", 3, From::Bot, 0)]));
        let heard = Message { kind: Says::Answer, ..says("h", 1, From::Teammate, 0) };
        assert!(!chat(vec![heard, says("w", 2, From::Bot, 0)]), "the user is told what a teammate answered");
        assert!(!chat(vec![]));
    }

    #[test]
    fn what_bots_say_to_each_other_is_a_line_and_not_the_chats_last_word() {
        let mut c = Chat::default();
        [says("b", 1, From::Bot, 0), says("q", 2, From::Teammate, 0), Message { kind: Says::Waits, ..says("w", 3, From::Teammate, 0) }]
            .into_iter()
            .for_each(|m| c.put(m));
        assert!(c.messages[1].relayed(true) && c.messages[2].relayed(true));
        assert_eq!((c.last_said().map(|m| m.id.as_str()), rows(&c.messages, true).len()), (Some("b"), 4));
    }

    #[test]
    fn lines_between_bots_that_follow_each_other_sit_close() {
        let line = |id: &str, at: i64| Message { kind: Says::Passed, peer_id: "b2".into(), at, ..says(id, at, From::Bot, 0) };
        let gaps: Vec<_> = rows(&[says("a", 1, From::Bot, 0), line("p", 2), line("q", 3)], true)
            .into_iter()
            .filter_map(|r| if let Row::Said { gap, .. } = r { Some(gap) } else { None })
            .collect();
        assert_eq!(gaps[1..], [Gap::Wide, Gap::Near]);
    }

    fn of(thread: &str, m: Message) -> Message {
        Message { thread_id: thread.into(), main: true, ..m }
    }

    #[test]
    fn three_answers_in_a_row_become_one_line_and_two_stay_apart() {
        let answer = |id: &str, seq| of(id, says(id, seq, From::Bot, 0));
        let mut list = vec![says("u", 1, From::User, 0), answer("a", 2), answer("b", 3)];
        let said = |ix, gap| Row::Said { ix, gap };
        assert_eq!(rows(&list, true)[2..], [said(1, Gap::Wide), said(2, Gap::After)]);
        list.extend([of("x", says("brief", 4, From::Main, 0)), answer("c", 5), answer("d", 6), says("e", 7, From::Bot, 0), answer("f", 8)]);
        let got = rows(&list, true);
        assert_eq!(got[2..], [Row::Answers { first: 1, last: 5, gap: Gap::Wide }, said(6, Gap::After), said(7, Gap::Wide)]);
        list.push(Message { at: 40 * 60_000, ..answer("g", 9) });
        assert_eq!(rows(&list, true).last(), Some(&said(8, Gap::Wide)), "a pause parts them");
    }

    #[test]
    fn a_brief_is_a_line_in_its_thread_and_on_the_card_in_the_main_chat() {
        let brief = of("t", says("brief", 2, From::Main, 0));
        let list = [says("u", 1, From::User, 0), brief.clone(), of("t", says("a", 3, From::Bot, 0))];
        assert_eq!((rows(&list, true).len(), rows(&list, false).len()), (3, 4));
        assert!(brief.relayed(false) && list[2].relayed(true) && !list[2].relayed(false));
        let mut c = Chat::default();
        list.into_iter().for_each(|m| c.put(m));
        assert_eq!((c.brief("t"), c.brief("other")), (Some(&brief), None));
        assert_eq!(c.last_said().map(|m| m.id.as_str()), Some("u"), "a thread's words aren't the main chat's");
    }

    #[test]
    fn a_message_of_a_kind_made_later_is_left_out() {
        let later: Message = serde_json::from_str(r#"{"id":"m","from":"bot","kind":"poll"}"#).unwrap();
        assert_eq!((later.kind, rows(&[later], true).len()), (Says::Unknown, 0));
    }

    fn q(question: &str, multi_select: bool) -> Question {
        let options = ["A", "B"].map(|label| Choice { label: label.into(), ..Default::default() }).into();
        Question { question: question.into(), options, multi_select, ..Default::default() }
    }

    #[test]
    fn questions_are_shown_one_at_a_time_and_answered_with_the_last() {
        let list = [q("One?", false), q("Two?", true)];
        let mut p = Picks::default();
        assert_eq!((p.next(&list), p.at()), (None, 0));
        p.pick(&list, "A");
        assert_eq!((p.next(&list), p.at(), p.said(0).as_deref()), (None, 1, Some("A")));
        assert_eq!((p.next(&list), p.at()), (None, 1));
        ["A", "B", "A"].iter().for_each(|label| p.pick(&list, label));
        assert_eq!(p.next(&list), Some([("One?".into(), "A".into()), ("Two?".into(), "B".into())].into()));
        assert!(answers_at_once(&list[..1]) && !answers_at_once(&list) && !answers_at_once(&list[1..]));
    }

    #[test]
    fn going_back_changes_an_answer_and_keeps_the_others() {
        let list = [q("One?", false), q("Two?", false)];
        let mut p = Picks::default();
        p.pick(&list, "A");
        p.next(&list);
        p.pick(&list, "B");
        p.back();
        p.back();
        p.pick(&list, "B");
        assert_eq!((p.at(), p.has(0, "A"), p.has(0, "B")), (0, false, true));
        p.next(&list);
        assert_eq!(p.next(&list), Some([("One?".into(), "B".into()), ("Two?".into(), "B".into())].into()));
    }

    #[test]
    fn what_is_written_answers_the_question_shown_beside_its_picks_when_it_takes_several() {
        let list = [q("One?", false), q("Two?", true)];
        let mut p = Picks::default();
        p.pick(&list, "A");
        p.write(&list, "neither");
        p.next(&list);
        p.pick(&list, "B");
        p.write(&list, "and C");
        p.write(&list, "and D");
        assert_eq!((p.said(0).as_deref(), p.said(1).as_deref()), (Some("neither"), Some("B, and D")));
    }

    #[test]
    fn an_ask_waits_in_its_own_chat_until_it_is_closed() {
        let ask = |id: &str, thread: &str, closed| Message {
            kind: Says::Ask,
            thread_id: thread.into(),
            closed,
            ask: Some(Permission { request_id: id.into(), ..Default::default() }),
            ..says(id, 1, From::Bot, 0)
        };
        let mut c = Chat::default();
        [ask("r1", "t1", true), ask("r2", "t1", false), ask("r3", "", true)].into_iter().for_each(|m| c.put(m));
        assert_eq!(c.asks("t1").map(|p| p.request_id.as_str()), Some("r2"));
        assert!(c.asks("").is_none());
        c.put(Message { late: true, ..ask("r2", "t1", false) });
        assert!(c.asks("t1").is_none(), "what is typed is a message of its own once the bot went on");
    }
}
