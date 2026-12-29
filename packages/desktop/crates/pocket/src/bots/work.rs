//! The code each thread changed.

use super::beside::View;
use super::logic::ThreadNow;
use super::menu::Menu;
use super::panel::empty;
use super::threads::mark;
use crate::desktop::Desktop;
use crate::desktop::chrome::Screen;
use crate::git_ui::diff::{At, code, hunk, options, read_diff};
use crate::git_ui::pull_requests::{detail, glyph, tone};
use crate::syntax::Spans;
use agents::Summary;
use agents::bots::Bot;
use git::{FileStat, Kind, Line};
use gpui_kit::component::scroll::ScrollableElement as _;
use gpui_kit::prelude::FluentBuilder as _;
use gpui_kit::*;
use std::collections::{HashMap, HashSet};
use std::time::{Duration, Instant};
use theme::*;

/// How long what git said of a thread's worktree is shown before it is asked again.
const STALE: Duration = Duration::from_secs(4);

/// The worktree `a` has to itself, so whose name and code are its own; `None` in a project's folder or in none.
fn own_tree(a: &Summary, is_project: impl Fn(&str) -> bool) -> Option<&str> {
    Some(a.tree.as_str()).filter(|t| !t.is_empty() && !agents::locals::is_local(t) && !is_project(t))
}

#[derive(Clone, Debug, PartialEq)]
struct Changed {
    file: FileStat,
    /// Not committed yet; else in a commit since the branch left its base.
    open: bool,
}

impl Changed {
    fn key(&self) -> String {
        format!("{}{}", if self.open { "+" } else { "=" }, self.file.path)
    }
}

/// What git said of a worktree.
pub(super) struct Found {
    pub(super) branch: String,
    pub(super) base: Option<String>,
    files: Vec<Changed>,
}

impl Found {
    /// Each file it changed once, with all of its lines, committed or not.
    pub(super) fn whole(&self) -> Vec<FileStat> {
        let mut files: Vec<FileStat> = Vec::new();
        let mut at = HashMap::new();
        for Changed { file, .. } in &self.files {
            let i = *at.entry(&file.path).or_insert(files.len());
            match files.get_mut(i) {
                Some(f) => (f.added, f.removed) = (f.added + file.added, f.removed + file.removed),
                None => files.push(file.clone()),
            }
        }
        files
    }
}

pub(super) fn find(cwd: &str) -> Option<Found> {
    let run = hosts::runner_for(cwd);
    let repo = git::read(&run, cwd, true)?;
    let base = repo.base.clone();
    let committed = base.as_deref().and_then(|b| git::compare::read(&run, cwd, b).ok().flatten()).unwrap_or_default();
    let open = repo.files.iter().map(|f| Changed { file: f.clone(), open: true });
    Some(Found { branch: repo.branch.clone(), base, files: open.chain(committed.into_iter().map(|file| Changed { file, open: false })).collect() })
}

/// When a file's diff was read: at which counts, when its thread's session had last moved, and after how many theme changes.
type Read = (usize, usize, i64, u32);

struct Diff {
    read: Read,
    lines: Vec<Line>,
    colors: Vec<Spans>,
}

#[derive(Clone, Copy, Debug, PartialEq)]
enum Row {
    /// Over the files not committed yet (`true`) or the committed ones.
    Section(bool),
    Head(usize),
    Line(usize, usize),
    /// A file whose diff isn't read yet.
    Pending(usize),
    /// The space under a card.
    Gap,
}

