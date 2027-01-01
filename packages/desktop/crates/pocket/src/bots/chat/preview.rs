//! The card a link opens while the pointer rests on it, and that of a pull request: where it stands.

use super::Desktop;
use super::page_card::{self, PageSeen, Pages};
use crate::chat::markdown::{Open, Press};
use crate::chat::pr_link::{PrRef, card::standing};
use crate::git_ui::pull_request::verdict;
use crate::git_ui::pull_requests::glyph;
use crate::util::{ago_long, now_ms};
use git::github::{self, GhProblem, Pr, PrState};
use gpui_kit::prelude::FluentBuilder as _;
use gpui_kit::*;
use std::sync::Arc;
use std::time::{Duration, Instant};
use theme::*;

const WIDTH: f32 = 340.;
/// How long the pointer rests on a link before its card opens, and how long the card waits for it to come back.
pub(super) const REST: Duration = Duration::from_millis(350);
pub(super) const LINGER: Duration = Duration::from_millis(150);
/// How long after one card shut the next opens at once, as part of the same look around.
const WARM: Duration = Duration::from_millis(400);
/// How long an answer is shown before it is asked for again, one that failed, and one that never comes.
const FRESH: Duration = Duration::from_secs(60);
const AGAIN: Duration = Duration::from_secs(5);
const RISE: Duration = Duration::from_millis(160);

struct Asked {
    of: PrRef,
    at: Instant,
    waits: bool,
    pr: Option<Arc<Pr>>,
    problem: Option<GhProblem>,
}

/// A link in a message.
#[derive(Clone, Debug, PartialEq)]
pub(super) struct LinkKey {
    pub(super) message: String,
    /// Where it is in the text, which tells two links to one address apart.
    pub(super) at: usize,
    pub(super) url: String,
}

/// Which link's card is open, what GitHub said of the pull requests no worktree knows, and what pages said they are.
#[derive(Default)]
pub(in crate::bots) struct Previews {
    asked: Vec<Asked>,
    pub(super) pages: Pages,
    open: Option<LinkKey>,
    shut: Option<Instant>,
    /// Whether the open card took over from another.
    took_over: bool,
}

#[derive(Clone)]
pub(super) enum PullSeen {
    Reading,
    Known(Arc<Pr>),
    Unread(GhProblem),
}

#[derive(Clone)]
enum Shows {
    Pull(PrRef, PullSeen),
    Page(String, PageSeen),
}

/// The card that is open: its link, what it shows, and whether it comes in without moving.
#[derive(Clone)]
pub(super) struct OpenCard {
    pub(super) link: LinkKey,
    shows: Shows,
    at_once: bool,
}

impl OpenCard {
    /// It over its link, which a press on a page's card opens.
    pub(super) fn drawn(&self, open: &Open, still: bool) -> AnyElement {
        match &self.shows {
            Shows::Pull(at, seen) => over(card(at, seen), self.at_once, still),
            Shows::Page(url, seen) => {
                let (open, to) = (open.clone(), url.clone());
                let card = page_card::card(url, seen, still).on_click(move |_, window, cx| open(&to, Press::Follow, window, cx));
                over(card, self.at_once, still)
            }
        }
    }
}

impl Previews {
    /// Whether to ask GitHub about `of` now; it then counts as asked.
    fn ask(&mut self, of: &PrRef, now: Instant) -> bool {
        let Some(asked) = self.asked.iter_mut().find(|a| a.of.same(of)) else {
            self.asked.push(Asked { of: of.clone(), at: now, waits: true, pr: None, problem: None });
            return true;
        };
        let kept = if asked.problem.is_some() && !asked.waits { AGAIN } else { FRESH };
        let due = now.duration_since(asked.at) >= kept;
        if due {
            (asked.at, asked.waits) = (now, true);
        }
        due
    }

    /// Keeps what was known of `of` when the newer answer is a failure.
    fn answer(&mut self, of: &PrRef, answer: Result<Option<Pr>, GhProblem>) {
        let Some(asked) = self.asked.iter_mut().find(|a| a.of.same(of)) else { return };
        asked.waits = false;
        match answer {
            Ok(Some(pr)) => (asked.pr, asked.problem) = (Some(Arc::new(pr)), None),
            Ok(None) => asked.problem = Some(GhProblem::Failed),
            Err(problem) => asked.problem = Some(problem),
        }
    }

    fn seen(&self, of: &PrRef) -> PullSeen {
        match self.asked.iter().find(|a| a.of.same(of)) {
            Some(Asked { pr: Some(pr), .. }) => PullSeen::Known(pr.clone()),
            Some(Asked { waits: false, problem: Some(problem), .. }) => PullSeen::Unread(*problem),
            _ => PullSeen::Reading,
        }
    }

