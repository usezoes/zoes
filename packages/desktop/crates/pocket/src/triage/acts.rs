use super::listing::reviewed_by;
use super::{Account, Detail, Fix, Prompt, Triage, TriageEvent, now};
use crate::git_ui::pull_request::{APPROVING, MERGING, PrEvent, PrSide, READYING, Undo, conflict_prompt, fill, fix_prompt, put_back};
use crate::triage::detail::Tab;
use git::github::{self, Check, Comment, Gate, Note, Pr, PrState, Thread};
use git::triage::Item;
use gpui_kit::*;
use std::collections::HashMap;
use std::sync::Arc;
use std::time::Duration;

impl Fix {
    fn of<'a>(&self, pr: &'a Pr) -> (Vec<&'a Check>, Vec<&'a Thread>) {
        (pr.runs.iter().filter(|c| self.checks.contains(&c.name)).collect(), pr.threads.iter().filter(|t| self.threads.contains(&t.id)).collect())
    }
}

/// The last press on each thread whose Resolve or Unresolve is on its way: never two at once for a thread, as GitHub could take them in
/// either order.
#[derive(Default)]
pub(super) struct Resolving(HashMap<String, Undo>);

impl Resolving {
    /// Whether `change` goes out now, rather than after the one on its way.
    fn press(&mut self, change: &Undo) -> bool {
        self.0.insert(change.thread.clone(), change.clone()).is_none()
    }

    /// GitHub answered `sent`: the last press since, if it asks for something else.
    fn answered(&mut self, sent: &Undo) -> Option<Undo> {
        self.0.remove(&sent.thread).filter(|last| last.resolved != sent.resolved)
    }

    fn on(&self, url: &str) -> bool {
        self.0.values().any(|change| change.tree == url)
    }
}

/// Why nothing can be done with a PR whose account has left `gh` since.
pub(super) fn gone() -> String {
    i18n::t("Its GitHub account isn't signed in anymore.").into()
}

impl Triage {
    pub(super) fn act_on(&mut self, ev: &PrEvent, window: &mut Window, cx: &mut Context<Self>) {
        let Some(item) = self.list.open.clone() else {
            // What it takes back may be on a PR no longer listed.
            if matches!(ev, PrEvent::Undo) {
                self.undo(window, cx);
            }
            return;
        };
        let (url, number) = (item.url.clone(), item.number.to_string());
        match ev {
            PrEvent::Refresh if self.account(&item.account).is_none() => cx.emit(TriageEvent::Fail(gone())),
            PrEvent::Refresh => {
                if let Some(d) = self.details.get_mut(&url) {
                    d.failed = false;
                }
                self.read_detail(Duration::ZERO, window, cx);
                cx.notify();
            }
            PrEvent::OpenUrl(url) => cx.emit(TriageEvent::OpenUrl(url.clone())),
            PrEvent::ShowConversation => self.show_tab(Tab::Conversation, window, cx),
            PrEvent::ViewThread(id) => self.show_code(id, window, cx),
            PrEvent::OpenSession => {
                if let Some(s) = self.side.sessions.get(&url) {
                    cx.emit(TriageEvent::OpenSession(s.id.clone()));
                }
            }
            PrEvent::Fix { checks, threads, conflict } => {
                self.hand_over(&item, Fix { checks: checks.clone(), threads: threads.clone(), conflict: *conflict }, cx);
            }
            PrEvent::Conflict => self.hand_over(&item, Fix { conflict: true, ..Fix::default() }, cx),
            PrEvent::Approve => {
                let change = reviewed_by(item.account.clone());
                self.run(APPROVING, item, github::approve_argv(&url), i18n::tf("Approved PR #{}", &[&number]), change, window, cx);
            }
            PrEvent::Ready => {
                self.run(READYING, item, github::ready_argv(&url), i18n::tf("PR #{} is ready for review", &[&number]), |i| i.draft = false, window, cx);
            }
            PrEvent::Merge if self.shown().is_some_and(|pr| pr.gate() == Gate::Ready) => {
                let argv = github::merge_argv(&url, self.pr.read(cx).track.method);
                let said = i18n::tf("Merged PR #{} into {}", &[&number, &item.base]);
                self.run(MERGING, item, argv, said, |i| i.state = PrState::Merged, window, cx);
            }
            PrEvent::Rerun(name) => {
                let run = self.shown().and_then(|pr| github::run_id(&pr.runs.iter().find(|c| c.name == *name)?.url));
                if let Some(id) = run {
                    self.run("Re-running…", item.clone(), github::rerun_in_argv(&item.repo, id), i18n::tf("Re-running {}", &[name]), |_| {}, window, cx);
                }
            }
            PrEvent::RequestChanges { tree, body } => self.request_changes(tree.clone(), body.clone(), window, cx),
            PrEvent::Comment { tree, body } => self.comment(tree.clone(), body.clone(), window, cx),
            PrEvent::Reply { thread, body } => self.reply(item, thread, body, window, cx),
            PrEvent::Resolve { thread, resolved } => {
                self.pr.update(cx, |p, cx| p.resolved(thread, None, cx));
                self.resolve(Undo { tree: url, thread: thread.clone(), resolved: *resolved, account: Some(item.account) }, true, window, cx);
            }
            PrEvent::Undo => self.undo(window, cx),
            // The rest is about a worktree, which this page has none of.
            PrEvent::Merge | PrEvent::OpenComposer | PrEvent::Write | PrEvent::Create | PrEvent::SetDraft(_) | PrEvent::Apply(_) | PrEvent::DeleteMerged(_) => {
            }
        }
    }