/// The rows of `files`: each a head over its lines, which `shut` ones leave out. `lines` is how many a file has, once read.
fn rows(files: &[Changed], shut: &HashSet<String>, lines: impl Fn(&str) -> Option<usize>) -> Vec<Row> {
    let mut rows = Vec::new();
    let mixed = files.iter().any(|f| f.open) && files.iter().any(|f| !f.open);
    for (i, f) in files.iter().enumerate() {
        if mixed && (i == 0 || files[i - 1].open != f.open) {
            rows.push(Row::Section(f.open));
        }
        rows.push(Row::Head(i));
        let key = f.key();
        if !shut.contains(&key) {
            match lines(&key) {
                Some(n) => rows.extend((0..n).map(|j| Row::Line(i, j))),
                None => rows.push(Row::Pending(i)),
            }
        }
        rows.push(Row::Gap);
    }
    rows
}

/// Has `list` hold the rows `new` in place of `old`, the one at its top still there.
pub(super) fn relist<R: PartialEq>(list: &ListState, old: &[R], new: &[R]) {
    let top = list.logical_scroll_top();
    list.reset(new.len());
    let same = old.get(top.item_ix).and_then(|row| new.iter().position(|r| r == row));
    list.scroll_to(ListOffset { item_ix: same.unwrap_or(top.item_ix.min(new.len().saturating_sub(1))), ..top });
}

/// The changes beside a chat.
pub(super) struct Work {
    /// The bot or the group it was last shown beside.
    home: String,
    /// The thread picked, over the latest with code.
    thread: Option<String>,
    /// The path of a file to scroll to, until its head is at the top or nothing under it is left to read.
    seek: Option<String>,
    /// The worktree the rest was read from.
    tree: String,
    /// When the thread's session had last moved as git was asked.
    moved: i64,
    /// How many times the theme changed, which a diff's colours are of.
    themes: u32,
    base: Option<String>,
    /// `None` until git has answered for `tree`.
    files: Option<Vec<Changed>>,
    /// How many files that is, each once, and the lines added and removed in them.
    sums: (usize, usize, usize),
    asked: Option<Instant>,
    diffs: HashMap<String, Diff>,
    reading: HashSet<String>,
    shut: HashSet<String>,
    rows: Vec<Row>,
    list: ListState,
}

impl Default for Work {
    fn default() -> Self {
        Self {
            home: String::new(),
            thread: None,
            seek: None,
            tree: String::new(),
            moved: 0,
            themes: 0,
            base: None,
            files: None,
            sums: (0, 0, 0),
            asked: None,
            diffs: HashMap::new(),
            reading: HashSet::new(),
            shut: HashSet::new(),
            rows: Vec::new(),
            list: ListState::new(0, ListAlignment::Top, px(400.)),
        }
    }
}

impl Work {
    fn show(&mut self, tree: &str) {
        if self.tree != tree {
            *self = Self { thread: self.thread.take(), seek: self.seek.take(), tree: tree.into(), ..Self::default() };
        }
    }

    /// Whether git is due an ask at `now`, which it then counts as made.
    fn due(&mut self, now: Instant) -> bool {
        let due = self.asked.is_none_or(|at| now.duration_since(at) >= STALE);
        if due {
            self.asked = Some(now);
        }
        due
    }

    fn lay_out(&mut self) {
        let diffs = &self.diffs;
        let next = rows(self.files.as_deref().unwrap_or_default(), &self.shut, |k| diffs.get(k).map(|d| d.lines.len()));
        if next != self.rows {
            relist(&self.list, &self.rows, &next);
            self.rows = next;
        }
    }

    /// Unfolds the file sought and scrolls to its head.
    fn reach(&mut self) {
        let (Some(files), Some(path)) = (&self.files, &self.seek) else { return };
        let Some(i) = files.iter().position(|f| f.file.path == *path) else { return };
        self.shut.remove(&files[i].key());
        self.lay_out();
        let Some(item_ix) = self.rows.iter().position(|r| *r == Row::Head(i)) else { return };
        // A list too short to scroll that far, its diffs still unread, was drawn from higher up.
        if self.list.logical_scroll_top().item_ix == item_ix || !self.rows[item_ix..].iter().any(|r| matches!(r, Row::Pending(_))) {
            self.seek = None;
        }
        self.list.scroll_to(ListOffset { item_ix, offset_in_item: px(0.) });
    }

