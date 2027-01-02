//! The messages of a group: a run is one bot's bubbles, its name over the first and its face beside the last.

use super::faces::stack;
use super::{Desktop, EDGE, Side, WIDE, joined};
use crate::automations::logic::clock;
use crate::bots::chat::bubble::{Near, act, ours, theirs, time, words};
use crate::bots::chat::look::WORDS;
use crate::bots::chat::notch::ROOM;
use crate::bots::chat::{lit_row, room};
use crate::bots::face::{Looks, face};
use agents::bot_chat::{From, Gap, Message, Row, Says};
use agents::groups::Group;
use agents::{Permission, Question};
use chrono::Local;
use gpui_kit::component::tooltip::Tooltip;
use gpui_kit::prelude::FluentBuilder as _;
use gpui_kit::*;
use theme::*;

const FACE: f32 = 24.;
/// How far over the bottom of its bubble a face stands.
const FACE_UP: f32 = 7.;

/// Where a message is in the run of its author.
#[derive(Clone, Copy, Debug, PartialEq)]
pub(super) struct Place {
    first: bool,
    last: bool,
    near: Near,
}

/// The one question `ask` asks, unless it takes several answers.
fn one_question(ask: &Permission) -> Option<Question> {
    let mut questions = ask.questions();
    questions.pop().filter(|q| questions.is_empty() && !q.multi_select)
}

/// Whether the answers to pick from stand under it.
fn offers(m: &Message) -> bool {
    m.kind == Says::Ask && !m.closed && m.ask.as_ref().and_then(one_question).is_some_and(|q| !q.options.is_empty())
}

/// `over` and `under` are the messages next to `m` in its run.
fn place(over: Option<&Message>, m: &Message, under: Option<&Message>) -> Place {
    let bubble = |m: &Message| m.kind != Says::Passed;
    let near = Near { over: over.is_some_and(|o| bubble(o) && !offers(o)), under: under.is_some_and(bubble) && !offers(m) };
    Place { first: over.is_none(), last: under.is_none(), near }
}

/// The message that the row `ix` is, and its place.
pub(super) fn placed(rows: &[Row], messages: &[Message], ix: usize) -> Option<(Message, Place)> {
    let said = |ix: usize| match rows.get(ix) {
        Some(Row::Said { ix, gap }) => Some((messages.get(*ix)?, *gap)),
        _ => None,
    };
    let (m, gap) = said(ix)?;
    let over = (gap == Gap::Near).then(|| said(ix.checked_sub(1)?)).flatten().map(|(m, _)| m);
    let under = said(ix + 1).filter(|(_, gap)| *gap == Gap::Near).map(|(m, _)| m);
    Some((m.clone(), place(over, m, under)))
}

/// How far the row `row` is under the one above.
pub(super) fn over(row: Row, ix: usize) -> f32 {
    match row {
        Row::Time { .. } => 26.,
        Row::Said { gap, .. } if ix > 0 => room(gap),
        _ => 14.,
    }
}

/// The user's answer to what `m` asks, as their own message.
pub(super) fn my_answer(m: &Message) -> Div {
    let said = m.answer.iter().flat_map(|a| a.answers.values()).next().cloned().unwrap_or_default();
    div().w_full().flex().justify_end().child(ours(Near { over: false, under: false }, said).bg(MINE).text_color(ON_MINE))
}