    fn undo(&mut self, window: &mut Window, cx: &mut Context<Self>) {
        if let Some(undo) = self.pr.update(cx, PrSide::take_undo) {
            self.resolve(undo, false, window, cx);
        }
    }

    pub(super) fn shown(&self) -> Option<&Pr> {
        Some(&*self.details.get(self.open_url()?)?.pr)
    }

    /// Sends what holds the PR back to an agent.
    fn hand_over(&mut self, item: &Item, fix: Fix, cx: &mut Context<Self>) {
        let Some(pr) = self.shown() else { return };
        let (checks, threads) = fix.of(pr);
        let said = (!checks.is_empty() || !threads.is_empty()).then(|| fix_prompt(pr, &checks, &threads));
        let text: Vec<String> = said.into_iter().chain(fix.conflict.then(|| conflict_prompt(&pr.base))).collect();
        if !text.is_empty() {
            cx.emit(TriageEvent::Send(Prompt { url: item.url.clone(), text: text.join("\n\n"), question: String::new(), fix }));
        }
    }

    /// `prompt` went to the session `agent` as `request`, and it works on that now.
    pub(super) fn sent(&mut self, request: String, prompt: &Prompt, agent: &str, name: &str, cx: &mut Context<Self>) {
        self.sent.insert(request, prompt.clone());
        let Some(pr) = self.details.get(&prompt.url).map(|d| d.pr.clone()) else { return };
        let (checks, threads) = prompt.fix.of(&pr);
        self.pr.update(cx, |p, cx| {
            if prompt.fix != Fix::default() {
                p.track.send(&prompt.url, agent, &pr, &threads, &checks, prompt.fix.conflict);
            }
            p.notify_pr(i18n::tf("Sent to {}", &[name]), None, cx);
        });
    }

    pub(crate) fn taken(&mut self, request: &str) {
        self.sent.remove(request);
    }

    /// pocketd refused `request`, which may have come from here.
    pub(crate) fn refused(&mut self, request: &str, why: &str, window: &mut Window, cx: &mut Context<Self>) {
        if let Some(prompt) = self.sent.remove(request) {
            self.unsent(&prompt, why, window, cx);
        }
    }

    /// No agent took `prompt`: what it held isn't being fixed, and a question goes back in the ask box.
    pub(super) fn unsent(&mut self, prompt: &Prompt, why: &str, window: &mut Window, cx: &mut Context<Self>) {
        self.pr.update(cx, |p, _| {
            p.track.unsend(&prompt.url, &prompt.fix.threads, &prompt.fix.checks, prompt.fix.conflict);
            p.notice = None;
        });
        if !prompt.question.is_empty() {
            if self.open_url() == Some(&prompt.url) {
                self.ask.update(cx, |s, cx| fill(s, put_back(&prompt.question, &s.value()), window, cx));
            } else {
                let held = self.drafts.entry(prompt.url.clone()).or_default();
                *held = put_back(&prompt.question, held);
            }
        }
        cx.emit(TriageEvent::Fail(i18n::tf("Couldn't send it: {}", &[why])));
        cx.notify();
    }