    /// Goes to the file at `path` once it is listed, which takes asking git again when it changed just now.
    fn go_to(&mut self, path: &str) {
        (self.seek, self.asked) = (Some(path.to_string()), None);
    }

    /// Gives up on the file sought once the answer to the last ask, made at `asked`, doesn't list it.
    fn give_up(&mut self, asked: Option<Instant>) {
        let listed = |path: &String| self.files.iter().flatten().any(|f| f.file.path == *path);
        if self.asked == asked && !self.seek.as_ref().is_some_and(listed) {
            self.seek = None;
        }
    }

    fn found(&mut self, tree: &str, moved: i64, found: Option<Found>) {
        if self.tree != tree {
            return;
        }
        let Some(Found { base, files, .. }) = found else {
            self.files.get_or_insert_default();
            return;
        };
        let keys: HashSet<String> = files.iter().map(Changed::key).collect();
        self.diffs.retain(|k, _| keys.contains(k));
        let paths: HashSet<&str> = files.iter().map(|f| f.file.path.as_str()).collect();
        self.sums = files.iter().fold((paths.len(), 0, 0), |(n, x, y), f| (n, x + f.file.added, y + f.file.removed));
        (self.moved, self.base, self.files) = (moved, base, Some(files));
        self.lay_out();
    }

    fn now(&self, f: &Changed) -> Read {
        (f.file.added, f.file.removed, self.moved, self.themes)
    }

    /// The lines added and removed in the worktree shown beside `home`; `None` when that was another chat.
    pub(super) fn totals(&self, home: &str) -> Option<(usize, usize)> {
        (self.home == home).then_some((self.sums.1, self.sums.2))
    }

    /// Has each diff read again as its row is next drawn, its old colours up until then.
    pub(super) fn recolor(&mut self) {
        self.themes += 1;
    }

    /// The file `i` when its diff was never read, or its lines may have changed since.
    fn unread(&self, i: usize) -> Option<&Changed> {
        let f = self.files.as_ref()?.get(i)?;
        let key = f.key();
        let fresh = self.diffs.get(&key).is_some_and(|d| d.read == self.now(f));
        (!fresh && !self.reading.contains(&key)).then_some(f)
    }
}