    /// What GitHub said of each pull request asked about.
    pub(super) fn known(&self) -> impl Iterator<Item = (&PrRef, &Pr)> {
        self.asked.iter().filter_map(|a| Some((&a.of, a.pr.as_deref()?)))
    }

    /// Takes in that the card of `link` opened or shut.
    fn turn(&mut self, link: &LinkKey, opened: bool, now: Instant) {
        if opened {
            self.took_over = self.warm(now);
            self.open = Some(link.clone());
        } else if self.open.as_ref() == Some(link) {
            self.open = None;
            self.shut = Some(now);
        }
    }

    pub(super) fn warm(&self, now: Instant) -> bool {
        self.open.is_some() || self.shut.is_some_and(|at| now.duration_since(at) < WARM)
    }
}

impl Desktop {
    /// The card open over a link of the message `of`.
    pub(super) fn open_link_card(&self, of: &str) -> Option<OpenCard> {
        let previews = &self.bots.previews;
        let link = previews.open.clone().filter(|l| l.message == of)?;
        let Some(at) = PrRef::parse(&link.url) else {
            let shows = Shows::Page(link.url.clone(), previews.pages.seen(&link.url));
            return Some(OpenCard { link, shows, at_once: previews.took_over });
        };
        let tree = self.prs.all().find(|(_, pr)| PrRef::parse(&pr.url).is_some_and(|p| p.same(&at))).map(|(tree, _)| tree);
        let seen = tree.and_then(|t| self.prs.handle(t)).map_or_else(|| previews.seen(&at), PullSeen::Known);
        Some(OpenCard { link, shows: Shows::Pull(at, seen), at_once: previews.took_over })
    }

    /// The card of `link` opened or shut; `cwd` is where the bot works.
    pub(super) fn turn_preview(&mut self, link: &LinkKey, opened: bool, cwd: &str, cx: &mut Context<Self>) {
        // A selection drawn across links would have their cards in its way.
        if opened && self.chats.select.read(cx).held {
            return;
        }
        self.bots.previews.turn(link, opened, Instant::now());
        cx.notify();
        if !opened {
            return;
        }
        let Some(at) = PrRef::parse(&link.url) else { return self.read_page(&link.url, cx) };
        let known: Vec<(&str, PrRef)> = self.prs.all().filter_map(|(tree, pr)| Some((tree, PrRef::parse(&pr.url)?))).collect();
        if known.iter().any(|(_, p)| p.same(&at)) || !self.bots.previews.ask(&at, Instant::now()) {
            return;
        }
        // A tree of the same repository is asked as the account that can read it.
        let dir = known.iter().find(|(_, p)| p.beside(&at)).map_or(cwd, |(tree, _)| tree);
        let dir = if dir.is_empty() { "/".to_string() } else { dir.to_string() };
        let (gh, argv) = (self.gh_in(&dir, cx), github::view_argv(&at.url()));
        let task = cx.background_spawn(async move { github::view_result(gh.run(&argv, &dir, "")) });
        cx.spawn(async move |this, cx| {
            let answer = task.await;
            this.update(cx, |this, cx| {
                this.bots.previews.answer(&at, answer);
                cx.notify();
            })
            .ok();
        })
        .detach();
    }
}

pub(super) fn bar(width: f32, height: f32) -> Div {
    div().h(px(height)).flex().items_center().child(div().w(px(width)).h(px(9.)).rounded(px(4.)).bg(FILL_3))
}

fn small() -> Div {
    div().text_size(px(12.)).line_height(px(16.)).truncate()
}

fn foot(pr: &Pr) -> Div {
    let opened = [pr.author.clone(), ago_long(pr.opened as i64, now_ms())].into_iter().filter(|s| !s.is_empty()).collect::<Vec<_>>().join(" · ");
    let changed = div()
        .flex_none()
        .flex()
        .gap(px(6.))
        .font_family(MONO)
        .text_size(px(11.5))
        .child(div().text_color(SUCCESS_TEXT).child(format!("+{}", pr.additions)))
        .child(div().text_color(FAILED_TEXT).child(format!("−{}", pr.deletions)));
    div()
        .pt(px(9.))
        .border_t_1()
        .border_color(SEPARATOR)
        .flex()
        .items_center()
        .gap(px(10.))
        .child(small().flex_1().min_w_0().text_color(TEXT_3).child(opened))
        .child(changed)
}

