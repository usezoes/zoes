use super::hero::{check_glyph, vd};
use super::{APPROVING, Branch, MERGING, Page, PrEvent, PrSide, READYING, card_busy, fix_action, merge_head, tally};
use crate::terminal_view::context::thousands;
use crate::util::{ago, now_ms};
use git::github::{Checks, Gate, Outcome, Pr, PrState};
use gpui_kit::prelude::FluentBuilder as _;
use gpui_kit::*;
use theme::*;

/// How wide what a PR says runs before its lines get too long to read.
pub(crate) const READABLE: f32 = 800.;

pub(super) fn page_pad<E: Styled>(e: E) -> E {
    e.px(px(20.)).pt(px(18.)).pb(px(24.))
}

/// The worst outcome and every count, from the tally the list has before the runs are read; `None` without checks.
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

/// Whether the PR has buttons, from what the list already knows of it.
fn has_acts(page: &Page, pr: &Pr) -> bool {
    pr.state == PrState::Open && if pr.draft { page.mine } else { page.asked || page.mine || pr.gate() == Gate::Ready }
}

/// How faint a button is while another's work holds it up.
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

impl PrSide {
    pub(super) fn pr_page(&self, page: &Page, tree: &str, pr: &Pr, repo: &Branch, cx: &mut Context<Self>) -> Div {
        let body = if page.loading {
            let line = |width: f32| div().w(relative(width)).h(px(10.)).rounded(px(5.)).bg(FILL_3);
            div().mt(px(20.)).flex().flex_col().gap(px(12.)).children([0.92, 1., 0.84, 0.46].map(line))
        } else if page.failed {
            let retry =
                row_button("pr-page-retry", i18n::t("Try again"), FILL_2, TEXT).on_click(cx.listener(|this, _: &ClickEvent, _, cx| this.refresh_pr(cx)));
            let said = div().text_size(px(13.)).text_color(TEXT_2).child(i18n::t("Couldn't read this pull request from GitHub."));
            div().mt(px(16.)).flex().flex_wrap().items_center().gap(px(12.)).text_size(px(13.)).child(said).child(retry)
        } else {
            self.description_text(pr, cx).mt(px(16.))
        };
        let props = div().mt(px(18.)).mx(px(-8.)).pt(px(8.)).border_t_1().border_color(SEPARATOR).flex().flex_col();
        div()
            .w_full()
            .max_w(px(READABLE))
            .mx_auto()
            .flex()
            .flex_col()
            .child(div().text_size(px(15.5)).line_height(px(20.)).font_weight(FontWeight::SEMIBOLD).text_color(TEXT).child(pr.title.clone()))
            .child(self.page_byline(page, pr))
            .child(self.page_summary(page, pr, cx))
            .children((self.track.checks_open && !pr.runs.is_empty()).then(|| div().mt(px(8.)).child(self.checks_list(pr, cx))))
            .children(self.page_acts(page, tree, pr, cx))
            .child(body)
            .children((!page.loading).then(|| self.facts(props, pr, repo, cx)))
    }

    fn page_byline(&self, page: &Page, pr: &Pr) -> Div {
        div()
            .mt(px(10.))
            .min_w_0()
            .flex()
            .items_center()
            .gap(px(8.))
            .text_size(px(13.))
            .line_height(px(18.))
            .text_color(TEXT_3)
            .whitespace_nowrap()
            .child(self.face(&pr.author, 20.))
            .child(div().min_w_0().truncate().font_weight(FontWeight::MEDIUM).text_color(TEXT_BODY).child(pr.author.clone()))
            .child(vd())
            .child(
                div()
                    .min_w_0()
                    .flex_shrink(100.)
                    .flex()
                    .gap(px(4.))
                    .child(div().min_w_0().truncate().text_ellipsis_middle().child(page.repo.clone()))
                    .child(div().flex_none().child(format!("#{}", pr.number))),
            )
            .child(vd())
            .child(div().flex_none().child(ago(pr.opened as i64, now_ms())))
            .child(
                div()
                    .ml_auto()
                    .flex()
                    .flex_none()
                    .gap(px(6.))
                    .child(div().text_color(SUCCESS_TEXT).child(format!("+{}", thousands(pr.additions.into()))))
                    .child(div().text_color(FAILED_TEXT).child(format!("−{}", thousands(pr.deletions.into())))),
            )
    }