impl Desktop {
    pub(super) fn thread_tree<'a>(&self, a: &'a Summary) -> Option<&'a str> {
        own_tree(a, |t| self.agents.projects.contains_key(t))
    }

    /// The threads of `bot` that have code of their own.
    pub(super) fn code_threads(&self, bot: &Bot) -> Vec<ThreadNow<'_>> {
        self.bot_threads(bot).into_iter().filter(|t| t.session.is_some_and(|a| self.thread_tree(a).is_some())).collect()
    }

    /// Every thread's own worktree: the sidebar lists none of them.
    pub(crate) fn thread_trees(&self) -> impl Iterator<Item = &str> {
        self.agents.list.iter().filter(|a| !a.bot_id.is_empty()).filter_map(|a| self.thread_tree(a))
    }

    /// Those of the threads on screen, the last to move first.
    pub(crate) fn shown_thread_trees(&self) -> Vec<String> {
        let shown = if self.screen == Screen::Bots { self.threads_beside() } else { Vec::new() };
        shown.iter().filter_map(|t| t.session).map(|a| a.tree.clone()).collect()
    }

    /// The worktree whose pull request the page shows, so is asked about first.
    pub(crate) fn bot_tree(&self) -> Option<String> {
        if self.screen != Screen::Bots {
            return None;
        }
        if self.view_shown() == Some(View::Prs) {
            let threads = self.threads_beside();
            return self.prs.stalest(threads.iter().filter_map(|t| t.session).map(|a| a.tree.as_str())).map(str::to_string);
        }
        self.thread_tree(self.chat_session(&self.bot_body_chat()?)?).map(str::to_string)
    }

    /// The worktree `gh` is asked about first: the one on screen or, in a main chat, that of the thread asked about
    /// longest ago whose card can still change.
    pub(crate) fn bot_pr_tree(&self) -> Option<String> {
        if let Some(tree) = self.bot_tree() {
            return Some(tree);
        }
        let bot = self.bot_shown().filter(|b| self.screen == Screen::Bots && self.bot_body_chat().as_ref() == Some(&b.id))?;
        let trees = self.agents.bots.threads(&bot.id).filter_map(|t| self.thread_tree(self.agents.get(&t.agent_id)?));
        self.prs.turn(trees, self.store.general.prs_every(), Instant::now()).map(str::to_string)
    }

    /// The threads with code of their own that belong to the chat on screen.
    pub(super) fn threads_beside(&self) -> Vec<ThreadNow<'_>> {
        let Some(g) = self.group_shown() else { return self.bot_shown().map_or(Vec::new(), |b| self.code_threads(b)) };
        let ids = self.group_threads(g);
        let mut threads: Vec<ThreadNow> = g.members.iter().filter_map(|m| self.agents.bots.get(&m.bot_id)).flat_map(|b| self.code_threads(b)).collect();
        threads.retain(|t| ids.contains(&t.thread.id));
        threads.sort_by_key(|t| std::cmp::Reverse(t.moved_at()));
        threads
    }

    pub(super) fn changed_thread(&self) -> Option<ThreadNow<'_>> {
        let threads = self.threads_beside();
        let picked = self.bots.work.thread.as_deref().and_then(|id| threads.iter().find(|t| t.thread.id == id));
        picked.or(threads.first()).copied()
    }

    pub(super) fn show_changes_of(&mut self, thread: &str, cx: &mut Context<Self>) {
        self.bots.work.thread = Some(thread.to_string());
        cx.notify();
    }

    /// Shows `path` among what `thread` changed, beside the chat.
    pub(super) fn show_changed_file(&mut self, thread: &str, path: &str, cx: &mut Context<Self>) {
        self.bots.work.go_to(path);
        self.show_code(Some(thread), cx);
    }

    /// Shows the file at `path` beside the chat on screen when one of its threads changed it; false when none did.
    pub(crate) fn show_if_changed(&mut self, path: &str, cx: &mut Context<Self>) -> bool {
        if self.chat_home().is_none() {
            return false;
        }
        let found = self.threads_beside().into_iter().find_map(|t| {
            let tree = self.thread_tree(t.session?)?;
            let file = path.strip_prefix(tree)?.strip_prefix('/')?;
            self.bots.made.changed(tree, file).then(|| (t.thread.id.clone(), file.to_string()))
        });
        if let Some((thread, file)) = &found {
            self.show_changed_file(thread, file, cx);
        }
        found.is_some()
    }

    /// The line over the chat of the thread `id`, run by `a`, for its pull request or its code, which opens its changes.
    pub(super) fn thread_work_line(&self, id: &str, a: &Summary, cx: &mut Context<Self>) -> Option<Stateful<Div>> {
        self.thread_tree(a)?;
        let pr = self.prs.get(&a.tree);
        let counts = self.repos.get(&a.tree).map(|r| r.files.iter().fold((0, 0), |(x, y), f| (x + f.added, y + f.removed)));
        let (added, removed) = pr.map(|p| (p.additions as usize, p.deletions as usize)).or(counts).unwrap_or_default();
        if pr.is_none() && added + removed == 0 {
            return None;
        }
        let branch = self.repos.get(&a.tree).map(|r| r.branch.clone()).unwrap_or_default();
        let lead = pr.map_or(("branch", TEXT_3), glyph);
        let id = id.to_string();
        Some(
            div()
                .id("thread-work")
                .h(px(36.))
                .pl(px(11.))
                .pr(px(9.))
                .flex()
                .items_center()
                .gap(px(9.))
                .rounded(px(10.))
                .bg(CARD)
                .border(px(0.5))
                .border_color(SEPARATOR_STRONG)
                .cursor_pointer()
                .hover(|s| s.bg(FILL_1))
                .text_size(px(12.5))
                .child(icon(lead.0, 14., lead.1))
                .children(pr.map(|p| div().flex_none().text_color(TEXT_2).child(format!("#{}", p.number))))
                .when(!branch.is_empty(), |d| d.child(div().min_w_0().truncate().text_color(if pr.is_some() { TEXT_3 } else { TEXT_2 }).child(branch)))
                .child(ui::diffstat(added, removed))
                .child(div().flex_1())
                .children(pr.map(|p| div().flex_none().text_size(px(12.)).text_color(tone(p)).child(detail(p))))
                .child(icon("chevron-right", 14., TEXT_4))
                .on_click(cx.listener(move |this, _: &ClickEvent, _, cx| this.show_code(Some(&id), cx))),
        )
    }

    /// What one thread changed, file by file.
    pub(super) fn changes_beside(&mut self, cx: &mut Context<Self>) -> AnyElement {
        let Some((tree, moved)) = self.changed_thread().and_then(|t| t.session).map(|s| (s.tree.clone(), s.updated_at)) else {
            return empty("branch", "No changes yet", "Code a thread changes shows up here.").flex_1().into_any_element();
        };
        self.bots.work.show(&tree);
        self.bots.work.home = self.chat_home().unwrap_or_default();
        self.bots.work.reach();
        let bar = self.changed_thread().map(|t| self.changes_bar(t, &tree, cx));
        if self.bots.work.due(Instant::now()) {
            self.read_changes(tree, moved, cx);
        }
        let body = match &self.bots.work.files {
            None => div().flex_1().flex().items_center().justify_center().text_size(px(13.)).text_color(TEXT_3).child(i18n::t("Reading…")).into_any_element(),
            Some(files) if files.is_empty() => empty("branch", "No changes yet", "Code this thread changes shows up here.").flex_1().into_any_element(),
            Some(_) => {
                let state = self.bots.work.list.clone();
                let rows = list(state.clone(), cx.processor(|this, ix, _, cx| this.change_row(ix, cx))).size_full().pt(px(14.)).pb(px(20.));
                div().relative().flex_1().min_h_0().child(rows).vertical_scrollbar(&state).into_any_element()
            }
        };
        div().flex_1().min_h_0().flex().flex_col().children(bar).child(body).into_any_element()
    }

    fn changes_bar(&self, thread: ThreadNow, tree: &str, cx: &mut Context<Self>) -> Div {
        let pick = ui::chip("bot-changes-thread", true)
            .h(px(28.))
            .max_w(px(320.))
            .child(mark("bot-changes-mark", thread.phase, 14.))
            .child(div().min_w_0().truncate().child(thread.title()))
            .child(icon("chevron-down", 12., TEXT_3));
        let files = self.bots.work.sums.0;
        let count = if files == 1 { i18n::t("1 file").to_string() } else { i18n::tf("{} files", &[&files.to_string()]) };
        let id = thread.thread.id.clone();
        let open = (self.bot_body_chat().as_ref() != Some(&id)).then(|| {
            super::page::small("bot-changes-open", ui::Variant::Secondary, i18n::t("Open thread"))
                .flex_none()
                .on_click(cx.listener(move |this, _: &ClickEvent, window, cx| this.open_thread(&id, window, cx)))
        });
        let pr = self.prs.get(tree).map(|p| {
            let url = p.url.clone();
            super::page::small("bot-changes-pr", ui::Variant::Secondary, format!("#{}", p.number)).on_click(move |_, _, cx| cx.open_url(&url))
        });
        div()
            .flex_none()
            .px(px(12.))
            .py(px(9.))
            .flex()
            .items_center()
            .gap(px(9.))
            .border_b(px(0.5))
            .border_color(SEPARATOR)
            .child(self.hang_bot_menu(Menu::Changes, pick, 32., false, cx))
            .when(files > 0, |d| d.child(div().flex_none().text_size(px(12.)).text_color(TEXT_3).child(count)))
            .child(div().flex_1())
            .children(pr)
            .children(open)
    }

    fn read_changes(&self, tree: String, moved: i64, cx: &mut Context<Self>) {
        let (cwd, asked) = (tree.clone(), self.bots.work.asked);
        let read = cx.background_executor().spawn(async move { find(&cwd) });
        cx.spawn(async move |this, cx| {
            let found = read.await;
            this.update(cx, |this, cx| {
                this.bots.work.found(&tree, moved, found);
                this.bots.work.give_up(asked);
                cx.notify();
            })
            .ok();
        })
        .detach();
    }

    /// Reads file `i`'s diff off the UI thread, once it scrolls into view.
    fn read_change(&mut self, i: usize, cx: &mut Context<Self>) {
        let Some(f) = self.bots.work.unread(i).cloned() else { return };
        let (key, tree) = (f.key(), self.bots.work.tree.clone());
        let at = match (&self.bots.work.base, f.open) {
            (Some(base), false) => At::Compare(base.clone()),
            _ => At::Working,
        };
        self.bots.work.reading.insert(key.clone());
        let (cwd, options) = (tree.clone(), options(&self.store.diff));
        let at_read = self.bots.work.now(&f);
        let read = cx.background_executor().spawn(async move { read_diff(&cwd, f.file.path, at, HashSet::new(), options, &[]).lines() });
        cx.spawn(async move |this, cx| {
            let (lines, colors) = read.await;
            this.update(cx, |this, cx| {
                let work = &mut this.bots.work;
                if work.tree == tree {
                    work.reading.remove(&key);
                    work.diffs.insert(key, Diff { read: at_read, lines, colors });
                    work.lay_out();
                    cx.notify();
                }
            })
            .ok();
        })
        .detach();
    }

    fn change_row(&mut self, ix: usize, cx: &mut Context<Self>) -> AnyElement {
        let Some(&row) = self.bots.work.rows.get(ix) else { return Empty.into_any_element() };
        if let Row::Head(i) | Row::Pending(i) | Row::Line(i, _) = row {
            self.read_change(i, cx);
        }
        let work = &self.bots.work;
        let files = work.files.as_deref().unwrap_or_default();
        let line = |i: usize, j: usize| {
            let diff = work.diffs.get(&files.get(i)?.key())?;
            let l = diff.lines.get(j)?;
            Some(match l.kind {
                Kind::Hunk => hunk(&diff.lines, j),
                _ => code(l, diff.colors.get(j), vec![if l.kind == Kind::Del { l.old } else { l.new }], false),
            })
        };
        let sides = |d: Div| d.mx(px(16.)).border_l(px(1.)).border_r(px(1.)).border_color(SEPARATOR);
        match row {
            Row::Section(open) => div()
                .px(px(20.))
                .pb(px(8.))
                .text_size(px(12.))
                .font_weight(FontWeight::SEMIBOLD)
                .text_color(TEXT_3)
                .child(i18n::t(if open { "Not committed yet" } else { "Committed" }))
                .into_any_element(),
            Row::Head(i) => match files.get(i) {
                Some(f) => change_head(i, f, !work.shut.contains(&f.key()), cx).into_any_element(),
                None => Empty.into_any_element(),
            },
            Row::Line(i, j) => sides(div()).font_family(code_font()).text_size(px(12.)).children(line(i, j)).into_any_element(),
            Row::Pending(_) => sides(div()).h(px(28.)).into_any_element(),
            Row::Gap => div().mx(px(16.)).mb(px(12.)).border_t(px(1.)).border_color(SEPARATOR).into_any_element(),
        }
    }
}

