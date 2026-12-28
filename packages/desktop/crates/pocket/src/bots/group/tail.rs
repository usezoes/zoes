//! The row under a group's messages: the bots at work, and what they do.

use super::faces::stack;
use super::{Desktop, joined};
use crate::bots::chat::doing::said;
use crate::bots::face::Looks;
use agents::Item;
use agents::bot_chat::Message;
use agents::groups::{Group, GroupWork};
use gpui_kit::prelude::FluentBuilder as _;
use gpui_kit::*;
use std::time::Duration;
use theme::*;

/// How tall the row is, which is kept while nothing shows in it, so that nothing moves as work begins and ends.
const HEIGHT: f32 = 38.;
const BEAT: Duration = Duration::from_millis(1200);
/// How much later in a beat each dot rises than the one before.
const LATER: f32 = 0.125;

#[derive(Debug, PartialEq)]
enum Now<'a> {
    /// A message was just sent.
    Soon,
    /// It is being worked out who answers.
    Choosing,
    One(&'a str, Option<&'a Item>),
    Several(Vec<&'a str>),
    /// Each waits for its turn, this one the shortest.
    Next(&'a str),
}

/// What goes on in a group: `asking` are the bots that wait for the user, who are at nothing.
fn now<'a>(work: Option<&'a GroupWork>, asking: &[&str], just_sent: bool) -> Option<Now<'a>> {
    let bots = || work.into_iter().flat_map(|w| &w.bots).filter(|b| !asking.contains(&b.bot_id.as_str()));
    let working: Vec<_> = bots().filter(|b| !b.waits).collect();
    match working.as_slice() {
        [one] => Some(Now::One(&one.bot_id, one.item.as_deref())),
        [_, ..] => Some(Now::Several(working.iter().map(|b| b.bot_id.as_str()).collect())),
        [] if work.is_some_and(|w| w.choosing) => Some(Now::Choosing),
        [] => bots().next().map(|b| Now::Next(&b.bot_id)).or(just_sent.then_some(Now::Soon)),
    }
}

/// How clear a dot is `t` through a beat, and how far it is up.
fn beat(t: f32) -> (f32, f32) {
    let up = (1. - ((t.rem_euclid(1.) - 0.3) / 0.3).abs()).max(0.);
    (0.35 + 0.65 * up, 2. * up)
}

fn dots(t: Option<f32>) -> Div {
    let dots = (0..3).map(move |i| {
        let (clear, up) = t.map_or((0.6, 0.), |t| beat(t - i as f32 * LATER));
        ui::dot(6., TEXT_3).relative().top(px(-up)).opacity(clear)
    });
    div().h(px(HEIGHT)).px(px(14.)).flex().flex_none().items_center().gap(px(4.)).rounded(px(HEIGHT / 2.)).bg(THEIRS).children(dots)
}

impl Desktop {
    pub(super) fn group_tail(&self, g: &Group, cx: &App) -> Div {
        let row = div().h(px(HEIGHT)).w_full();
        let messages = self.agents.bots.chat(&g.id).map_or(&[][..], |c| &c.messages);
        let asking: Vec<&str> = messages.iter().filter(|m| m.open_ask().is_some()).map(|m| m.author.as_str()).collect();
        let just_sent = self.bots.talks.get(&g.id).is_some_and(|t| t.waits());
        let Some(now) = now(self.agents.bots.group_work(&g.id), &asking, just_sent) else { return row };
        let who = |bot: &str| self.who(g, bot);
        let (bots, text) = match &now {
            Now::Soon => (vec![g.lead.as_str()], String::new()),
            Now::Choosing => (vec![g.lead.as_str()], i18n::t("Choosing who answers").into()),
            Now::One(bot, item) => {
                let one = who(bot);
                let does = item.and_then(|i| said(i, &one.provider));
                (vec![*bot], does.map_or_else(|| i18n::tf("{} is thinking", &[&one.name]), |(does, _)| format!("{} · {does}", one.name)))
            }
            Now::Several(bots) => (bots.clone(), i18n::tf("{} are working", &[&joined(&bots.iter().map(|b| who(b).name).collect::<Vec<_>>())])),
            Now::Next(bot) => (vec![*bot], i18n::tf("{} is next", &[&who(bot).name])),
        };
        let looks: Vec<Looks> = bots.into_iter().filter(|b| !b.is_empty()).map(|b| who(b).looks).collect();
        let faces = stack(&looks, 24.).when(matches!(now, Now::Soon | Now::Choosing), |d| d.opacity(0.35));
        let dots = if cx.reduce_motion() || self.capturing {
            dots(None).into_any_element()
        } else {
            let beats =
                || div().with_animation("dots", Animation::new(BEAT).repeat_synced().with_max_fps(30.), |d, t| d.child(dots(Some(t)))).into_any_element();
            ui::own_view(SharedString::from(format!("group-dots-{}", g.id)), beats).into_any_element()
        };
        let text = div().flex_1().min_w_0().truncate().text_size(px(13.)).text_color(TEXT_3).child(text);
        row.flex().items_center().gap(px(8.)).child(faces).child(div().flex_none().child(dots)).child(text)
    }

    /// The bots still at work on what the message `asked` had them do.
    pub(super) fn helpers_at_work(&self, g: &Group, asked: &Message, over: impl Fn(&str) -> bool) -> Option<Div> {
        let work = self.agents.bots.group_work(&g.id)?;
        let left: Vec<_> = asked.to.iter().filter(|b| !over(b) && work.bots.iter().any(|w| w.bot_id == **b)).map(|b| self.who(g, b)).collect();
        let looks: Vec<Looks> = left.iter().map(|w| w.looks).collect();
        let names = joined(&left.iter().map(|w| w.name.as_str()).collect::<Vec<_>>());
        let text = match left.len() {
            0 => return None,
            1 => i18n::tf("{} is working", &[&names]),
            _ => i18n::tf("{} are working", &[&names]),
        };
        let text = div().min_w_0().truncate().text_size(px(13.)).text_color(TEXT_3).child(text);
        Some(div().mt(px(14.)).flex().items_center().gap(px(8.)).child(stack(&looks, 24.)).child(text))
    }
}

#[cfg(test)]
mod tests {
    use super::{Now, now};
    use agents::groups::{GroupWork, SeatWork};

    fn seat(bot: &str, waits: bool) -> SeatWork {
        SeatWork { bot_id: bot.into(), waits, item: None }
    }

    #[test]
    fn the_row_tells_of_those_at_work_before_the_choice_and_those_still_to_come() {
        let mut work = GroupWork { choosing: true, bots: vec![seat("a", false), seat("b", false), seat("c", true)] };
        assert_eq!(now(Some(&work), &[], true), Some(Now::Several(vec!["a", "b"])));
        work.bots.remove(1);
        assert_eq!(now(Some(&work), &[], true), Some(Now::One("a", None)));
        work.bots.remove(0);
        assert_eq!(now(Some(&work), &[], true), Some(Now::Choosing));
        work.choosing = false;
        assert_eq!(now(Some(&work), &[], true), Some(Now::Next("c")));
        assert_eq!((now(None, &[], true), now(None, &[], false)), (Some(Now::Soon), None));
    }

    #[test]
    fn a_bot_that_waits_for_the_user_is_not_at_work() {
        let work = GroupWork { choosing: false, bots: vec![seat("a", false), seat("b", false)] };
        assert_eq!(now(Some(&work), &["a"], false), Some(Now::One("b", None)));
        assert_eq!(now(Some(&work), &["a", "b"], false), None);
    }
}