impl Desktop {
    pub(in crate::bots) fn group_row(&mut self, g: &Group, ix: usize, cx: &mut Context<Self>) -> AnyElement {
        let Some(talk) = self.bots.talks.get(&g.id) else { return Empty.into_any_element() };
        let rise = talk.rise(ix);
        let messages = self.agents.bots.chat(&g.id).map_or(&[][..], |c| &c.messages);
        let row = talk.rows.get(ix).copied();
        let body = match row {
            None => self.group_tail(g, cx).into_any_element(),
            Some(Row::Time { at, .. }) => time(at).into_any_element(),
            Some(Row::Answered(at)) => messages.get(at).map_or_else(div, my_answer).into_any_element(),
            Some(Row::Answers { .. }) => return Empty.into_any_element(),
            Some(Row::Said { .. }) => {
                let Some((m, place)) = placed(&talk.rows, messages, ix) else { return Empty.into_any_element() };
                let made = talk.made.get(&m.id).cloned().unwrap_or_default();
                self.group_said(g, &m, place, false, made, cx)
            }
        };
        let over = row.map_or(12., |row| over(row, ix));
        let lit = self.bots.talks.get(&g.id).is_some_and(|t| t.is_lit(ix));
        div()
            .w_full()
            .relative()
            .top(px(rise))
            .px(px(EDGE))
            .pt(px(if ix == 0 { 8. } else { over }))
            .children(lit.then(|| lit_row(over)))
            .child(div().w_full().max_w(px(WIDE)).mx_auto().child(body))
            .into_any_element()
    }

    /// The message `m` with the work of the threads `made` under it. `whole` shows what one bot asked others in full, not
    /// as the line that opens it.
    pub(super) fn group_said(&mut self, g: &Group, m: &Message, place: Place, whole: bool, made: Vec<String>, cx: &mut Context<Self>) -> AnyElement {
        if m.from == From::User {
            let said = self.said_by_user(&g.id, &g.id, m, place.near, cx);
            let unheard = (m.closed && m.to.is_empty())
                .then(|| div().mt(px(4.)).text_right().text_size(px(12.)).text_color(TEXT_3).child(i18n::t("Stopped before anyone answered")));
            return said.children(unheard).into_any_element();
        }
        if m.from == From::Automation {
            let name = div().min_w_0().truncate().child(m.title.clone());
            return act("bolt", TEXT_3).child(name).child(div().flex_none().text_color(TEXT_4).child(clock(m.at, &Local))).into_any_element();
        }
        let who = self.who(g, &m.author);
        let asks = m.ask.as_ref().filter(|_| m.kind == Says::Ask);
        let said = match m.kind {
            Says::Ended => return ended(&who.name, &m.error),
            Says::Moved => return act("arrow-right", TEXT_3).child(div().min_w_0().child(format!("{} · {}", who.name, m.text))).into_any_element(),
            Says::Ask if asks.is_none_or(|a| a.questions().is_empty() && m.closed) => return self.ask_card(&g.id, "", m, place.near, cx),
            Says::Ask => match asks.and_then(one_question) {
                Some(q) => self.group_question(g, m, &q, place.near, cx).into_any_element(),
                None => self.ask_card(&g.id, "", m, place.near, cx),
            },
            Says::Threads => self.threads_card(&g.id, m, place.near, cx),
            Says::Passed if !whole && m.to.is_empty() => match self.agents.bots.get(&m.author).cloned() {
                Some(bot) => self.relay(&g.id, &bot, m, true, cx),
                None => return Empty.into_any_element(),
            },
            Says::Passed if !whole => self.messaged(g, m, cx).into_any_element(),
            _ => self.said_by_bot(&g.id, &g.id, m, place.near, cx).into_any_element(),
        };
        let said = self.over_made(said, made, true, cx);
        let room = !m.reactions.is_empty() && !(place.first && passes(&who.name, &m.text));
        let said = div().w_full().when(room, |d| d.pt(px(ROOM))).child(said);
        spoken(who.looks, place.first.then_some(who.name), place.last, said).into_any_element()
    }