fn change_head(i: usize, f: &Changed, open: bool, cx: &mut Context<Desktop>) -> Div {
    let (folder, name) = f.file.path.rsplit_once('/').unwrap_or(("", &f.file.path));
    let key = f.key();
    let head = div()
        .id(("bot-change", i))
        .h(px(36.))
        .px(px(12.))
        .flex()
        .items_center()
        .gap(px(8.))
        .border_1()
        .border_color(SEPARATOR)
        .rounded_t(px(10.))
        .bg(CARD)
        .cursor_pointer()
        .hover(|s| s.bg(FILL_1))
        .text_size(px(12.5))
        .child(ui::disclosure(open, 12., TEXT_3))
        .child(div().flex_none().font_weight(FontWeight::MEDIUM).text_color(TEXT).child(name.to_string()))
        .child(div().flex_1().min_w_0().truncate().text_color(TEXT_3).child(folder.to_string()))
        .child(ui::diffstat(f.file.added, f.file.removed))
        .on_click(cx.listener(move |this, _: &ClickEvent, _, cx| {
            let work = &mut this.bots.work;
            if !work.shut.remove(&key) {
                work.shut.insert(key.clone());
            }
            work.lay_out();
            cx.notify();
        }));
    // A list row doesn't measure its own margin.
    div().px(px(16.)).child(head)
}

