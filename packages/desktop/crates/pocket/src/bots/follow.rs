//! What a bot keeps in mind for the user, on its Automations page.

use super::panel::{boxed, group};
use crate::automations::logic::stamp;
use crate::desktop::Desktop;
use crate::util::now_ms;
use agents::bots::{Bot, FollowUp, FollowUpKind, FollowUpState, Verb};
use chrono::{DateTime, Days, Local, NaiveTime, TimeZone};
use gpui_kit::component::tooltip::Tooltip;
use gpui_kit::prelude::FluentBuilder as _;
use gpui_kit::*;
use std::fmt::Display;
use theme::*;

/// When the bots start to bring things up, in local time: `dayStarts` in pocketd.
const DAY_STARTS: u32 = 9;

/// When the bot brings `f` up, or by when it is due; empty for one without a date.
fn when<Tz: TimeZone>(f: &FollowUp, now: i64, tz: &Tz) -> String
where
    Tz::Offset: Display,
{
    let (due, back) = (stamp(f.due, now, tz), stamp(f.until, now, tz));
    match (f.kind, due.rsplit_once(' ')) {
        _ if !back.is_empty() => i18n::tf("Back {}", &[&back]),
        (FollowUpKind::Reminder, Some(_)) => i18n::tf("Reminder {}", &[&due]),
        (_, Some((day, _))) if f.due_day => i18n::tf("Due {}", &[day]),
        (_, Some(_)) => i18n::tf("Due {}", &[&due]),
        (FollowUpKind::Waiting, None) => i18n::t("You wait for this").to_string(),
        (_, None) => String::new(),
    }
}

/// The next morning after `now`, in unix ms.
fn tomorrow<Tz: TimeZone>(now: i64, tz: &Tz) -> i64 {
    let day = DateTime::from_timestamp_millis(now).unwrap_or_default().with_timezone(tz).date_naive() + Days::new(1);
    let morning = day.and_time(NaiveTime::from_hms_opt(DAY_STARTS, 0, 0).unwrap_or_default());
    tz.from_local_datetime(&morning).earliest().map_or(now, |t| t.timestamp_millis())
}

impl Desktop {
    /// The bot's follow-ups, the closed ones folded; `None` when it has none.
    pub(super) fn follow_ups_group(&self, bot: &Bot, cx: &mut Context<Self>) -> Option<Div> {
        let (open, closed): (Vec<_>, Vec<_>) = self.agents.bots.follow_ups(&bot.id).iter().partition(|f| f.state == FollowUpState::Open);
        if open.is_empty() && closed.is_empty() {
            return None;
        }
        let mut rows: Vec<AnyElement> = open.iter().map(|f| self.follow_up_row(f, bot, cx)).collect();
        if !closed.is_empty() {
            let id = format!("follow-ups-{}", bot.id);
            let shown = self.unfolded(&id);
            let head = div()
                .id("follow-ups-closed")
                .h(px(34.))
                .px(px(12.))
                .flex()
                .items_center()
                .gap(px(11.))
                .cursor_pointer()
                .text_size(px(12.5))
                .text_color(TEXT_3)
                .child(div().w(px(16.)).flex().justify_center().child(icon(if shown { "chevron-down" } else { "chevron-right" }, 13., TEXT_3)))
                .child(i18n::tf("{} closed", &[&closed.len().to_string()]))
                .on_click(cx.listener(move |this, _: &ClickEvent, _, cx| this.toggle_fold(&id, cx)));
            rows.push(head.into_any_element());
            if shown {
                rows.extend(closed.iter().map(|f| self.follow_up_row(f, bot, cx)));
            }
        }
        let hint = if bot.follow_ups {
            i18n::tf("{} brings these up in the daytime.", &[&bot.name])
        } else {
            i18n::tf("Follow-ups are off, so {} only says your reminders.", &[&bot.name])
        };
        Some(group("Follow-ups", None, boxed(rows), Some(hint)))
    }

