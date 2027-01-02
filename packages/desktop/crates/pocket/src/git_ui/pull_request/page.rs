use super::hero::{check_glyph, outcome_text};
use super::{APPROVING, MERGING, Page, PrEvent, PrSide, READYING, card_busy, fix_action, merge_head, tally};
use crate::chat::format_elapsed;
use crate::util::now_ms;
use git::github::{Check, Checks, Gate, Outcome, Pr, PrState};
use gpui_kit::component::scroll::ScrollableElement as _;
use gpui_kit::component::tooltip::Tooltip;
use gpui_kit::prelude::FluentBuilder as _;
use gpui_kit::*;
use theme::*;

/// How wide what a PR says runs before its lines get too long to read.
pub(crate) const READABLE: f32 = 920.;
pub(crate) const INSET: f32 = 28.;

pub(super) fn page_pad<E: Styled>(e: E) -> E {
    e.px(px(INSET)).pt(px(18.)).pb(px(24.))
}

/// The worst outcome and every count. From the tally: `runs` is empty until the PR's own page is read.
fn checks_told(c: Checks) -> Option<(Outcome, String)> {
    let counts = [
        (c.failed, Outcome::Failed, "{} failed"),
        (c.pending, Outcome::Pending, "{} in progress"),
        (c.passed - c.skipped, Outcome::Passed, "{} passed"),
        (c.skipped, Outcome::Skipped, "{} skipped"),
    ];
    let (_, worst, _) = counts.into_iter().find(|(n, ..)| *n > 0)?;
    Some((worst, tally(counts.map(|(n, _, said)| (n.into(), said)))))
}

pub(crate) fn checks_badge(c: Checks) -> Option<AnyElement> {
    let (worst, summary) = checks_told(c)?;
    let mark = match worst {
        Outcome::Pending => ui::own_view("pr-running", || spinner("pr-running", 13., WAITING_TEXT).into_any_element()).into_any_element(),
        _ => check_glyph("pr-page-checks", worst),
    };
    Some(div().id("pr-page-checks").child(mark).tooltip(move |window, cx| Tooltip::new(summary.clone()).build(window, cx)).into_any_element())
}

fn has_acts(page: &Page, pr: &Pr, fixing: bool) -> bool {
    pr.state == PrState::Open && if pr.draft { page.mine } else { page.asked || page.mine || fixing || pr.gate() == Gate::Ready }
}

const DIMMED: f32 = 0.45;

fn row_button(id: &'static str, label: &'static str, bg: Token, fg: Token) -> Stateful<Div> {
    div()
        .id(id)
        .flex_none()
        .h(px(34.))
        .px(px(14.))
        .flex()
        .items_center()
        .justify_center()
        .rounded(px(9.))
        .bg(bg)
        .text_color(fg)
        .font_weight(FontWeight::MEDIUM)
        .cursor_pointer()
        .hover(|s| s.opacity(0.88))
        .active(|s| s.opacity(0.76))
        .child(label)
}

#[derive(Clone, Copy, Debug, PartialEq)]
enum CheckLine {
    Title(usize),
    Group(Outcome, usize, bool),
    Run(usize),
}

pub(super) struct CheckList {
    rows: Vec<CheckLine>,
    list: ListState,
}

impl Default for CheckList {
    fn default() -> Self {
        Self { rows: Vec::new(), list: ListState::new(0, ListAlignment::Top, px(120.)) }
    }
}

fn check_lines(checks: &[Check], toggled: &std::collections::HashSet<String>) -> Vec<CheckLine> {
    let mut rows = vec![CheckLine::Title(checks.len())];
    for outcome in [Outcome::Failed, Outcome::Pending, Outcome::Passed, Outcome::Skipped] {
        let group = checks.iter().enumerate().filter(|(_, c)| c.outcome == outcome);
        let count = group.clone().count();
        if count == 0 {
            continue;
        }
        let open = toggled.contains(outcome_text(outcome)) == (outcome == Outcome::Skipped);
        rows.push(CheckLine::Group(outcome, count, open));
        if open {
            rows.extend(group.map(|(i, _)| CheckLine::Run(i)));
        }
    }
    rows
}