#[cfg(test)]
mod tests {
    use super::{Changed, Diff, Found, Row, STALE, Work, own_tree, rows};
    use agents::Summary;
    use git::{FileStat, Kind, Line};
    use std::collections::HashSet;
    use std::time::Instant;

    fn changed(path: &str, open: bool, added: usize) -> Changed {
        Changed { file: FileStat { path: path.into(), added, removed: 0, staged: false, unstaged: open, status: 'M', old_path: None }, open }
    }

    #[test]
    fn a_file_committed_and_changed_again_counts_once_with_all_its_lines() {
        let found = Found { branch: String::new(), base: None, files: vec![changed("a.rs", true, 1), changed("b.rs", false, 4), changed("a.rs", false, 2)] };
        let whole: Vec<(String, usize)> = found.whole().into_iter().map(|f| (f.path, f.added)).collect();
        assert_eq!(whole, [("a.rs".to_string(), 3), ("b.rs".into(), 4)]);
    }

    #[test]
    fn a_file_shows_its_lines_once_read_and_only_its_head_when_shut() {
        let files = [changed("a.rs", true, 1), changed("b.rs", true, 1)];
        let shut = HashSet::from(["+b.rs".to_string()]);
        let got = rows(&files, &shut, |k| (k == "+a.rs").then_some(2));
        assert_eq!(got, [Row::Head(0), Row::Line(0, 0), Row::Line(0, 1), Row::Gap, Row::Head(1), Row::Gap]);
        assert_eq!(rows(&files[..1], &shut, |_| None), [Row::Head(0), Row::Pending(0), Row::Gap]);
    }

