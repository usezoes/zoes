//! The card of what a thread made, under its last word: the code to look over, then its pull request to merge.

use super::Desktop;
use super::bubble::{Near, theirs};
use crate::bots::logic::{Phase, ThreadNow};
use crate::bots::page::small;
use crate::bots::work::{Found, find};
use crate::git_ui::pull_requests::{PrItem, glyph};
use agents::bots::{Bot, new_id};
use git::FileStat;
use git::github::{Gate, Pr, PrState, base_branch};
use gpui_kit::component::tooltip::Tooltip;
use gpui_kit::*;
use std::collections::HashMap;
use std::sync::Arc;
use std::time::{Duration, Instant};
use theme::*;

/// How many files a card names.
const NAMED: usize = 4;
/// How long after git failed in a worktree it is asked there again.
const AGAIN: Duration = Duration::from_secs(10);
/// How long a thread asked for a pull request has to start before it can be asked again.
const TAKEN_UP: Duration = Duration::from_secs(10);

/// What each thread's worktree holds, read again only once its session moved.
#[derive(Default)]
pub(in crate::bots) struct Made {
    trees: HashMap<String, Tree>,
    /// When each thread was asked for a pull request.
    asked: HashMap<String, Instant>,
}

#[derive(Default)]
struct Tree {
    /// When its session had moved last as git was asked, in unix ms.
    moved: i64,
    failed: Option<Instant>,
    code: Option<Arc<Code>>,
}

#[derive(Default)]
struct Code {
    branch: String,
    base: Option<String>,
    files: Vec<FileStat>,
    /// Lines `files` add and remove.
    totals: (usize, usize),
}

/// Why git is asked about a worktree.
#[derive(Clone, Copy, Debug, PartialEq)]
enum Due {
    First,
    /// Its session worked since, so it may have opened a pull request too.
    Moved,
}

impl Made {
    /// Whether git is due an ask about `tree`, whose session moved last at `moved`; it then counts as made.
    fn due(&mut self, tree: &str, moved: i64, now: Instant) -> Option<Due> {
        let known = self.trees.contains_key(tree);
        let t = self.trees.entry(tree.to_string()).or_default();
        let again = t.failed.is_some_and(|at| now.duration_since(at) >= AGAIN);
        if known && t.moved == moved && !again {
            return None;
        }
        let due = if known && t.moved != moved { Due::Moved } else { Due::First };
        (t.moved, t.failed) = (moved, None);
        Some(due)
    }

    /// Takes what git said of `tree` when asked at `moved`; what it said before stays when it failed.
    fn found(&mut self, tree: &str, moved: i64, code: Option<Code>, now: Instant) {
        let Some(t) = self.trees.get_mut(tree).filter(|t| t.moved == moved) else { return };
        match code {
            Some(code) => t.code = Some(Arc::new(code)),
            None => t.failed = Some(now),
        }
    }

    /// Whether `tree` holds a change to `file`, as far as git was asked.
    pub(in crate::bots) fn changed(&self, tree: &str, file: &str) -> bool {
        self.trees.get(tree).and_then(|t| t.code.as_ref()).is_some_and(|c| c.files.iter().any(|f| f.path == file))
    }

    fn just_asked(&self, thread: &str, now: Instant) -> bool {
        self.asked.get(thread).is_some_and(|at| now.duration_since(*at) < TAKEN_UP)
    }
}

impl From<Found> for Code {
    fn from(f: Found) -> Self {
        let files = f.whole();
        Code { totals: git::totals(&files), files, branch: f.branch, base: f.base }
    }
}

#[derive(Clone, Copy, Debug, PartialEq)]
enum Act {
    Approve,
    Merge,
    Create,
    Review,
    Change,
}

/// What the user can do from here.
#[derive(Clone, Copy)]
struct Can {
    /// Write to the bot.
    write: bool,
    /// Run `gh`, not only look.
    run: bool,
    /// Have a pull request opened: `gh` knows of none yet.
    create: bool,
}