    fn follow_up_row(&self, f: &FollowUp, bot: &Bot, cx: &mut Context<Self>) -> AnyElement {
        use FollowUpState::{Dismissed, Done, Open};
        let now = now_ms();
        let act = |id: String, glyph: &str, tip: &'static str, state: FollowUpState, until: Option<i64>, cx: &mut Context<Self>| {
            let (bot, follow_up_id) = (bot.id.clone(), f.id.clone());
            ui::icon_button_sized(SharedString::from(id), glyph, 24., TEXT_3).tooltip(move |window, cx| Tooltip::new(i18n::t(tip)).build(window, cx)).on_click(
                cx.listener(move |this, _: &ClickEvent, _, cx| {
                    this.ask_bot(&bot, Verb::FollowUp { follow_up_id: follow_up_id.clone(), state, until }, cx);
                }),
            )
        };
        let open = f.state == Open;
        let mark = match f.state {
            Open => act(format!("follow-done-{}", f.id), "status-todo", "Mark done", Done, None, cx),
            Done => act(format!("follow-open-{}", f.id), "circle-check", "Reopen", Open, None, cx),
            Dismissed => act(format!("follow-open-{}", f.id), "circle-x", "Reopen", Open, None, cx),
        };
        let quote = Some(&f.quote).filter(|q| !q.is_empty()).map(|q| format!("“{q}”"));
        let about: Vec<String> = [Some(when(f, now, &Local)).filter(|w| open && !w.is_empty()), quote].into_iter().flatten().collect();
        let ends = open.then(|| {
            div()
                .flex()
                .flex_none()
                .invisible()
                .group_hover("follow-row", |s| s.visible())
                .child(act(format!("follow-later-{}", f.id), "clock", "Tomorrow", Open, Some(tomorrow(now, &Local)), cx))
                .child(act(format!("follow-drop-{}", f.id), "x", "Dismiss", Dismissed, None, cx))
        });
        div()
            .id(SharedString::from(format!("follow-{}", f.id)))
            .group("follow-row")
            .pl(px(8.))
            .pr(px(6.))
            .py(px(8.))
            .flex()
            .items_center()
            .gap(px(7.))
            .child(mark)
            .child(
                div()
                    .flex_1()
                    .min_w_0()
                    .flex()
                    .flex_col()
                    .gap(px(2.))
                    .child(
                        div()
                            .text_size(px(13.))
                            .line_height(px(18.))
                            .font_weight(FontWeight::MEDIUM)
                            .text_color(if open { TEXT } else { TEXT_3 })
                            .child(f.title.clone()),
                    )
                    .when(!about.is_empty(), |d| d.child(div().truncate().text_size(px(11.5)).text_color(TEXT_3).child(about.join(" · ")))),
            )
            .children(ends)
            .into_any_element()
    }
}

#[cfg(test)]
mod tests {
    use super::{tomorrow, when};
    use agents::bots::FollowUp;
    use agents::bots::FollowUpKind::{self, Goal, Promise, Reminder, Waiting};
    use chrono::{TimeZone, Utc};

    fn at(day: u32, hour: u32) -> i64 {
        Utc.with_ymd_and_hms(2026, 10, day, hour, 30, 0).unwrap().timestamp_millis()
    }

    #[test]
    fn a_follow_up_says_the_day_it_is_due_and_the_time_only_when_it_has_one() {
        let now = at(5, 14);
        let due = |kind: FollowUpKind, due: i64, due_day: bool, until: i64| when(&FollowUp { kind, due, due_day, until, ..Default::default() }, now, &Utc);
        assert_eq!(due(Promise, at(6, 0), true, 0), "Due Tomorrow");
        assert_eq!(due(Goal, at(6, 15), false, 0), "Due Tomorrow 15:30");
        assert_eq!(due(Reminder, at(5, 15), false, 0), "Reminder Today 15:30");
        assert_eq!(due(Promise, at(6, 0), true, at(7, 9)), "Back Wed 09:30", "one put off says when it comes back");
        assert_eq!([due(Waiting, 0, false, 0), due(Promise, 0, false, 0)], ["You wait for this", ""]);
    }

    #[test]
    fn tomorrow_is_the_next_morning_whatever_the_hour() {
        let morning = Utc.with_ymd_and_hms(2026, 10, 6, 9, 0, 0).unwrap().timestamp_millis();
        assert_eq!([tomorrow(at(5, 1), &Utc), tomorrow(at(5, 23), &Utc)], [morning, morning]);
    }
}
