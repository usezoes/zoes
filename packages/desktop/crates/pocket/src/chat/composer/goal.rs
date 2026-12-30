use super::{ChatBoxEvent, ComposerState, hang};
use crate::chat::working::format_elapsed;
use crate::composer::{self, Menu};
use crate::terminal_view::context::thousands;
use crate::util::{ago_long, now_ms};
use agents::{Goal, GoalStatus, Summary};
use gpui_kit::component::scroll::ScrollableElement as _;
use gpui_kit::prelude::FluentBuilder as _;
use gpui_kit::*;
use i18n::{t, tf};
use std::time::Duration;
use theme::*;

const WIDTH: f32 = 340.;
const WHY_LINES: usize = 4;
const OBJECTIVE_LINES: usize = 2;
/// The Latin letters sure to fit a line of the menu.
const LINE_CHARS: usize = 40;

/// The tokens the goal used, against its budget when it has one.
fn spent(goal: &Goal) -> Option<String> {
    match (goal.tokens_used, goal.token_budget) {
        (0, 0) => None,
        (used, 0) => Some(tf("{} tokens", &[&thousands(used)])),
        (used, budget) => Some(tf("{} of {} tokens", &[&thousands(used), &thousands(budget)])),
    }
}

fn has_pill(status: GoalStatus) -> bool {
    matches!(status, GoalStatus::Active | GoalStatus::Paused)
}

/// The menu's heading and the line under it, for an agent that `checks` its goal or not.
fn standing(goal: &Goal, checks: bool) -> (&'static str, &str) {
    match goal.status {
        GoalStatus::Paused => ("Paused", ""),
        _ if goal.checked_at > 0 => ("Not met yet", reason(&goal.unmet)),
        // An older pocketd sends no start and no checks, so a goal without any may have been checked.
        _ if checks && goal.started_at > 0 => ("Not checked yet", t("Claude checks the goal each time it is about to stop.")),
        _ => ("In progress", ""),
    }
}

/// Claude's reason without the words that only repeat it's unmet.
fn reason(unmet: &str) -> &str {
    let rest = unmet.strip_prefix("Condition not met.").unwrap_or(unmet).trim();
    if rest.is_empty() { unmet } else { rest }
}

/// The goal as typed, without the list of attached paths that ends it.
fn objective(goal: &Goal) -> &str {
    let typed = composer::split_attachments(&goal.objective).text;
    if typed.is_empty() { &goal.objective } else { typed }
}

/// `text` run together to fill the `lines` it is cut to, or as written when `whole`.
fn cut(text: &str, lines: usize, whole: bool) -> Div {
    if whole { div().child(text.to_string()) } else { div().line_clamp(lines).text_ellipsis().child(text.split_whitespace().collect::<Vec<_>>().join(" ")) }
}

/// Whether `text` may not fit `lines` of the menu; a CJK letter takes the room of two.
fn overflows(text: &str, lines: usize) -> bool {
    text.chars().map(|c| if c >= '\u{2E80}' { 2 } else { 1 }).sum::<usize>() > lines * LINE_CHARS
}

/// The time the goal has run, counting on by itself.
fn clock(started_at: i64) -> impl IntoElement {
    ui::own_view(("chat-goal-clock", started_at as usize), move || {
        div()
            .with_animation("chat-goal-clock", Animation::new(Duration::from_secs(1)).repeat_synced().with_max_fps(2.), move |d, _| {
                d.child(tf("Active {}", &[&format_elapsed((now_ms() - started_at) / 1000)]))
            })
            .into_any_element()
    })
}

fn row(left: impl IntoElement, right: Option<AnyElement>) -> Div {
    let right = right.map(|r| div().flex_none().text_size(px(12.)).font_weight(FontWeight::NORMAL).text_color(TEXT_3).child(r));
    div().flex().items_center().justify_between().gap(px(12.)).child(left).children(right)
}