/// The card of `at`. While it is read it is as tall as one that is merged, so that most don't grow.
fn card(at: &PrRef, seen: &PullSeen) -> Div {
    let title = |text: String| div().text_size(px(13.5)).line_height(px(18.)).font_weight(FontWeight::SEMIBOLD).text_color(TEXT).line_clamp(2).child(text);
    let place = small().text_color(TEXT_3).child(at.name());
    let words = div().flex_1().min_w_0().flex().flex_col().gap(px(2.));
    let (mark, words, rest) = match seen {
        PullSeen::Known(pr) => {
            let (ink, said) = verdict(pr, None, None, "");
            (
                glyph(pr),
                words.child(title(pr.title.clone())).child(place).child(small().text_color(ink).child(said)),
                (pr.state == PrState::Open).then(|| standing(pr)).into_iter().chain([foot(pr)]).collect(),
            )
        }
        PullSeen::Reading => {
            let foot = div().pt(px(9.)).border_t_1().border_color(SEPARATOR).child(bar(120., 16.));
            (("pull-request", TEXT_4), words.child(bar(210., 18.)).child(place).child(bar(90., 16.)), vec![foot])
        }
        PullSeen::Unread(problem) => {
            let why = match problem {
                GhProblem::Missing => "Install gh to see PRs",
                GhProblem::LoggedOut => "Run gh auth login to see PRs",
                GhProblem::Failed => "Couldn't read it from GitHub",
            };
            (("pull-request", TEXT_3), words.child(title(at.name())).child(small().text_color(TEXT_3).child(i18n::t(why))), Vec::new())
        }
    };
    let head = div().flex().items_start().gap(px(10.)).child(div().pt(px(1.)).child(icon(mark.0, 16., mark.1))).child(words);
    ui::pop(div()).w(px(WIDTH)).p(px(12.)).flex().flex_col().gap(px(8.)).child(head).children(rest)
}

/// `card` over its link, up from it as it comes in.
fn over(card: impl IntoElement, at_once: bool, still: bool) -> AnyElement {
    let whole = div().pb(px(6.)).child(card);
    if at_once {
        return whole.into_any_element();
    }
    let come = Animation::new(RISE).with_easing(ui::ease::cubic_bezier(0.23, 1., 0.32, 1.));
    whole.with_animation("link-card-in", come, move |d, t| d.opacity(t).when(!still, |d| d.pb(px(2. + 4. * t)))).into_any_element()
}

#[cfg(test)]
mod tests {
    use super::{AGAIN, FRESH, LinkKey, Previews, PullSeen, WARM};
    use crate::chat::pr_link::PrRef;
    use git::github::{GhProblem, Pr};
    use std::time::Instant;

    fn at(n: u32) -> PrRef {
        PrRef::parse(&format!("https://github.com/o/r/pull/{n}")).unwrap()
    }

    fn link(url: &str) -> LinkKey {
        LinkKey { message: "m".into(), at: 0, url: url.into() }
    }

    #[test]
    fn a_pull_request_is_asked_about_once_a_minute_and_sooner_after_a_failure() {
        let (mut p, t) = (Previews::default(), Instant::now());
        assert!(p.ask(&at(1), t) && p.ask(&at(2), t));
        assert!(!p.ask(&at(1), t + AGAIN), "it still waits");
        p.answer(&at(1), Err(GhProblem::Failed));
        assert!(!p.ask(&at(1), t + AGAIN / 2));
        assert!(p.ask(&at(1), t + AGAIN));
        p.answer(&at(1), Ok(Some(Pr::default())));
        assert!(!p.ask(&at(1), t + FRESH));
        assert!(p.ask(&at(1), t + AGAIN + FRESH));
    }

    #[test]
    fn what_is_known_stays_when_a_later_answer_fails() {
        let mut p = Previews::default();
        p.ask(&at(1), Instant::now());
        assert!(matches!(p.seen(&at(1)), PullSeen::Reading));
        p.answer(&at(1), Err(GhProblem::LoggedOut));
        assert!(matches!(p.seen(&at(1)), PullSeen::Unread(GhProblem::LoggedOut)));
        p.answer(&at(1), Ok(Some(Pr { number: 1, ..Pr::default() })));
        p.answer(&at(1), Err(GhProblem::Failed));
        assert!(matches!(p.seen(&at(1)), PullSeen::Known(pr) if pr.number == 1));
    }

    #[test]
    fn the_next_card_opens_at_once_only_right_after_another() {
        let (mut p, t) = (Previews::default(), Instant::now());
        p.turn(&link("a"), true, t);
        assert!(!p.took_over);
        p.turn(&link("b"), true, t);
        p.turn(&link("a"), false, t);
        assert_eq!((p.open.as_ref(), p.took_over), (Some(&link("b")), true), "the one left behind shuts nothing");
        p.turn(&link("b"), false, t);
        assert!(p.warm(t + WARM / 2) && !p.warm(t + WARM));
    }
}
