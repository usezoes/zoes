use super::outbox::Away;
use crate::status::Status;
use agents::Summary;
use agents::automations::{PullEvent, Schedule};
use agents::bot_chat::{From, Message};
use agents::bots::{MemoryLine, Thread};
use std::collections::HashSet;
use std::hash::Hash;

/// How a thread is going, most urgent first.
#[derive(Clone, Copy, Debug, PartialEq, Eq, PartialOrd, Ord)]
pub(crate) enum Phase {
    Needs,
    Failed,
    Working,
    /// It goes on by itself then, in unix ms, once its account's usage limit has reset.
    Limited(i64),
    /// Its computer can't be reached, so nothing it says is current.
    Away,
    Idle,
    Done,
}

impl Phase {
    /// The mark `done` is outranked by work or a question after it.
    fn of(thread: &Thread, session: Option<&Summary>, online: bool) -> Phase {
        match session.and_then(Status::of) {
            _ if !online && !thread.done => Phase::Away,
            _ if !online => Phase::Done,
            Some(Status::NeedsYou) => Phase::Needs,
            Some(Status::Working) => Phase::Working,
            _ if thread.done => Phase::Done,
            _ if thread.limited_until > 0 => Phase::Limited(thread.limited_until),
            Some(Status::Failed) => Phase::Failed,
            None if !thread.error.is_empty() => Phase::Failed,
            None if thread.agent_id.is_empty() => Phase::Working,
            // Between turns, or before the first.
            _ if thread.owed => Phase::Working,
            _ => Phase::Idle,
        }
    }

    pub(crate) fn wants_you(self) -> bool {
        matches!(self, Phase::Needs | Phase::Failed)
    }

    pub(crate) fn section(self) -> Section {
        match self {
            Phase::Needs | Phase::Failed => Section::Needs,
            Phase::Working | Phase::Limited(_) => Section::Working,
            Phase::Away | Phase::Idle => Section::Idle,
            Phase::Done => Section::Done,
        }
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash)]
pub(crate) enum Section {
    Needs,
    Working,
    Idle,
    Done,
}

impl Section {
    pub(crate) const ALL: [Section; 4] = [Section::Needs, Section::Working, Section::Idle, Section::Done];

    pub(crate) fn name(self) -> &'static str {
        match self {
            Section::Needs => "Needs you",
            Section::Working => "Working",
            Section::Idle => "Idle",
            Section::Done => "Done",
        }
    }
}

/// A row of a list in sections that fold.
#[derive(Clone, Copy, Debug, PartialEq)]
pub(crate) enum Row<S> {
    Head(S, usize),
    /// By its place in what is listed.
    Item(usize),
}

/// The items, each of the section `of` gives it, under the sections of `all` that have any, without those of the `folded` ones.
pub(crate) fn sectioned<S: Copy + Eq + Hash>(all: &[S], of: &[S], folded: &HashSet<S>) -> Vec<Row<S>> {
    let mut rows = Vec::new();
    for section in all {
        let held: Vec<usize> = (0..of.len()).filter(|i| of[*i] == *section).collect();
        if held.is_empty() {
            continue;
        }
        rows.push(Row::Head(*section, held.len()));
        if !folded.contains(section) {
            rows.extend(held.into_iter().map(Row::Item));
        }
    }
    rows
}

/// The threads in `phases` under their sections.
pub(crate) fn thread_rows(phases: &[Phase], folded: &HashSet<Section>) -> Vec<Row<Section>> {
    sectioned(&Section::ALL, &phases.iter().map(|p| p.section()).collect::<Vec<_>>(), folded)
}

/// A thread as it is now, with the session that runs it once that has started.
#[derive(Clone, Copy)]
pub(crate) struct ThreadNow<'a> {
    pub(crate) thread: &'a Thread,
    pub(crate) session: Option<&'a Summary>,
    pub(crate) phase: Phase,
}