    /// Once GitHub took it, the PR changes as `change` says and a toast says `told`.
    #[expect(clippy::too_many_arguments, reason = "each is one part of what an action on GitHub is")]
    fn run(
        &mut self,
        busy: &'static str,
        item: Item,
        argv: Vec<String>,
        told: String,
        change: impl Fn(&mut Item) + 'static,
        window: &mut Window,
        cx: &mut Context<Self>,
    ) {
        let Some((gh, dir)) = self.gh(&item) else { return cx.emit(TriageEvent::Fail(gone())) };
        cx.emit(TriageEvent::Acting);
        let url = item.url;
        if !self.pr.update(cx, |p, cx| p.begin_gh(&url, busy, cx)) {
            return self.pr.update(cx, |p, cx| p.notify_pr(i18n::t("Another pull request is still being updated").into(), None, cx));
        }
        let task = cx.background_executor().spawn(async move { gh.run(&argv, &dir, "") });
        cx.spawn_in(window, async move |this, cx| {
            let res = task.await;
            this.update_in(cx, |t, window, cx| {
                t.pr.update(cx, PrSide::end_gh);
                match res {
                    Ok(_) => {
                        t.pr.update(cx, |p, cx| p.notify_pr(told, None, cx));
                        t.acted(&url, change, window, cx);
                    }
                    Err(e) => cx.emit(TriageEvent::Fail(e)),
                }
                cx.notify();
            })
            .ok();
        })
        .detach();
    }

    /// GitHub took an action on the PR at `url`: its row and page change at once, then its page is read again.
    fn acted(&mut self, url: &str, change: impl Fn(&mut Item), window: &mut Window, cx: &mut Context<Self>) {
        let before = self.list.open.clone();
        self.list.acted(url, now(), change);
        self.relisted();
        if self.open_url() == Some(url) {
            if let (Some(item), Some(d)) = (&self.list.open, self.details.get_mut(url)) {
                let pr = Arc::make_mut(&mut d.pr);
                (pr.state, pr.draft) = (item.state, item.draft);
            }
            self.read_detail(Duration::ZERO, window, cx);
        } else {
            self.details.remove(url);
            self.opened(before, window, cx);
        }
        if self.loading.is_some() {
            // Its searches may have run before the action did.
            cx.emit(TriageEvent::Reload);
        }
    }

    pub(super) fn gh(&self, item: &Item) -> Option<(crate::git_ui::gh_accounts::Gh, String)> {
        self.account(&item.account).map(|a| (a.gh.clone(), a.dir.clone()))
    }

    /// Changes the PR's page at once, dropping a read of it under way, which can't know of the change.
    fn edit(&mut self, url: &str, change: impl FnOnce(&mut Pr)) {
        if self.open_url() == Some(url) {
            self.detail_task = None;
        }
        if let Some(Detail { pr, .. }) = self.details.get_mut(url) {
            change(Arc::make_mut(pr));
        }
    }

    /// Runs `argv` with `input` as `account`, then `done` with what came of it, and reads the PR's page again if it is still open and its
    /// threads are settled.
    #[expect(clippy::too_many_arguments, reason = "each is one part of what is posted, and as whom")]
    fn post(
        &mut self,
        url: String,
        account: String,
        argv: Vec<String>,
        input: String,
        window: &mut Window,
        cx: &mut Context<Self>,
        done: impl FnOnce(&mut Self, Result<String, String>, &mut Window, &mut Context<Self>) + 'static,
    ) {
        let Some(Account { gh, dir, .. }) = self.account(&account).cloned() else {
            return done(self, Err(gone()), window, cx);
        };
        cx.emit(TriageEvent::Acting);
        let task = cx.background_executor().spawn(async move { gh.run(&argv, &dir, &input) });
        cx.spawn_in(window, async move |this, cx| {
            let res = task.await;
            this.update_in(cx, |t, window, cx| {
                done(t, res, window, cx);
                // A thread still on its way would come back as it was. Its own answer reads the page.
                if t.open_url() == Some(&url) && !t.resolving.on(&url) {
                    t.read_detail(Duration::ZERO, window, cx);
                }
                cx.notify();
            })
            .ok();
        })
        .detach();
        cx.notify();
    }

    fn request_changes(&mut self, url: String, body: String, window: &mut Window, cx: &mut Context<Self>) {
        let me = self.list.item(&url).map(|i| i.account).unwrap_or_default();
        self.pr.update(cx, |p, cx| p.cancel_comment(window, cx));
        self.post(url.clone(), me.clone(), github::request_changes_argv(&url), body.clone(), window, cx, move |t, res, window, cx| match res {
            Ok(_) => {
                t.pr.update(cx, |p, cx| p.notify_pr(i18n::t("Requested changes").into(), None, cx));
                t.acted(&url, reviewed_by(me), window, cx);
            }
            Err(e) => t.comment_failed(url, body, true, &e, window, cx),
        });
    }

    fn comment(&mut self, url: String, body: String, window: &mut Window, cx: &mut Context<Self>) {
        let me = self.list.item(&url).map(|i| i.account).unwrap_or_default();
        let note = Note { author: me.clone(), body: body.clone(), at: now(), ..Note::default() };
        self.edit(&url, |pr| pr.notes.push(note.clone()));
        self.pr.update(cx, |p, cx| p.cancel_comment(window, cx));
        self.post(url.clone(), me, github::comment_argv(&url), body.clone(), window, cx, move |t, res, window, cx| match res {
            Ok(out) => t.edit(&url, |pr| {
                if let Some(n) = pr.notes.iter_mut().find(|n| **n == note) {
                    n.posted(&out);
                }
            }),
            Err(e) => {
                t.edit(&url, |pr| pr.notes.retain(|n| *n != note));
                t.comment_failed(url, body, false, &e, window, cx);
            }
        });
    }