    fn page_summary(&self, page: &Page, pr: &Pr, cx: &mut Context<Self>) -> Div {
        let part = |id: &'static str| {
            div()
                .id(id)
                .h(px(28.))
                .mx(px(-6.))
                .px(px(6.))
                .flex()
                .flex_none()
                .items_center()
                .gap(px(6.))
                .rounded(px(7.))
                .cursor_pointer()
                .hover(|s| s.bg(FILL_2))
                .active(|s| s.bg(FILL_3))
        };
        let status = page.standing.as_ref().map(|(text, tone)| {
            let (glyph, color) = crate::git_ui::pull_requests::glyph(pr);
            div().flex().flex_none().items_center().gap(px(6.)).text_color(*tone).child(icon(glyph, 14., color)).child(text.clone())
        });
        let checks = checks_told(pr.checks).map(|(worst, said)| {
            let told = div().flex().items_center().gap(px(6.)).when(worst == Outcome::Failed, |d| d.text_color(FAILED_TEXT));
            told.child(check_glyph("pr-page-checks-spin", worst)).child(said)
        });
        let checks = match checks {
            None => div().child(i18n::t("No checks")).into_any_element(),
            Some(told) if page.failed => told.into_any_element(),
            Some(told) => part("pr-page-checks")
                .child(told)
                .child(self.checks_chevron())
                .on_click(cx.listener(|this, _: &ClickEvent, _, cx| {
                    this.track.toggle_checks();
                    cx.notify();
                }))
                .into_any_element(),
        };
        let open = pr.unresolved().count();
        let comments = (open > 0).then(|| {
            part("pr-page-comments")
                .child(icon("comment", 13., TEXT_2))
                .child(i18n::tf(if open == 1 { "{} open comment" } else { "{} open comments" }, &[&open.to_string()]))
                .on_click(cx.listener(|_, _: &ClickEvent, _, cx| cx.emit(PrEvent::ShowConversation)))
        });
        div()
            .mt(px(10.))
            .min_h(px(28.))
            .flex()
            .flex_wrap()
            .items_center()
            .gap_x(px(16.))
            .gap_y(px(4.))
            .text_size(px(12.5))
            .text_color(TEXT_2)
            .children(status)
            .child(checks)
            .children(comments)
    }

    fn page_acts(&self, page: &Page, tree: &str, pr: &Pr, cx: &mut Context<Self>) -> Option<Div> {
        let row = div().relative().mt(px(12.)).flex().flex_wrap().items_center().gap(px(8.)).text_size(px(13.));
        if page.failed || pr.state != PrState::Open {
            return None;
        }
        if page.loading {
            let widths: &[f32] = if page.asked { &[84., 138.] } else { &[150.] };
            return has_acts(page, pr).then(|| row.children(widths.iter().map(|w| div().w(px(*w)).h(px(34.)).rounded(px(9.)).bg(FILL_2))));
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
        // Buttons keep their places while `gh` works, under a cover that takes the presses.
        let row = |buttons: Vec<AnyElement>| row.children(buttons).children(busy.map(|_| div().absolute().inset_0().occlude()));
        if pr.draft {
            let ready =
                row_button("pr-ready", i18n::t("Ready for review"), TEXT, ON_TEXT).on_click(cx.listener(|this, _: &ClickEvent, _, cx| this.mark_ready(cx)));
            return page.mine.then(|| row(vec![waits(ready, Some(READYING)).into_any_element()]));
        }
        let review = page.asked.then(|| {
            let approve =
                row_button("pr-approve", i18n::t("Approve"), TEXT, ON_TEXT).on_click(cx.listener(|_, _: &ClickEvent, _, cx| cx.emit(PrEvent::Approve)));
            let changes = row_button("pr-request-changes", i18n::t("Request changes"), FILL_2, TEXT)
                .on_click(cx.listener(|this, _: &ClickEvent, window, cx| this.ask_changes(window, cx)));
            [waits(approve, Some(APPROVING)), waits(changes, None)]
        });
        let action = fix_action(pr, self.track.fixing(tree, pr).as_ref(), self.frame.observe_only || !page.mine);
        let ready = pr.gate() == Gate::Ready;
        let held = (!ready).then(|| {
            let (_, title, _, why) = merge_head(pr);
            format!("{title}: {why}")
        });
        let merging = busy.filter(|now| *now == MERGING);
        let merge = (page.mine || ready).then(|| self.split(ready, merging, held, action.count() == 0 && !page.asked, cx));
        let merge = merge.map(|m| m.when(busy.is_some() && merging.is_none(), |d| d.opacity(DIMMED)));
        let fix = self.fix_button(action, cx).map(|f| waits(f, None));
        let buttons: Vec<AnyElement> =
            review.into_iter().flatten().chain(fix).map(IntoElement::into_any_element).chain(merge.map(IntoElement::into_any_element)).collect();
        (!buttons.is_empty()).then(|| row(buttons))
    }
}

#[cfg(test)]
mod tests {
    use super::{checks_told, has_acts};
    use crate::git_ui::pull_request::Page;
    use git::github::{Checks, Mergeable, Outcome, Pr, PrState, Review};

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
        assert!(has_acts(&asked, &waiting) && has_acts(&mine, &waiting) && !has_acts(&theirs, &waiting));
        assert!(has_acts(&theirs, &Pr { mergeable: Mergeable::Clean, ..Pr::default() }), "anyone who may can merge one that is ready");
        let draft = Pr { draft: true, ..waiting.clone() };
        assert!(has_acts(&mine, &draft) && !has_acts(&asked, &draft));
        assert!(!has_acts(&mine, &Pr { state: PrState::Merged, ..waiting }));
    }
}