impl<'a> ThreadNow<'a> {
    pub(crate) fn new(thread: &'a Thread, session: Option<&'a Summary>, online: bool) -> Self {
        Self { thread, session, phase: Phase::of(thread, session, online) }
    }

    pub(crate) fn title(&self) -> String {
        let named = Some(self.thread.title.clone()).filter(|t| !t.trim().is_empty());
        let named = named.or_else(|| self.session.map(crate::status::title).filter(|t| !t.trim().is_empty()));
        named.unwrap_or_else(|| i18n::t("New thread").into())
    }

    /// When it last moved, in unix ms.
    pub(crate) fn moved_at(&self) -> i64 {
        self.session.map_or(self.thread.created_at, |a| a.updated_at)
    }

    /// Whether it ended a turn the user hasn't looked at.
    pub(crate) fn unread(&self) -> bool {
        self.phase == Phase::Idle && self.session.is_some_and(|a| a.status == "done")
    }

    /// Why it failed.
    pub(crate) fn error(&self) -> &'a str {
        self.session.map_or(self.thread.error.as_str(), |a| a.error.as_str())
    }
}

/// The session of a bot that `id` is, or that works through the sessions that delegated `id`.
pub(crate) fn bot_session<'a>(list: &'a [Summary], id: &str) -> Option<&'a Summary> {
    let find = |id: &str| list.iter().find(|a| a.id == id);
    let mut at = find(id)?;
    for _ in 0..list.len() {
        if !at.bot_id.is_empty() {
            return Some(at);
        }
        at = find(&at.parent)?;
    }
    None
}

/// What a bot's row says under its name.
#[derive(Clone, Debug, PartialEq)]
pub(crate) enum Line {
    Offline,
    Paused,
    /// What the first chat that waits for the user asks, its own before its threads', and how many need the user.
    Asks(String, usize),
    /// So many threads need the user, and none asks anything.
    Need(usize),
    /// It goes on by itself then, in unix ms.
    Limited(i64),
    /// Its last turn ended in this error.
    Failed(String),
    Running(usize),
    You(String),
    Said(String),
}

/// A line of markdown without its marks, for a place that draws none.
fn plain(line: &str) -> String {
    line.trim_start_matches(['#', '>', ' ']).trim_start_matches("- ").replace("**", "").replace('`', "")
}

/// `away` is why it takes no messages, `status` the main chat's, `error` what ended it and `last` what was said in it last, `phases` its threads' and `ask` what the first of all these that waits asks.
pub(crate) fn line(away: Option<Away>, status: Option<Status>, error: &str, last: Option<&Message>, phases: &[Phase], ask: Option<String>) -> Line {
    let need = phases.iter().filter(|p| p.wants_you()).count();
    let running = phases.iter().filter(|p| **p == Phase::Working).count();
    match (away, need, ask) {
        (Some(Away::Offline), ..) => Line::Offline,
        (Some(Away::Paused), ..) => Line::Paused,
        (.., Some(ask)) => Line::Asks(crate::util::first_line(&ask), need + usize::from(status == Some(Status::NeedsYou))),
        (_, 1.., _) => Line::Need(need),
        (Some(Away::Limited(until)), ..) => Line::Limited(until),
        _ if status == Some(Status::Failed) && !error.trim().is_empty() => Line::Failed(crate::util::first_line(error)),
        _ if running > 0 => Line::Running(running),
        _ => match last {
            Some(m) if m.from == From::User => Line::You(crate::util::first_line(&m.text)),
            Some(m) => Line::Said(plain(&crate::util::first_line(&m.text))),
            None => Line::Said(String::new()),
        },
    }
}

#[derive(Clone, Debug, PartialEq, Eq, Hash)]
pub(crate) enum Tab {
    Chat,
    /// By the thread's id.
    Thread(String),
}

/// A bot's row of tabs. The chat can't be closed.
#[derive(Clone, Debug, PartialEq)]
pub(crate) struct Tabs {
    open: Vec<Tab>,
    at: usize,
}