    fn comment_failed(&mut self, url: String, body: String, asking: bool, e: &str, window: &mut Window, cx: &mut Context<Self>) {
        self.pr.update(cx, |p, cx| p.comment_failed(url, body, asking, e, window, cx));
        cx.emit(TriageEvent::Fail(i18n::tf("Couldn't post the comment: {}", &[e])));
    }

    fn reply(&mut self, item: Item, thread: &str, body: &str, window: &mut Window, cx: &mut Context<Self>) {
        let comment = Comment { author: item.account.clone(), body: body.into(), at: now(), ..Comment::default() };
        self.edit(&item.url, |pr| {
            if let Some(t) = pr.thread_mut(thread) {
                t.comments.push(comment.clone());
            }
        });
        self.pr.update(cx, |p, cx| p.cancel_reply(window, cx));
        let (id, said) = (thread.to_string(), body.to_string());
        self.post(item.url.clone(), item.account, github::reply_argv(thread, body), String::new(), window, cx, move |t, res, window, cx| {
            if let Err(e) = res {
                t.edit(&item.url, |pr| {
                    if let Some(thread) = pr.thread_mut(&id) {
                        thread.comments.retain(|c| *c != comment);
                    }
                });
                t.pr.update(cx, |p, cx| p.reply_failed(id, &said, window, cx));
                cx.emit(TriageEvent::Fail(i18n::tf("Couldn't post the reply: {}", &[&e])));
            }
        });
    }

    fn resolve(&mut self, change: Undo, undo: bool, window: &mut Window, cx: &mut Context<Self>) {
        let set = |pr: &mut Pr, thread: &str, to: bool| {
            if let Some(t) = pr.thread_mut(thread) {
                t.resolved = to;
            }
        };
        self.edit(&change.tree, |pr| set(pr, &change.thread, change.resolved));
        if !self.resolving.press(&change) {
            return cx.notify();
        }
        let (me, argv) = (change.account.clone().unwrap_or_default(), github::resolve_argv(&change.thread, change.resolved));
        self.post(change.tree.clone(), me, argv, String::new(), window, cx, move |t, res, window, cx| match (res, t.resolving.answered(&change)) {
            (Ok(_), Some(last)) => t.resolve(last, true, window, cx),
            (Ok(_), None) if undo => {
                let text = if change.resolved { i18n::t("Resolved the conversation") } else { i18n::t("Reopened the conversation") };
                t.pr.update(cx, |p, cx| p.notify_pr(text.into(), Some(Undo { resolved: !change.resolved, ..change }), cx));
            }
            (Ok(_), None) => {}
            // It failed, but was taken back before that: nothing to change or tell.
            (Err(_), Some(_)) => {}
            (Err(e), None) => {
                t.edit(&change.tree, |pr| set(pr, &change.thread, !change.resolved));
                cx.emit(TriageEvent::Fail(i18n::tf("Couldn't update the conversation: {}", &[&e])));
            }
        });
    }
}

#[cfg(test)]
mod tests {
    use super::{Resolving, Undo};

    fn press(thread: &str, resolved: bool) -> Undo {
        Undo { tree: "pr".into(), thread: thread.into(), resolved, account: None }
    }

    #[test]
    fn an_unresolve_pressed_while_the_resolve_is_on_its_way_goes_out_after_it() {
        let mut r = Resolving::default();
        assert!(r.press(&press("a", true)));
        assert!(!r.press(&press("a", false)));
        let last = r.answered(&press("a", true)).unwrap();
        assert!(!last.resolved);
        assert!(r.press(&last));
        assert!(r.answered(&last).is_none());
    }

    #[test]
    fn pressing_back_to_what_was_sent_sends_nothing_more() {
        let mut r = Resolving::default();
        for resolved in [true, false, true] {
            r.press(&press("a", resolved));
        }
        assert!(r.answered(&press("a", true)).is_none());
    }

    #[test]
    fn threads_dont_wait_for_each_other_and_their_pr_is_settled_once_all_are() {
        let mut r = Resolving::default();
        assert!(r.press(&press("a", true)) && r.press(&press("b", true)));
        r.answered(&press("b", true));
        assert!(r.on("pr") && !r.on("another"));
        r.answered(&press("a", true));
        assert!(!r.on("pr"));
    }
}