impl PrSide {
    pub(super) fn pr_page(&self, page: &Page, pr: &Pr, cx: &mut Context<Self>) -> Div {
        let body = if page.loading {
            let line = |width: f32| div().w(relative(width)).h(px(10.)).rounded(px(5.)).bg(FILL_3);
            div().mt(px(20.)).flex().flex_col().gap(px(12.)).children([0.92, 1., 0.84, 0.46].map(line))
        } else if page.failed {
            let retry =
                row_button("pr-page-retry", i18n::t("Try again"), FILL_2, TEXT).on_click(cx.listener(|this, _: &ClickEvent, _, cx| this.refresh_pr(cx)));
            let said = div().text_size(px(13.)).text_color(TEXT_2).child(i18n::t("Couldn't read this pull request from GitHub."));
            div().mt(px(16.)).flex().flex_wrap().items_center().gap(px(12.)).text_size(px(13.)).child(said).child(retry)
        } else {
            self.description_text(pr, cx)
        };
        div().w_full().max_w(px(READABLE)).mx_auto().flex().flex_col().child(body)
    }

    pub(super) fn layout_checks(&mut self) {
        let Some(pr) = &self.frame.pr else { return };
        let rows = check_lines(&pr.runs, &self.track.toggled_checks);
        if self.checks.rows != rows {
            let offset = self.checks.list.logical_scroll_top();
            self.checks.list.reset(rows.len());
            self.checks.list.scroll_to(offset);
            self.checks.rows = rows;
        }
    }

    pub(super) fn page_checks(&self, cx: &mut Context<Self>) -> Stateful<Div> {
        let rows = list(self.checks.list.clone(), cx.processor(|this, ix, _, cx| this.check_line(ix, cx))).size_full().pb(px(24.));
        div().id("pr-checks-list").relative().flex_1().min_h_0().child(rows).vertical_scrollbar(&self.checks.list)
    }

    fn check_line(&self, ix: usize, cx: &mut Context<Self>) -> AnyElement {
        let row = div().w_full().max_w(px(READABLE + 2. * INSET)).px(px(INSET)).mx_auto().text_size(px(13.));
        let card = div().border_x_1().border_color(SEPARATOR_STRONG).overflow_hidden();
        let Some(line) = self.checks.rows.get(ix).copied() else { return div().into_any_element() };
        match line {
            CheckLine::Title(n) => {
                let title = match n {
                    0 => i18n::t("No checks").to_string(),
                    _ => i18n::tf(if n == 1 { "{} check" } else { "{} checks" }, &[&n.to_string()]),
                };
                row.pt(px(18.)).pb(px(4.)).text_size(px(17.)).font_weight(FontWeight::SEMIBOLD).text_color(TEXT).child(title)
            }
            CheckLine::Run(i) => {
                let Some(check) = self.frame.pr.as_ref().and_then(|pr| pr.runs.get(i)) else { return div().into_any_element() };
                let last = !matches!(self.checks.rows.get(ix + 1), Some(CheckLine::Run(_)));
                row.child(card.when(last, |d| d.border_b_1().rounded_b(px(12.))).child(self.check_row(i, check, cx)))
            }
            CheckLine::Group(outcome, count, open) => {
                let name = outcome_text(outcome);
                let tone = match outcome {
                    Outcome::Failed => FAILED_TEXT,
                    Outcome::Pending => WAITING_TEXT,
                    Outcome::Passed => SUCCESS_TEXT,
                    Outcome::Skipped => TEXT_3,
                };

                let head = div()
                    .id(name)
                    .h(px(38.))
                    .px(px(16.))
                    .flex()
                    .items_center()
                    .gap(px(8.))
                    .bg(FILL_1)
                    .cursor_pointer()
                    .hover(|d| d.bg(FILL_2))
                    .active(|d| d.bg(FILL_3))
                    .child(icon(if open { "chevron-down" } else { "chevron-right" }, 12., TEXT_3))
                    .child(div().font_weight(FontWeight::SEMIBOLD).text_color(TEXT).child(i18n::t(name)))
                    .child(div().text_size(px(12.)).text_color(tone).child(count.to_string()))
                    .on_click(cx.listener(move |this, _: &ClickEvent, _, cx| {
                        super::flip(&mut this.track.toggled_checks, name);
                        this.layout_checks();
                        cx.notify();
                    }));

                let group = card.id(("pr-check-group", outcome as usize)).border_t_1().rounded_t(px(12.)).when(!open, |d| d.border_b_1().rounded_b(px(12.)));
                row.pt(px(14.)).child(group.child(head))
            }
        }
        .into_any_element()
    }