/// The buttons of a card for code, or for its pull request `pr` as `me` sees it.
fn acts(pr: Option<&Pr>, me: Option<&str>, can: Can) -> Vec<Act> {
    let open = pr.is_none_or(|pr| pr.state == PrState::Open);
    let offers = [
        (Act::Approve, can.run && pr.zip(me).is_some_and(|(pr, me)| pr.approvable_by(me))),
        (Act::Merge, can.run && pr.is_some_and(|pr| pr.gate() == Gate::Ready)),
        (Act::Create, can.write && can.create && pr.is_none()),
        (Act::Review, true),
        (Act::Change, can.write && open),
    ];
    offers.into_iter().filter(|(_, offered)| *offered).map(|(act, _)| act).collect()
}

/// Where a pull request stands: a glyph, its colour and the words.
fn standing(pr: &Pr) -> (&'static str, Token, String) {
    let base = base_branch(&pr.base);
    let say = |text: &'static str| i18n::t(text).to_string();
    match (pr.state, pr.gate()) {
        (PrState::Merged, _) => ("merge", MERGED_TEXT, i18n::tf("Merged into {}", &[base])),
        (PrState::Closed, _) => ("pull-request-closed", FAILED_TEXT, say("Closed without merging")),
        (_, Gate::Ready | Gate::Done) => ("circle-check", SUCCESS_TEXT, say("Ready to merge")),
        (_, Gate::Conflicts) => ("warning", FAILED_TEXT, i18n::tf("Conflicts with {}", &[base])),
        (_, Gate::ChecksFailed) if pr.checks.failed == 1 => ("circle-x", FAILED_TEXT, say("1 check failed")),
        (_, Gate::ChecksFailed) => ("circle-x", FAILED_TEXT, i18n::tf("{} checks failed", &[&pr.checks.failed.to_string()])),
        (_, Gate::ChecksRunning) => ("clock", WAITING_TEXT, say("Checks in progress")),
        (_, Gate::ChangesRequested) => ("people", WAITING_TEXT, say("Changes were requested")),
        (_, Gate::ReviewRequired) => ("people", WAITING_TEXT, say("Needs an approving review")),
        (_, Gate::Checking) => ("clock", TEXT_3, say("Checking for conflicts…")),
        (_, Gate::Blocked) => ("lock", TEXT_3, say("A branch rule holds the merge")),
        (_, Gate::Draft) => ("pull-request-draft", TEXT_3, say("Still a draft")),
    }
}

/// A path's name, and the folder it is in.
fn split(path: &str) -> (&str, &str) {
    path.rsplit_once('/').map_or((path, ""), |(folder, name)| (name, folder))
}

fn file_row(f: &FileStat, thread: &str, cx: &mut Context<Desktop>) -> Stateful<Div> {
    let (name, folder) = split(&f.path);
    let (thread, path) = (thread.to_string(), f.path.clone());
    div()
        .id(SharedString::from(format!("made-file-{thread}-{path}")))
        .h(px(24.))
        .mx(px(-6.))
        .px(px(6.))
        .rounded(px(6.))
        .cursor_pointer()
        .hover(|s| s.bg(FILL_2))
        .on_click(cx.listener(move |this, _: &ClickEvent, _, cx| this.show_changed_file(&thread, &path, cx)))
        .flex()
        .items_center()
        .gap(px(7.))
        .text_size(px(12.5))
        .child(file_icon(&f.path, false, false, 14.))
        .child(div().flex_none().max_w(relative(0.6)).truncate().text_color(TEXT).child(name.to_string()))
        .child(div().flex_1().min_w_0().truncate().text_color(TEXT_4).child(folder.to_string()))
        .child(ui::diffstat(f.added, f.removed))
}

fn files(all: &[FileStat], thread: &str, cx: &mut Context<Desktop>) -> Div {
    let more = all.len().saturating_sub(NAMED);
    let more = (more > 0).then(|| {
        let text = if more == 1 { i18n::t("and 1 more file").to_string() } else { i18n::tf("and {} more files", &[&more.to_string()]) };
        div().h(px(22.)).flex().items_center().pl(px(21.)).text_size(px(12.)).text_color(TEXT_3).child(text)
    });
    div().px(px(10.)).py(px(5.)).rounded(px(10.)).bg(FILL_2).flex().flex_col().children(all.iter().take(NAMED).map(|f| file_row(f, thread, cx))).children(more)
}