    /// "Messaged Patch and Tally", which opens to what they said.
    fn messaged(&self, g: &Group, m: &Message, cx: &mut Context<Self>) -> Div {
        let asked: Vec<_> = m.to.iter().map(|b| self.who(g, b)).collect();
        let looks: Vec<Looks> = asked.iter().map(|w| w.looks).collect();
        let names = joined(&asked.iter().map(|w| w.name.as_str()).collect::<Vec<_>>());
        let back = self.agents.bots.chat(&g.id).map_or(0, |c| c.answered(m));
        let going = (!m.closed && back < asked.len()).then(|| {
            let so_far = i18n::tf("{} of {} answered", &[&back.to_string(), &asked.len().to_string()]);
            div().flex_none().text_color(TEXT_3).child(so_far)
        });
        let side = Side::Exchange(m.id.clone());
        let open = self.bots.groups.side.as_ref() == Some(&side);
        let line = ui::control(div().id(SharedString::from(format!("messaged-{}", m.id))))
            .h(px(30.))
            .ml(px(2.))
            .pl(px(10.))
            .pr(px(9.))
            .min_w_0()
            .flex()
            .items_center()
            .gap(px(8.))
            .rounded(px(10.))
            .cursor_pointer()
            .text_size(px(13.))
            .text_color(TEXT_2)
            .when(open, |d| d.bg(FILL_2))
            .when(!open, |d| d.hover(|s| s.bg(FILL_1)))
            .child(stack(&looks, 18.))
            .child(div().min_w_0().truncate().child(i18n::tf("Messaged {}", &[&names])))
            .children(going)
            .child(icon("chevron-right", 12., TEXT_3))
            .on_click(cx.listener(move |this, _: &ClickEvent, _, cx| this.toggle_side(side.clone(), cx)));
        div().w_full().my(px(5.)).flex().child(line)
    }

    /// What a bot asks, over the answers to pick from.
    fn group_question(&self, g: &Group, m: &Message, q: &Question, near: Near, cx: &mut Context<Self>) -> Div {
        let thread = (!m.thread_id.is_empty()).then(|| self.thread_link(&m.thread_id, m, cx)).flatten();
        let bubble = words(theirs(near).max_w(px(WORDS))).text_color(TEXT).children(thread).child(q.question.clone());
        let unanswered = m.closed && m.answer.as_ref().is_none_or(|a| a.answers.is_empty());
        let under = if unanswered {
            Some(div().pl(px(14.)).text_size(px(12.)).text_color(TEXT_3).child(i18n::t("Not answered")))
        } else {
            m.ask.as_ref().filter(|_| offers(m) && !self.agents.observe_only()).map(|ask| self.pills(g, ask, q, cx))
        };
        div().w_full().flex().flex_col().gap(px(8.)).child(div().flex().child(bubble)).children(under)
    }

    fn pills(&self, g: &Group, ask: &Permission, q: &Question, cx: &mut Context<Self>) -> Div {
        let pills: Vec<_> = q
            .options
            .iter()
            .enumerate()
            .map(|(i, o)| {
                let (chat, ask, label, hint) = (g.id.clone(), ask.clone(), o.label.clone(), o.description.clone());
                ui::control(div().id(SharedString::from(format!("pick-{}-{i}", ask.request_id))))
                    .min_h(px(34.))
                    .max_w_full()
                    .px(px(15.))
                    .py(px(6.))
                    .flex()
                    .items_center()
                    .rounded(px(17.))
                    .cursor_pointer()
                    .text_size(px(14.))
                    .font_weight(FontWeight::MEDIUM)
                    .map(|d| match i {
                        0 => d.bg(MINE).text_color(ON_MINE).hover(|s| s.opacity(0.85)),
                        _ => d.border_1().border_color(SEPARATOR_STRONG).text_color(TEXT).hover(|s| s.bg(FILL_1)),
                    })
                    .active(|s| s.opacity(0.7))
                    .when(!hint.is_empty(), |d| d.tooltip(move |window, cx| Tooltip::new(hint.clone()).build(window, cx)))
                    .child(div().min_w_0().child(o.label.clone()))
                    .on_click(cx.listener(move |this, _: &ClickEvent, _, cx| this.pick_answer(&chat, &ask, &label, cx)))
            })
            .collect();
        div().flex().flex_wrap().gap(px(6.)).children(pills)
    }
}