    fn check_row(&self, ix: usize, check: &Check, cx: &mut Context<Self>) -> Stateful<Div> {
        let url = check.url.clone();
        let workflow = check.job.as_ref().map(|job| &job.workflow).filter(|w| !w.is_empty() && **w != check.name);
        let elapsed = check.elapsed(now_ms() as u64).map(|d| format_elapsed(d.as_secs() as i64));
        let group = SharedString::from(format!("pr-check-{}-{ix}", check.outcome as usize));
        let name = check.name.clone();
        div()
            .id(("pr-check", ix))
            .group(group.clone())
            .h(px(42.))
            .px(px(16.))
            .flex()
            .items_center()
            .gap(px(12.))
            .border_t_1()
            .border_color(SEPARATOR)
            .child(check_glyph(("pr-check-spin", ix), check.outcome))
            .child(div().flex_1().min_w_0().truncate().font_weight(FontWeight::MEDIUM).text_color(TEXT).child(name.clone()))
            .children(workflow.map(|flow| div().max_w(relative(0.35)).truncate().text_size(px(12.)).text_color(TEXT_3).child(flow.clone())))
            .when(!url.is_empty(), |d| {
                d.cursor_pointer()
                    .hover(|s| s.bg(FILL_1))
                    .active(|s| s.bg(FILL_3))
                    .child(div().opacity(0.).group_hover(group, |s| s.opacity(1.)).child(icon("external", 13., TEXT_3)))
                    .on_click(cx.listener(move |this, _: &ClickEvent, window, cx| this.open_pr(url.clone(), window, cx)))
            })
            .child(div().w(px(68.)).flex_none().text_right().font_family(MONO).text_size(px(12.)).text_color(TEXT_2).children(elapsed))
            .tooltip(move |window, cx| Tooltip::new(name.clone()).build(window, cx))
    }

    pub(crate) fn page_acts(&self, cx: &mut Context<Self>) -> Option<Div> {
        let page = self.frame.page.as_ref()?;
        let (tree, pr) = self.shown_pr()?;
        let row = div().relative().mb(px(6.)).ml_auto().flex().flex_wrap().items_center().justify_end().gap(px(8.)).text_size(px(13.));
        let fixing = self.track.fixing(tree, pr);
        if page.failed || !has_acts(page, pr, fixing.is_some()) {
            return None;
        }
        if page.loading {
            let widths: &[f32] = if page.asked { &[84., 138.] } else { &[150.] };
            return Some(row.children(widths.iter().map(|w| div().w(px(*w)).h(px(34.)).rounded(px(9.)).bg(FILL_2))));
        }
        let busy = card_busy(self.busy.as_ref(), None, tree);
        let waits = |b: Stateful<Div>, starts: Option<&str>| match busy {
            None => b,
            now if now == starts => {
                let spin = div().absolute().inset_0().flex().items_center().justify_center().child(spinner("pr-page-busy", 14., ON_TEXT));
                b.relative().text_color(transparent_black()).child(spin)
            }
            Some(_) => b.opacity(DIMMED),
        };
        let row = |buttons: Vec<AnyElement>| row.children(buttons).children(busy.map(|_| div().absolute().inset_0().occlude()));
        if pr.draft {
            let ready =
                row_button("pr-ready", i18n::t("Ready for review"), TEXT, ON_TEXT).on_click(cx.listener(|this, _: &ClickEvent, _, cx| this.mark_ready(cx)));
            return Some(row(vec![waits(ready, Some(READYING)).into_any_element()]));
        }
        let review = page.asked.then(|| {
            let approve =
                row_button("pr-approve", i18n::t("Approve"), TEXT, ON_TEXT).on_click(cx.listener(|_, _: &ClickEvent, _, cx| cx.emit(PrEvent::Approve)));
            let changes = row_button("pr-request-changes", i18n::t("Request changes"), FILL_2, TEXT)
                .on_click(cx.listener(|this, _: &ClickEvent, window, cx| this.ask_changes(window, cx)));
            [waits(approve, Some(APPROVING)), waits(changes, None)]
        });
        let action = fix_action(pr, fixing.as_ref(), self.frame.observe_only || !page.mine);
        let ready = pr.gate() == Gate::Ready;
        let held = (!ready).then(|| {
            let (_, title, _, why) = merge_head(pr);
            format!("{title}: {why}")
        });
        let merging = busy.filter(|now| *now == MERGING);
        let merge = (page.mine || page.asked || ready).then(|| self.split(ready, merging, held, action.count() == 0 && !page.asked, cx));
        let merge = merge.map(|m| m.when(busy.is_some() && merging.is_none(), |d| d.opacity(DIMMED)));
        let fix = self.fix_button(action, cx).map(|f| waits(f, None));
        let buttons: Vec<AnyElement> =
            review.into_iter().flatten().chain(fix).map(IntoElement::into_any_element).chain(merge.map(IntoElement::into_any_element)).collect();
        Some(row(buttons))
    }
}