impl Default for Tabs {
    fn default() -> Self {
        Self { open: vec![Tab::Chat], at: 0 }
    }
}

impl Tabs {
    pub(crate) fn iter(&self) -> impl Iterator<Item = &Tab> {
        self.open.iter()
    }

    pub(crate) fn at(&self) -> &Tab {
        &self.open[self.at]
    }

    /// Goes to `tab`, opened last if it wasn't.
    pub(crate) fn open(&mut self, tab: Tab) {
        self.at = self.open.iter().position(|t| *t == tab).unwrap_or_else(|| {
            self.open.push(tab);
            self.open.len() - 1
        });
    }

    pub(crate) fn close(&mut self, tab: &Tab) {
        self.retain(|t| t != tab);
    }

    /// Closes the tabs `keep` refuses; one closed on screen leaves the tab before it there.
    pub(crate) fn retain(&mut self, keep: impl Fn(&Tab) -> bool) {
        let gone = |t: &Tab| *t != Tab::Chat && !keep(t);
        let before = self.open[..=self.at].iter().filter(|t| gone(t)).count();
        self.open.retain(|t| !gone(t));
        self.at = self.at.saturating_sub(before).min(self.open.len() - 1);
    }

    /// Puts the tabs in the order `order` has them.
    pub(crate) fn arrange(&mut self, order: &[Tab]) {
        sort_like(&mut self.open, &mut self.at, order);
    }

    pub(crate) fn step(&mut self, by: isize) {
        self.at = (self.at as isize + by).rem_euclid(self.open.len() as isize) as usize;
    }
}

/// Puts `open` in the order `order` has them, those it lacks last; `at` stays on the one it was on.
pub(super) fn sort_like<T: Clone + PartialEq>(open: &mut [T], at: &mut usize, order: &[T]) {
    let shown = open.get(*at).cloned();
    open.sort_by_key(|t| order.iter().position(|o| o == t).unwrap_or(usize::MAX));
    *at = open.iter().position(|t| Some(t) == shown.as_ref()).unwrap_or(*at);
}

/// Where a remembered line came from.
#[derive(Debug, PartialEq)]
pub(crate) enum Origin {
    You,
    Thread(String),
    Bot,
    /// Written into the file by hand.
    File,
}

pub(crate) fn origin(line: &MemoryLine, thread: Option<String>) -> Origin {
    match (line.by.as_str(), thread) {
        ("user", _) => Origin::You,
        ("bot", Some(title)) => Origin::Thread(title),
        ("bot", None) => Origin::Bot,
        _ => Origin::File,
    }
}

/// When a bot's automation runs, as its dialog offers it.
#[derive(Clone, Debug, PartialEq)]
pub(crate) enum When {
    Hourly,
    Days(&'static [u8]),
    /// Which of `PULL_EVENTS` start it.
    Pulls([bool; 3]),
    Webhook,
    /// A saved one the dialog has no row for, kept until another is picked.
    Kept(Schedule),
}

pub(crate) const PULL_EVENTS: [(PullEvent, &str); 3] =
    [(PullEvent::Review, "Review or comment"), (PullEvent::Checks, "Checks fail"), (PullEvent::Merged, "Merged")];

pub(crate) const WHENS: [When; 13] = [
    When::Hourly,
    When::Days(&[0, 1, 2, 3, 4, 5, 6]),
    When::Days(&[1, 2, 3, 4, 5]),
    When::Days(&[0, 6]),
    When::Days(&[1]),
    When::Days(&[2]),
    When::Days(&[3]),
    When::Days(&[4]),
    When::Days(&[5]),
    When::Days(&[6]),
    When::Days(&[0]),
    When::Pulls([true; 3]),
    When::Webhook,
];

impl When {
    /// The choice `schedule` was saved from, and its time of day.
    pub(crate) fn of(schedule: &Schedule) -> (When, String) {
        match schedule {
            Schedule::Interval { every_min: 60 } => (When::Hourly, crate::automations::logic::DEFAULT_TIME.into()),
            Schedule::Days { days, time } => {
                let mut sorted = days.clone();
                sorted.sort_unstable();
                let known = WHENS.into_iter().find(|w| matches!(w, When::Days(d) if *d == sorted.as_slice()));
                (known.unwrap_or_else(|| When::Kept(schedule.clone())), time.clone())
            }
            Schedule::Pr { on } => (When::Pulls(PULL_EVENTS.map(|(e, _)| on.contains(&e))), crate::automations::logic::DEFAULT_TIME.into()),
            Schedule::Webhook => (When::Webhook, crate::automations::logic::DEFAULT_TIME.into()),
            _ => (When::Kept(schedule.clone()), crate::automations::logic::DEFAULT_TIME.into()),
        }
    }