impl ComposerState {
    pub(super) fn goal_pill(&self, agent: &Summary, view_only: bool, cx: &mut Context<Self>) -> Option<Div> {
        let open = self.menu_open(&agent.id, Menu::Goal);
        let Some(goal) = agent.goal.as_ref().filter(|g| !view_only && has_pill(g.status)) else {
            // Left open as the goal ends, the menu would pop up by itself over the next goal.
            if open {
                let this = cx.entity();
                cx.defer(move |cx| this.update(cx, |c, cx| c.close_menu(cx)));
            }
            return None;
        };
        let (glyph, mark, text) = if goal.status == GoalStatus::Paused { ("goal-paused", TEXT_3, TEXT_3) } else { ("goal", GOAL_TEXT, TEXT) };
        let id = agent.id.clone();
        let chip = ui::popover_trigger(
            composer::pill()
                .id("chat-goal")
                .pr(px(8.))
                .cursor_pointer()
                .when(open, |d| d.bg(FILL_2))
                .hover(|s| s.bg(FILL_2))
                .child(icon(glyph, 14., mark))
                .child(div().whitespace_nowrap().text_color(text).child(t("Goal").to_string())),
            open,
            cx.listener(move |this, _: &MouseDownEvent, window, cx| {
                this.take_input(&id, window, cx);
                this.draft.toggle(Menu::Goal);
                cx.notify();
            }),
        );
        let menu = open.then(|| self.chat_goal_menu(agent, goal, cx));
        Some(div().relative().flex_none().child(chip).children(menu))
    }

    fn chat_goal_menu(&self, agent: &Summary, goal: &Goal, cx: &mut Context<Self>) -> Div {
        // Sent at once rather than queued behind the turn, which a goal can keep going for long.
        let send = |text: &'static str| {
            let agent = agent.id.clone();
            cx.listener(move |this, _: &ClickEvent, _, cx| {
                cx.emit(ChatBoxEvent::Prompt { agent: agent.clone(), text });
                this.close_menu(cx);
            })
        };
        let backend = chat::for_provider(&agent.provider);
        let whole = self.draft.goal_whole;
        let ((standing, why), objective) = (standing(goal, backend.checks_goal()), objective(goal));

        let aside = if goal.checked_at > 0 { Some(ago_long(goal.checked_at, now_ms())) } else { spent(goal) };
        let head = row(div().font_weight(FontWeight::MEDIUM).child(t(standing).to_string()), aside.map(IntoElement::into_any_element));
        let meter = (goal.token_budget > 0).then(|| {
            let used = (goal.tokens_used as f32 / goal.token_budget as f32).min(1.);
            div().mt(px(8.)).h(px(3.)).rounded(px(2.)).bg(FILL_3).child(div().h_full().w(relative(used)).rounded(px(2.)).bg(TEXT_2))
        });
        let asked = div()
            .mt(px(12.))
            .pt(px(10.))
            .border_t_1()
            .border_color(SEPARATOR)
            .text_size(px(12.))
            .line_height(px(17.))
            .text_color(TEXT_3)
            .child(row(t("Goal").to_string(), (goal.started_at > 0).then(|| clock(goal.started_at).into_any_element())))
            .child(cut(objective, OBJECTIVE_LINES, whole).mt(px(2.)).text_color(TEXT_2));
        let body = div()
            .id("chat-goal-body")
            .max_h(px(260.))
            .overflow_y_scroll()
            .track_scroll(&self.draft.goal_scroll)
            .px(px(14.))
            .pt(px(12.))
            .pb(px(4.))
            .text_size(px(13.))
            .line_height(px(19.))
            .child(head)
            .children(meter)
            .children((!why.is_empty()).then(|| cut(why, WHY_LINES, whole).mt(px(4.)).text_color(TEXT_BODY)))
            .child(asked);