    #[test]
    fn one_file_both_committed_and_still_open_shows_under_each_heading() {
        let files = [changed("a.rs", true, 1), changed("a.rs", false, 4)];
        let shut: HashSet<String> = files.iter().map(Changed::key).collect();
        assert_eq!(rows(&files, &shut, |_| None), [Row::Section(true), Row::Head(0), Row::Gap, Row::Section(false), Row::Head(1), Row::Gap]);
    }

    #[test]
    fn a_diff_is_read_again_once_its_counts_or_the_theme_change_or_the_thread_worked_on_and_an_answer_for_another_worktree_is_dropped() {
        let found = |added| Some(Found { branch: String::new(), base: None, files: vec![changed("a.rs", true, added)] });
        let mut work = Work::default();
        work.show("/w/a");
        work.found("/w/a", 7, found(1));
        assert!(work.unread(0).is_some());
        work.diffs.insert("+a.rs".into(), Diff { read: (1, 0, 7, 0), lines: vec![], colors: vec![] });
        work.found("/w/a", 7, found(1));
        assert!(work.unread(0).is_none());
        work.found("/w/a", 8, found(1));
        assert!(work.unread(0).is_some(), "one line may have taken another's place");
        work.diffs.insert("+a.rs".into(), Diff { read: (1, 0, 8, 0), lines: vec![], colors: vec![] });
        assert!(work.unread(0).is_none());
        work.recolor();
        assert!(work.unread(0).is_some(), "its colours are the last theme's");
        work.found("/w/a", 8, found(2));
        assert!(work.unread(0).is_some());
        work.found("/w/b", 9, Some(Found { branch: String::new(), base: None, files: vec![] }));
        assert_eq!(work.files.as_ref().map(Vec::len), Some(1));
    }