    pub(crate) fn schedule(&self, time: &str) -> Schedule {
        match self {
            When::Hourly => Schedule::Interval { every_min: 60 },
            When::Days(days) => Schedule::Days { days: days.to_vec(), time: time.trim().into() },
            When::Pulls(on) => Schedule::Pr { on: PULL_EVENTS.iter().zip(on).filter(|(_, on)| **on).map(|((e, _), _)| *e).collect() },
            When::Webhook => Schedule::Webhook,
            When::Kept(Schedule::Days { days, .. }) => Schedule::Days { days: days.clone(), time: time.trim().into() },
            When::Kept(schedule) => schedule.clone(),
        }
    }

    pub(crate) fn takes_time(&self) -> bool {
        matches!(self, When::Days(_) | When::Kept(Schedule::Days { .. }))
    }

    /// Whether it runs by the clock, as an automation that is checked first must.
    pub(crate) fn clocked(&self) -> bool {
        matches!(self.schedule(""), Schedule::Interval { .. } | Schedule::Days { .. })
    }

    pub(crate) fn offered(group: bool) -> impl Iterator<Item = When> {
        WHENS.into_iter().filter(move |w| !group || w.clocked())
    }

    /// Whether `other` is the same row of the dialog's menu.
    pub(crate) fn same_row(&self, other: &When) -> bool {
        self == other || matches!((self, other), (When::Pulls(_), When::Pulls(_)))
    }

    pub(crate) fn icon(&self) -> &'static str {
        match self {
            When::Pulls(_) => "pull-request",
            When::Webhook => "link",
            _ => "clock",
        }
    }

    /// "Weekdays", "Every hour".
    pub(crate) fn label(&self) -> String {
        let label = crate::automations::logic::when_label(&self.schedule(""));
        label.strip_suffix(" at ").map(str::to_string).unwrap_or(label)
    }
}

/// When a bot's automation runs, for its row: "Weekdays at 09:00", "Pull request · Checks fail, Merged".
pub(crate) fn when_text(schedule: &Schedule) -> String {
    let label = i18n::t(&When::of(schedule).0.label()).to_string();
    match schedule {
        Schedule::Days { time, .. } => i18n::tf("{} at {}", &[&label, time]),
        Schedule::Pr { on } if on.len() < PULL_EVENTS.len() => {
            let some: Vec<&str> = PULL_EVENTS.iter().filter(|(e, _)| on.contains(e)).map(|(_, text)| i18n::t(text)).collect();
            format!("{label} · {}", some.join(", "))
        }
        _ => label,
    }
}