        let is_cut = overflows(why, WHY_LINES) || overflows(objective, OBJECTIVE_LINES);
        let more = is_cut.then(|| {
            div()
                .id("chat-goal-more")
                .px(px(6.))
                .py(px(4.))
                .cursor_pointer()
                .text_size(px(12.))
                .text_color(TEXT_3)
                .hover(|s| s.text_color(TEXT))
                .child(if whole { t("Show less") } else { t("Show all") }.to_string())
                .on_click(cx.listener(|this, _: &ClickEvent, _, cx| {
                    this.draft.goal_whole ^= true;
                    cx.notify();
                }))
        });
        let action = |id, variant, label, text| ui::button(id, variant, None, t(label)).h(px(28.)).on_click(send(text));
        let pause_or_resume = backend.pauses_goal().then(|| match goal.status {
            GoalStatus::Paused => action("chat-goal-resume", ui::Variant::Secondary, "Resume", "/goal resume"),
            _ => action("chat-goal-pause", ui::Variant::Secondary, "Pause", "/goal pause"),
        });
        let clear = action("chat-goal-clear", ui::Variant::Ghost, "Clear goal", "/goal clear").text_color(TEXT_2);
        let foot = div().p(px(8.)).flex().items_center().gap(px(4.)).children(more).child(div().flex_1()).child(clear).children(pause_or_resume);
        let pop = ui::pop(div().id("chat-goal-menu"))
            .w(px(WIDTH))
            .flex()
            .flex_col()
            .text_color(TEXT)
            .child(div().relative().child(body).vertical_scrollbar(&self.draft.goal_scroll))
            .child(foot);
        hang("chat-goal-menu", pop, Self::close_menu, cx)
    }
}

#[cfg(test)]
mod tests {
    use super::{Goal, GoalStatus, has_pill, objective, overflows, reason, spent, standing};

    #[test]
    fn a_goal_keeps_its_pill_only_while_active_or_paused() {
        assert!(has_pill(GoalStatus::Active) && has_pill(GoalStatus::Paused));
        assert!(!has_pill(GoalStatus::Complete) && !has_pill(GoalStatus::Blocked));
    }

    #[test]
    fn a_goal_shows_its_tokens_against_a_budget_only_when_it_has_one() {
        let goal = |used, budget| Goal { tokens_used: used, token_budget: budget, ..Default::default() };
        assert_eq!(spent(&goal(16510, 50000)).as_deref(), Some("16,510 of 50,000 tokens"));
        assert_eq!(spent(&goal(16510, 0)).as_deref(), Some("16,510 tokens"));
        assert_eq!(spent(&goal(0, 0)), None);
    }

    #[test]
    fn a_goal_says_it_is_unchecked_only_when_its_checks_would_show() {
        let goal = |status, started_at, checked_at| Goal { status, started_at, checked_at, ..Default::default() };
        let says = |goal: Goal, checks| standing(&goal, checks).0;
        assert_eq!(says(goal(GoalStatus::Active, 1, 2), true), "Not met yet");
        assert_eq!(says(goal(GoalStatus::Active, 1, 0), true), "Not checked yet");
        assert_eq!(says(goal(GoalStatus::Active, 0, 0), true), "In progress", "an older pocketd leaves checks out");
        assert_eq!(says(goal(GoalStatus::Active, 1, 0), false), "In progress", "Codex has no checks");
        assert_eq!(says(goal(GoalStatus::Paused, 0, 0), false), "Paused");
    }

    #[test]
    fn a_reason_drops_the_words_its_heading_says() {
        assert_eq!(reason("Condition not met. 2 tests fail."), "2 tests fail.");
        assert_eq!(reason("2 tests fail."), "2 tests fail.");
        assert_eq!(reason("Condition not met."), "Condition not met.");
    }

    #[test]
    fn only_wide_letters_take_the_room_of_two() {
        assert!(!overflows(&"a".repeat(80), 2) && overflows(&"a".repeat(81), 2));
        assert!(!overflows(&"목".repeat(40), 2) && overflows(&"목".repeat(41), 2));
        assert!(!overflows(&"ế".repeat(80), 2), "a Vietnamese letter is as narrow as a Latin one");
    }

    #[test]
    fn an_objective_leaves_out_its_attachments_unless_they_are_all_of_it() {
        let goal = |text: &str| Goal { objective: text.into(), ..Default::default() };
        assert_eq!(objective(&goal("Fix CI\n\n# Attached files\n\n- /r/main.rs")), "Fix CI");
        assert_eq!(objective(&goal("# Attached files\n\n- /r/main.rs")), "# Attached files\n\n- /r/main.rs");
    }
}