    #[test]
    fn a_file_sought_unfolds_at_the_top_and_stays_there_as_the_diffs_above_it_are_read() {
        let files = vec![changed("a.rs", true, 1), changed("b.rs", true, 1), changed("c.rs", true, 1)];
        let mut work = Work { seek: Some("b.rs".into()), ..Work::default() };
        work.reach();
        work.show("/w/a");
        work.found("/w/a", 7, Some(Found { branch: String::new(), base: None, files }));
        work.shut.insert("+b.rs".into());
        work.reach();
        let top = |work: &Work| work.rows[work.list.logical_scroll_top().item_ix];
        assert_eq!((top(&work), work.shut.len()), (Row::Head(1), 0));
        assert!(work.seek.is_some(), "the list may yet draw it lower down");
        work.reach();
        assert_eq!(work.seek, None);
        let line = || Line { kind: Kind::Hunk, old: None, new: None, text: String::new() };
        work.diffs.insert("+a.rs".into(), Diff { read: (1, 0, 7, 0), lines: vec![line(), line(), line()], colors: vec![] });
        work.lay_out();
        assert_eq!(top(&work), Row::Head(1));
    }

    #[test]
    fn a_file_changed_just_now_is_sought_until_git_was_asked_since_and_lists_none_such() {
        let found = |paths: &[&str]| Some(Found { branch: String::new(), base: None, files: paths.iter().map(|p| changed(p, true, 1)).collect() });
        let mut work = Work::default();
        work.show("/w/a");
        let now = Instant::now();
        assert!(work.due(now));
        let first = work.asked;
        work.go_to("new.rs");
        work.found("/w/a", 7, found(&["a.rs"]));
        work.give_up(first);
        work.reach();
        assert!(work.seek.is_some() && work.due(now + STALE / 4), "it is asked again at once");
        work.found("/w/a", 8, found(&["a.rs", "new.rs"]));
        work.give_up(work.asked);
        work.reach();
        assert_eq!(work.rows[work.list.logical_scroll_top().item_ix], Row::Head(1));
        work.go_to("gone.rs");
        assert!(work.due(now));
        work.give_up(work.asked);
        assert_eq!(work.seek, None);
    }

    #[test]
    fn a_file_both_committed_and_still_open_counts_once_and_only_beside_its_own_chat() {
        let files = vec![changed("a.rs", true, 1), changed("a.rs", false, 4), changed("b.rs", true, 2)];
        let mut work = Work { home: "scout".into(), ..Work::default() };
        work.found("", 7, Some(Found { branch: String::new(), base: None, files }));
        assert_eq!((work.sums.0, work.totals("scout"), work.totals("tally")), (2, Some((7, 0)), None));
    }

    #[test]
    fn a_thread_in_a_projects_folder_has_no_worktree_of_its_own() {
        let at = |tree: &str| Summary { tree: tree.into(), ..Default::default() };
        let own = |tree: &str| own_tree(&at(tree), |t| t == "/p").map(str::to_string);
        assert_eq!([own(""), own("/p"), own("/w/fix")], [None, None, Some("/w/fix".into())]);
    }
}