/// Whether a bot's main chat failed and stays so, as one that waits for its usage limit goes on by itself.
pub(super) fn failed_for_good(status: Option<Status>, limited_until: i64) -> bool {
    status == Some(Status::Failed) && limited_until == 0
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_bot_at_its_usage_limit_has_not_failed_for_good() {
        assert!(failed_for_good(Some(Status::Failed), 0));
        assert!(!failed_for_good(Some(Status::Failed), 9) && !failed_for_good(Some(Status::Done), 0) && !failed_for_good(None, 0));
    }

    #[test]
    fn an_automation_on_pull_requests_keeps_what_starts_it_and_stays_on_its_row_of_the_menu() {
        let some = Schedule::Pr { on: vec![PullEvent::Merged, PullEvent::Checks] };
        let (when, _) = When::of(&some);
        assert_eq!(when, When::Pulls([false, true, true]));
        assert_eq!(when.schedule("09:00"), Schedule::Pr { on: vec![PullEvent::Checks, PullEvent::Merged] });
        assert!(when.same_row(&When::Pulls([true; 3])) && !when.same_row(&When::Webhook) && !when.takes_time());
        assert!(!when.clocked() && !When::Webhook.clocked() && When::Hourly.clocked() && When::of(&Schedule::Interval { every_min: 90 }).0.clocked());
        assert_eq!(when_text(&some), "Pull request · Checks fail, Merged");
        assert_eq!(when_text(&When::Pulls([true; 3]).schedule("")), "Pull request");
        assert_eq!(when_text(&Schedule::Days { days: vec![1, 3], time: "09:30".into() }), "Mon, Wed at 09:30");
        assert_eq!((When::of(&Schedule::Webhook).0, When::Webhook.schedule("09:00")), (When::Webhook, Schedule::Webhook));
    }

    #[test]
    fn a_groups_automation_is_offered_the_clock_only() {
        assert_eq!(When::offered(false).count(), WHENS.len());
        assert_eq!(When::offered(true).filter(|w| matches!(w, When::Hourly | When::Days(_))).count(), WHENS.len() - 2);
        assert_eq!(When::offered(true).count(), WHENS.len() - 2);
    }

    fn agent(id: &str, bot: &str, status: &str) -> Summary {
        Summary { id: id.into(), bot_id: bot.into(), status: status.into(), attached: true, ..Default::default() }
    }

    #[test]
    fn a_thread_nobody_named_yet_still_has_a_name() {
        let (blank, session) = (Thread { title: " ".into(), ..Default::default() }, Summary { title: "Fix it".into(), ..agent("a", "b", "idle") });
        assert_eq!(ThreadNow::new(&blank, None, true).title(), "New thread");
        assert_eq!(ThreadNow::new(&blank, Some(&session), true).title(), "Fix it");
    }

    #[test]
    fn a_session_a_thread_delegated_to_belongs_to_its_bot() {
        let child = |id: &str, parent: &str| Summary { parent: parent.into(), relationship: "subagent".into(), ..agent(id, "", "idle") };
        let list = [agent("a1", "b1", "idle"), child("c1", "a1"), child("c2", "c1"), child("x1", "x2"), child("x2", "x1")];
        let of = |id: &str| bot_session(&list, id).map(|a| a.id.as_str());
        assert_eq!([of("a1"), of("c2"), of("x1")], [Some("a1"), Some("a1"), None]);
    }

    #[test]
    fn a_thread_marked_done_is_done_until_it_works_or_asks_again() {
        let thread = |done| Thread { agent_id: "a".into(), done, ..Default::default() };
        let of = |status: &str, done| Phase::of(&thread(done), Some(&agent("a", "b", status)), true);
        assert_eq!([of("idle", true), of("done", true), of("working", true), of("needsYou", true)], [Phase::Done, Phase::Done, Phase::Working, Phase::Needs]);
        assert_eq!([of("idle", false), of("done", false)], [Phase::Idle, Phase::Idle]);
        assert_eq!(Phase::of(&thread(false), Some(&Summary { failed: true, ..agent("a", "b", "done") }), true), Phase::Failed);
        assert_eq!(Phase::of(&thread(false), Some(&agent("a", "b", "working")), false), Phase::Away);
        assert_eq!(Phase::of(&thread(false), Some(&Summary { attached: false, ..agent("a", "b", "idle") }), true), Phase::Idle);
    }

    #[test]
    fn a_thread_works_from_its_start_until_its_report_whatever_its_session_does_between_turns() {
        let of = |owed, done, session: Option<&Summary>| Phase::of(&Thread { agent_id: "a".into(), owed, done, ..Default::default() }, session, true);
        let (idle, asks) = (agent("a", "b", "idle"), agent("a", "b", "needsYou"));
        let failed = Summary { failed: true, ..agent("a", "b", "done") };
        assert_eq!([of(true, false, None), of(true, false, Some(&idle)), of(false, false, Some(&idle))], [Phase::Working, Phase::Working, Phase::Idle]);
        assert_eq!([of(true, false, Some(&asks)), of(true, false, Some(&failed)), of(true, true, Some(&idle))], [Phase::Needs, Phase::Failed, Phase::Done]);
    }

    #[test]
    fn a_thread_at_its_usage_limit_goes_on_by_itself_and_needs_nobody() {
        let limited = |done| Thread { agent_id: "a".into(), limited_until: 9, done, ..Default::default() };
        let failed = Summary { failed: true, ..agent("a", "b", "done") };
        let of = |done, session: &Summary, online| Phase::of(&limited(done), Some(session), online);
        assert_eq!(of(false, &failed, true), Phase::Limited(9));
        assert!(!Phase::Limited(9).wants_you() && Phase::Limited(9).section() == Section::Working);
        assert_eq!(
            [of(true, &failed, true), of(false, &failed, false), of(false, &agent("a", "b", "working"), true)],
            [Phase::Done, Phase::Away, Phase::Working]
        );
    }

    #[test]
    fn a_thread_without_a_session_is_starting_unless_it_never_will_or_has_closed() {
        let of = |t: Thread| Phase::of(&t, None, true);
        assert_eq!(of(Thread::default()), Phase::Working);
        assert_eq!(of(Thread { error: "no git here".into(), ..Default::default() }), Phase::Failed);
        assert_eq!(of(Thread { agent_id: "gone".into(), ..Default::default() }), Phase::Idle);
    }

    #[test]
    fn threads_are_listed_by_what_they_need_and_a_folded_section_keeps_its_count() {
        let phases = [Phase::Done, Phase::Working, Phase::Failed, Phase::Done, Phase::Working];
        let rows = thread_rows(&phases, &HashSet::from([Section::Done]));
        let (head, row) = (Row::Head, Row::Item);
        assert_eq!(rows, [head(Section::Needs, 1), row(2), head(Section::Working, 2), row(1), row(4), head(Section::Done, 2)]);
        assert!(thread_rows(&[], &HashSet::new()).is_empty());
    }

    #[test]
    fn a_row_says_what_blocks_the_bot_before_what_runs_before_what_was_said() {
        let idle = Some(Status::Idle);
        let said = |from, text: &str| Message { from, text: text.into(), ..Default::default() };
        let last = said(From::Bot, "\nFixed it.\nMore");
        let all = [Phase::Needs, Phase::Failed, Phase::Working];
        let row = |away, phases: &[Phase], ask: Option<&str>| line(away, idle, "", Some(&last), phases, ask.map(str::to_string));
        assert_eq!(row(Some(Away::Offline), &all, None), Line::Offline);
        assert_eq!(row(Some(Away::Paused), &all, None), Line::Paused);
        let limited =
            |status, phases: &[Phase], ask: Option<&str>| line(Some(Away::Limited(9)), status, "limit reached", Some(&last), phases, ask.map(str::to_string));
        assert_eq!(limited(Some(Status::Failed), &[Phase::Working], None), Line::Limited(9));
        assert_eq!(limited(idle, &[Phase::Needs], Some("Which one?")), Line::Asks("Which one?".into(), 1));
        assert_eq!(row(None, &[Phase::Needs, Phase::Working], Some("Which one?")), Line::Asks("Which one?".into(), 1));
        assert_eq!(row(None, &all, Some("Which one?\nOr both?")), Line::Asks("Which one?".into(), 2));
        let own = |phases: &[Phase]| line(None, Some(Status::NeedsYou), "", Some(&last), phases, Some("Merge it?".into()));
        assert_eq!([own(&[]), own(&all)], [Line::Asks("Merge it?".into(), 1), Line::Asks("Merge it?".into(), 3)]);
        assert_eq!(row(None, &all, None), Line::Need(2));
        let failed = |error| line(None, Some(Status::Failed), error, Some(&last), &[], None);
        assert_eq!([failed("No space left"), failed(" ")], [Line::Failed("No space left".into()), Line::Said("Fixed it.".into())]);
        assert_eq!(line(None, Some(Status::Working), "", Some(&last), &[], None), Line::Said("Fixed it.".into()));
        assert_eq!(row(None, &[Phase::Working], None), Line::Running(1));
        assert_eq!(row(None, &[], None), Line::Said("Fixed it.".into()));
        assert_eq!(line(None, idle, "", Some(&said(From::Bot, "## **Yes**, `main` #2")), &[], None), Line::Said("Yes, main #2".into()));
        assert_eq!(line(None, idle, "", Some(&said(From::User, "Look")), &[], None), Line::You("Look".into()));
        assert_eq!(line(None, None, "", None, &[], None), Line::Said(String::new()));
    }

    #[test]
    fn the_chat_cannot_be_closed_and_a_closed_tab_leaves_the_one_before_it() {
        let mut t = Tabs::default();
        let thread = |id: &str| Tab::Thread(id.into());
        t.open(thread("a"));
        t.open(thread("b"));
        t.open(thread("a"));
        assert_eq!((t.iter().count(), t.at()), (3, &thread("a")));
        t.close(&Tab::Chat);
        assert!(t.iter().any(|t| *t == Tab::Chat));
        t.close(&thread("a"));
        assert_eq!(t.at(), &Tab::Chat);
        t.step(-1);
        assert_eq!(t.at(), &thread("b"));
        t.step(1);
        assert_eq!(t.at(), &Tab::Chat);
    }

    #[test]
    fn a_tab_closed_before_the_one_on_screen_leaves_that_one_there() {
        let mut t = Tabs::default();
        t.open(Tab::Thread("a".into()));
        t.open(Tab::Thread("b".into()));
        t.retain(|t| *t != Tab::Thread("a".into()));
        assert_eq!(t.at(), &Tab::Thread("b".into()));
    }

    #[test]
    fn tabs_put_in_another_order_stay_on_the_one_on_screen_and_step_as_they_lie() {
        let thread = |id: &str| Tab::Thread(id.into());
        let mut t = Tabs::default();
        ["a", "b", "c"].iter().for_each(|id| t.open(thread(id)));
        t.open(thread("a"));
        t.arrange(&[thread("b"), thread("a"), Tab::Chat]);
        assert_eq!(t.iter().collect::<Vec<_>>(), [&thread("b"), &thread("a"), &Tab::Chat, &thread("c")]);
        assert_eq!(t.at(), &thread("a"));
        t.step(1);
        assert_eq!(t.at(), &Tab::Chat);
    }

    #[test]
    fn a_saved_schedule_opens_on_its_row_and_an_unlisted_one_is_kept() {
        let days = |days: &[u8], time: &str| Schedule::Days { days: days.to_vec(), time: time.into() };
        let (when, time) = When::of(&days(&[5, 4, 3, 2, 1], "08:30"));
        assert_eq!((when.label().as_str(), when.schedule(&time)), ("Weekdays", days(&[1, 2, 3, 4, 5], "08:30")));
        let (kept, _) = When::of(&Schedule::Interval { every_min: 90 });
        assert_eq!((kept.schedule("10:00"), kept.takes_time()), (Schedule::Interval { every_min: 90 }, false));
        let (kept, time) = When::of(&days(&[1, 3], "07:00"));
        assert!(kept.takes_time() && matches!(kept, When::Kept(_)));
        assert_eq!(kept.schedule(&time), days(&[1, 3], "07:00"));
        assert_eq!(When::Hourly.label(), "Every hour");
    }
}