fn head(mark: (&'static str, Token), title: String, under: String, stat: (usize, usize), end: Option<AnyElement>) -> Div {
    let words = div()
        .flex_1()
        .min_w_0()
        .flex()
        .flex_col()
        .gap(px(1.))
        .child(div().truncate().text_size(px(14.)).line_height(px(19.)).font_weight(FontWeight::SEMIBOLD).text_color(TEXT).child(title))
        .child(div().truncate().text_size(px(12.)).line_height(px(16.)).text_color(TEXT_3).child(under));
    div()
        .flex()
        .items_center()
        .gap(px(10.))
        .child(div().flex_none().child(icon(mark.0, 16., mark.1)))
        .child(words)
        .child(ui::diffstat(stat.0, stat.1))
        .children(end)
}

impl Desktop {
    /// `said` over a card for each of `threads` that made something.
    pub(in crate::bots) fn over_made(&mut self, said: AnyElement, threads: Vec<String>, main: bool, cx: &mut Context<Self>) -> AnyElement {
        let cards: Vec<AnyElement> = threads.iter().filter_map(|id| self.made_card(id, main, cx)).collect();
        if cards.is_empty() {
            return said;
        }
        div().w_full().flex().flex_col().gap(px(8.)).child(said).children(cards).into_any_element()
    }

    /// What the thread `id` made, once it rests; `main` is whether the main chat shows it, which has to name the thread.
    fn made_card(&mut self, id: &str, main: bool, cx: &mut Context<Self>) -> Option<AnyElement> {
        let ThreadNow { session, phase, thread } = self.thread_now(id)?;
        let session = session.filter(|_| matches!(phase, Phase::Idle | Phase::Done | Phase::Failed))?;
        let bot = self.agents.bots.get(&thread.bot_id).filter(|b| self.bot_online(b))?.clone();
        let (tree, moved) = (self.thread_tree(session)?.to_string(), session.updated_at);
        if let Some(due) = self.bots.made.due(&tree, moved, Instant::now()) {
            self.read_made(tree.clone(), moved, due, cx);
        }
        let title = self.thread_now(id)?.title();
        let code = self.bots.made.trees.get(&tree).and_then(|t| t.code.clone()).unwrap_or_default();
        let pr = self.prs.handle(&tree);
        if pr.is_none() && code.files.is_empty() {
            return None;
        }
        let place = if main { title } else { code.branch.clone() };
        let can = Can {
            write: self.takes_words(&bot),
            run: !self.agents.observe_only(),
            create: matches!(self.prs.item(&tree, &code.branch, code.base.as_deref()), Some(PrItem::Create)),
        };
        let me = pr.as_ref().and_then(|_| self.known_login(&tree, cx));
        let mut card = theirs(Near { over: false, under: false }).w_full().max_w(px(440.)).px(px(14.)).py(px(12.)).flex().flex_col().gap(px(10.));
        match &pr {
            Some(pr) => {
                let url = pr.url.clone();
                let out = ui::icon_button_sized(SharedString::from(format!("made-open-{id}")), "external", 24., TEXT_2)
                    .tooltip(|window, cx| Tooltip::new(i18n::t("Open on GitHub")).build(window, cx))
                    .on_click(move |_, _, cx| cx.open_url(&url))
                    .into_any_element();
                let under = if place.is_empty() { format!("#{}", pr.number) } else { format!("#{} · {place}", pr.number) };
                let stat = (pr.additions as usize, pr.deletions as usize);
                let (mark, ink, words) = standing(pr);
                let approved = me.as_deref().is_some_and(|me| pr.state == PrState::Open && pr.approved_by(me));
                let stands = div()
                    .flex()
                    .items_center()
                    .gap(px(7.))
                    .text_size(px(12.5))
                    .child(icon(mark, 14., ink))
                    .child(div().min_w_0().truncate().font_weight(FontWeight::MEDIUM).text_color(ink).child(words))
                    .children(approved.then(|| div().flex_none().text_color(TEXT_3).child(i18n::t("You approved it"))));
                card = card.child(head(glyph(pr), pr.title.clone(), under, stat, Some(out))).child(stands);
            }
            None => {
                let n = code.files.len();
                let count = if n == 1 { i18n::t("1 file changed").to_string() } else { i18n::tf("{} files changed", &[&n.to_string()]) };
                card = card.child(head(("branch", TEXT_2), count, place, code.totals, None)).child(files(&code.files, id, cx));
            }
        }
        let acts = acts(pr.as_deref(), me.as_deref(), can);
        Some(card.child(self.made_buttons(id, &tree, &bot, &acts, cx)).into_any_element())
    }

    fn made_buttons(&self, id: &str, tree: &str, bot: &Bot, acts: &[Act], cx: &mut Context<Self>) -> Div {
        let row = div().flex().flex_wrap().items_center().gap(px(6.));
        let side = self.pr.read(cx);
        if let Some((_, busy)) = side.busy.as_ref().filter(|(t, _)| t == tree) {
            let key = SharedString::from(format!("made-busy-{id}"));
            let turning = ui::own_view(key.clone(), move || spinner(key.clone(), 14., TEXT_2).into_any_element());
            return row.h(px(28.)).gap(px(8.)).text_size(px(12.5)).text_color(TEXT_2).child(turning).child(i18n::t(busy));
        }
        let method = side.track.method.label();
        let asked = self.bots.made.just_asked(id, Instant::now());
        row.children(acts.iter().map(|&act| {
            let (key, variant, label) = match act {
                Act::Approve => ("approve", ui::Variant::Primary, "Approve"),
                Act::Merge if acts.contains(&Act::Approve) => ("merge", ui::Variant::Secondary, "Merge"),
                Act::Merge => ("merge", ui::Variant::Primary, "Merge"),
                Act::Create if asked => ("create", ui::Variant::Secondary, "Asked for a PR"),
                Act::Create => ("create", ui::Variant::Primary, "Create PR"),
                Act::Review => ("review", ui::Variant::Secondary, "Review"),
                Act::Change => ("change", ui::Variant::Ghost, "Ask for changes"),
            };
            let (id, tree, bot) = (id.to_string(), tree.to_string(), bot.id.clone());
            let button = small(SharedString::from(format!("made-{key}-{id}")), variant, i18n::t(label));
            let button = if act == Act::Merge { button.tooltip(move |window, cx| Tooltip::new(i18n::t(method)).build(window, cx)) } else { button };
            button.on_click(cx.listener(move |this, _: &ClickEvent, window, cx| match act {
                Act::Approve | Act::Merge if this.pr.read(cx).busy.is_some() => this.tell(i18n::t("Wait for the other pull request first"), cx),
                Act::Approve => this.approve_pr_in(tree.clone(), cx),
                Act::Merge => this.merge_pr_in(tree.clone(), cx),
                Act::Create => this.ask_for_pr(&bot, &id, cx),
                Act::Review => {
                    this.show_code(Some(&id), cx);
                }
                Act::Change => this.open_thread(&id, window, cx),
            }))
        }))
    }

    /// Has the thread open the pull request itself: it knows what the code is for, and the bot's rules for one.
    fn ask_for_pr(&mut self, bot: &str, thread: &str, cx: &mut Context<Self>) {
        let now = Instant::now();
        if self.bots.made.just_asked(thread, now) {
            return;
        }
        if self.tell_bot(bot, thread, thread, new_id(), i18n::t("Open a pull request for this.").into(), cx) {
            self.bots.made.asked.insert(thread.to_string(), now);
        }
    }

    fn read_made(&mut self, tree: String, moved: i64, due: Due, cx: &mut Context<Self>) {
        if due == Due::Moved {
            self.prs.expire(&tree, Instant::now());
        }
        let cwd = tree.clone();
        let read = cx.background_executor().spawn(async move { find(&cwd).map(Code::from) });
        cx.spawn(async move |this, cx| {
            let code = read.await;
            this.update(cx, |this, cx| {
                this.bots.made.found(&tree, moved, code, Instant::now());
                cx.notify();
            })
            .ok();
        })
        .detach();
    }
}

#[cfg(test)]
mod tests {
    use super::{AGAIN, Act, Can, Code, Due, Made, TAKEN_UP, acts, split, standing};
    use git::github::{Checks, Mergeable, Pr, PrState, Review};
    use std::time::Instant;

    const ALL: Can = Can { write: true, run: true, create: true };

    fn ready() -> Pr {
        Pr { number: 7, author: "me".into(), base: "main".into(), mergeable: Mergeable::Clean, ..Pr::default() }
    }

    #[test]
    fn code_without_a_pull_request_offers_one_once_gh_knows_of_none() {
        assert_eq!(acts(None, None, ALL), [Act::Create, Act::Review, Act::Change]);
        assert_eq!(acts(None, None, Can { create: false, ..ALL }), [Act::Review, Act::Change]);
    }

    #[test]
    fn your_own_pull_request_merges_when_ready_and_is_never_yours_to_approve() {
        assert_eq!(acts(Some(&ready()), Some("Me"), ALL), [Act::Merge, Act::Review, Act::Change]);
        let failing = Pr { checks: Checks { failed: 1, ..Checks::default() }, ..ready() };
        assert_eq!(acts(Some(&failing), Some("me"), ALL), [Act::Review, Act::Change]);
    }

    #[test]
    fn someone_elses_is_approved_once_and_only_by_an_account_that_is_known() {
        let theirs = Pr { author: "ana".into(), review: Review::Required, ..ready() };
        assert_eq!(acts(Some(&theirs), Some("me"), ALL), [Act::Approve, Act::Review, Act::Change]);
        assert_eq!(acts(Some(&theirs), None, ALL), [Act::Review, Act::Change]);
        let approved = Pr { review: Review::Approved, reviews: vec![("me".into(), Review::Approved)], ..theirs.clone() };
        assert_eq!(acts(Some(&approved), Some("me"), ALL), [Act::Merge, Act::Review, Act::Change]);
        assert_eq!(acts(Some(&Pr { draft: true, ..theirs }), Some("me"), ALL), [Act::Review, Act::Change]);
    }

    #[test]
    fn a_merged_one_and_one_only_watched_can_just_be_looked_at() {
        assert_eq!(acts(Some(&Pr { state: PrState::Merged, ..ready() }), Some("me"), ALL), [Act::Review]);
        assert_eq!(acts(Some(&ready()), Some("me"), Can { write: false, run: false, create: true }), [Act::Review]);
    }

    #[test]
    fn a_pull_request_says_what_holds_its_merge_back() {
        let says = |pr: Pr| standing(&pr).2;
        assert_eq!(says(ready()), "Ready to merge");
        assert_eq!(says(Pr { checks: Checks { failed: 2, ..Checks::default() }, ..ready() }), "2 checks failed");
        assert_eq!(says(Pr { mergeable: Mergeable::Conflicting, ..ready() }), "Conflicts with main");
        assert_eq!(says(Pr { state: PrState::Merged, base: "origin/main".into(), ..ready() }), "Merged into main");
    }

    #[test]
    fn a_worktree_is_read_again_only_once_its_session_moved_or_git_failed() {
        let (mut made, now) = (Made::default(), Instant::now());
        assert_eq!(made.due("/t", 1, now), Some(Due::First));
        assert_eq!(made.due("/t", 1, now), None);
        assert_eq!(made.due("/t", 2, now), Some(Due::Moved));
        made.found("/t", 1, Some(Code { branch: "old".into(), ..Code::default() }), now);
        assert!(made.trees["/t"].code.is_none(), "an answer from before it moved is dropped");
        made.found("/t", 2, None, now);
        assert_eq!(made.due("/t", 2, now), None);
        assert_eq!(made.due("/t", 2, now + AGAIN), Some(Due::First));
    }

    #[test]
    fn a_thread_that_never_took_up_the_ask_can_be_asked_again() {
        let (mut made, now) = (Made::default(), Instant::now());
        made.asked.insert("t".into(), now);
        assert!(made.just_asked("t", now) && !made.just_asked("t", now + TAKEN_UP));
    }

    #[test]
    fn a_path_is_its_name_before_its_folder() {
        assert_eq!((split("src/upload/queue.ts"), split("README.md")), (("queue.ts", "src/upload"), ("README.md", "")));
    }
}