#[cfg(test)]
mod tests {
    use super::{checks_told, has_acts};
    use crate::git_ui::pull_request::Page;
    use git::github::{Checks, Mergeable, Outcome, Pr, PrState, Review};

    #[test]
    fn folding_a_check_group_keeps_the_other_jobs_in_their_original_order() {
        use super::CheckLine::*;
        use Outcome::*;
        let checks = [Passed, Skipped, Failed, Passed].map(|outcome| git::github::Check { name: String::new(), outcome, url: String::new(), job: None });
        assert_eq!(
            super::check_lines(&checks, &Default::default()),
            [Title(4), Group(Failed, 1, true), Run(2), Group(Passed, 2, true), Run(0), Run(3), Group(Skipped, 1, false)]
        );
        assert_eq!(
            super::check_lines(&checks, &["Failed".into(), "Skipped".into()].into()),
            [Title(4), Group(Failed, 1, false), Group(Passed, 2, true), Run(0), Run(3), Group(Skipped, 1, true), Run(1)]
        );
    }

    #[test]
    fn checks_are_told_by_the_worst_outcome_and_those_skipped_arent_told_as_passed() {
        let checks = Checks { passed: 12, failed: 1, pending: 2, skipped: 4 };
        assert_eq!(checks_told(checks), Some((Outcome::Failed, "1 failed · 2 in progress · 8 passed · 4 skipped".into())));
        assert_eq!(checks_told(Checks { passed: 3, ..Checks::default() }), Some((Outcome::Passed, "3 passed".into())));
        assert_eq!(checks_told(Checks { passed: 2, skipped: 2, ..Checks::default() }), Some((Outcome::Skipped, "2 skipped".into())));
        assert_eq!(checks_told(Checks::default()), None);
    }

    #[test]
    fn room_is_held_for_buttons_only_on_a_pr_that_will_have_some() {
        let (theirs, mine) = (Page::default(), Page { mine: true, ..Page::default() });
        let asked = Page { asked: true, ..Page::default() };
        let waiting = Pr { mergeable: Mergeable::Clean, blocked: true, review: Review::Required, ..Pr::default() };
        assert!(has_acts(&asked, &waiting, false) && has_acts(&mine, &waiting, false) && !has_acts(&theirs, &waiting, false));
        assert!(has_acts(&theirs, &waiting, true), "the session at work on it opens from there");
        assert!(has_acts(&theirs, &Pr { mergeable: Mergeable::Clean, ..Pr::default() }, false), "anyone who may can merge one that is ready");
        let draft = Pr { draft: true, ..waiting.clone() };
        assert!(has_acts(&mine, &draft, false) && !has_acts(&asked, &draft, true));
        assert!(!has_acts(&mine, &Pr { state: PrState::Merged, ..waiting }, false));
    }
}