/// `said` by a bot with the `looks`, under its name and, when it is `faced`, beside its face.
pub(in crate::bots) fn spoken(looks: Looks, name: Option<String>, faced: bool, said: impl IntoElement) -> Div {
    let name = name
        .map(|name| div().pl(px(14.)).mb(px(1.)).text_size(px(12.)).line_height(px(16.)).font_weight(FontWeight::MEDIUM).text_color(looks.ink()).child(name));
    div()
        .w_full()
        .flex()
        .items_end()
        .gap(px(8.))
        .child(div().w(px(FACE)).flex_none().mb(px(FACE_UP)).children(faced.then(|| face(looks, FACE))))
        .child(div().flex_1().min_w_0().flex().flex_col().children(name).child(said))
}

/// Whether the bubble with `text` reaches past the `name` over it, so that emoji on its corner stand beside that.
fn passes(name: &str, text: &str) -> bool {
    text.lines().any(|l| l.chars().count() > name.chars().count() + 2)
}

/// "Patch stopped", with why.
fn ended(name: &str, error: &str) -> AnyElement {
    let (glyph, ink, said) = match error {
        "" => ("status-stopped", TEXT_3, i18n::tf("{} stopped", &[name])),
        error => ("circle-x", FAILED_TEXT, i18n::tf("{} stopped by an error: {}", &[name, error])),
    };
    act(glyph, ink).child(div().min_w_0().child(said)).into_any_element()
}

#[cfg(test)]
mod tests {
    use super::{Place, passes, placed};
    use crate::bots::chat::bubble::Near;
    use agents::bot_chat::{Message, Row, Says};
    use agents::groups::rows;
    use agents::{Detail, Permission};
    use serde_json::json;

    fn said(id: &str, author: &str) -> Message {
        Message { id: id.into(), author: author.into(), text: "hi".into(), ..Message::default() }
    }

    fn asks(author: &str) -> Message {
        let input = json!({ "questions": [{ "question": "Which?", "options": [{ "label": "A" }, { "label": "B" }] }] });
        let ask = Permission { tool_name: "AskUserQuestion".into(), detail: Detail { input, ..Detail::default() }, ..Permission::default() };
        Message { kind: Says::Ask, ask: Some(ask), ..said("q", author) }
    }

    fn places(messages: &[Message]) -> Vec<Place> {
        let rows: Vec<Row> = rows(messages);
        (0..rows.len()).filter_map(|ix| placed(&rows, messages, ix)).map(|(_, place)| place).collect()
    }

    fn place(first: bool, last: bool, over: bool, under: bool) -> Place {
        Place { first, last, near: Near { over, under } }
    }

    #[test]
    fn a_run_has_its_name_over_the_first_bubble_and_its_face_beside_the_last() {
        let got = places(&[said("1", "a"), said("2", "a"), said("3", "a"), said("4", "b")]);
        assert_eq!(got, [place(true, false, false, true), place(false, false, true, true), place(false, true, true, false), place(true, true, false, false)]);
    }

    #[test]
    fn a_line_to_other_bots_parts_the_bubbles_over_and_under_it() {
        let line = Message { kind: Says::Passed, to: vec!["b".into()], ..said("2", "a") };
        let got = places(&[said("1", "a"), line, said("3", "a")]);
        assert_eq!((got[0], got[2]), (place(true, false, false, false), place(false, true, false, false)));
    }

    #[test]
    fn answers_to_pick_from_part_a_question_from_what_follows_it() {
        assert_eq!(
            places(&[said("1", "a"), asks("a"), said("3", "a")]),
            [place(true, false, false, true), place(false, false, true, false), place(false, true, false, false)]
        );
    }

    #[test]
    fn emoji_stand_beside_a_name_only_on_a_bubble_wider_than_it() {
        assert!(passes("Scout", "Both are fixed.") && passes("Scout", "Yes\nboth are fixed"));
        assert!(!passes("Engineer-manager", "Done."));
    }
}
