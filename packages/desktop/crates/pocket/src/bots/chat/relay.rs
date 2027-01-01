//! What the main chat and the threads, or two bots, say to each other: a line between the bubbles that opens to the message.

use super::Desktop;
use super::bubble::{Near, SHARE, act, theirs, words};
use super::look::{sized, wide};
use crate::automations::logic::clock;
use crate::bots::face::{Looks, face};
use crate::bots::group::feed::spoken;
use agents::bot_chat::{From, Message, Says};
use agents::bots::Bot;
use gpui_kit::prelude::FluentBuilder as _;
use gpui_kit::*;
use theme::*;

/// What the name in a line opens.
#[derive(Clone)]
enum To {
    Thread(String),
    Bot(String),
    /// It was deleted.
    Gone,
}

/// A line over what it opens to.
struct Line {
    /// Names it among all the bots' folds.
    key: String,
    label: String,
    /// Beside the name.
    lead: AnyElement,
    names: Option<(To, String)>,
    at: i64,
    opens: bool,
}

impl Desktop {
    /// Message `m` of `chat` that passed between a thread and the main chat, or another thread. `inside` is one in the run
    /// of the group's bot that said it.
    pub(in crate::bots) fn relay(&mut self, chat: &str, bot: &Bot, m: &Message, inside: bool, cx: &mut Context<Self>) -> AnyElement {
        if !m.peer_id.is_empty() {
            return self.teammate(chat, bot, m, cx);
        }
        let id = if m.thread_id.is_empty() || m.from == From::Thread { m.thread_ids.first() } else { Some(&m.thread_id) };
        let thread = id.and_then(|id| self.named_thread(id)).map(|t| (To::Thread(t.thread.id.clone()), t.title()));
        let gone = thread.is_none();
        let looks = Looks::of(bot);
        let (label, names) = match (m.kind, m.from) {
            (Says::Passed, _) => (if gone { "Passed to a deleted thread" } else { "Passed to" }, thread),
            (_, From::Main) => ("Message from", Some((To::Bot(bot.id.clone()), bot.name.clone()))),
            (_, From::Thread) => (if gone { "Message from another thread" } else { "Message from" }, thread),
            _ => (if gone { "Update from a deleted thread" } else { "Update from" }, thread),
        };
        let lead = match names {
            Some((To::Bot(_), _)) => face(looks, 16.).into_any_element(),
            _ => icon("conversation", 14., TEXT_3).into_any_element(),
        };
        let by = match &names {
            Some((_, name)) if m.kind != Says::Passed => name.clone(),
            _ => bot.name.clone(),
        };
        let line = Line { key: format!("{chat}-{}", m.id), label: i18n::t(label).into(), lead, names, at: m.at, opens: !m.text.is_empty() };
        let body = (line.opens && self.unfolded(&line.key)).then(|| {
            let bubble = self.relayed_bubble(chat, m, cx);
            if inside { bubble } else { spoken(looks, Some(by), true, bubble) }
        });
        self.line(line, body, inside, cx)
    }

    /// Message `m` of `chat` that passed between its `bot` and another one.
    fn teammate(&mut self, chat: &str, bot: &Bot, m: &Message, cx: &mut Context<Self>) -> AnyElement {
        let label = match (m.kind, m.from) {
            (Says::Passed, _) => "Messaged",
            (Says::Made, _) => "Made the bot",
            (Says::Changed, _) => "Changed the bot",
            (Says::Answer, _) => "Update from",
            (Says::Waits, _) => "A question for you from",
            (Says::Ended, _) => "No answer from",
            _ => "Message from",
        };
        let peer = self.agents.bots.get(&m.peer_id).map(|b| (To::Bot(b.id.clone()), b.name.clone(), Looks::of(b)));
        let lead = peer.as_ref().map_or_else(|| icon("bot", 14., TEXT_3).into_any_element(), |(.., looks)| face(*looks, 16.).into_any_element());
        let (to, name, looks) = peer.unwrap_or_else(|| (To::Gone, m.title.clone(), Looks::named("", "")));
        let (by, looks) = if matches!(m.kind, Says::Passed | Says::Made | Says::Changed) { (bot.name.clone(), Looks::of(bot)) } else { (name.clone(), looks) };
        let opens = !m.text.is_empty() || !m.error.is_empty();
        let line = Line { key: format!("{chat}-{}", m.id), label: i18n::t(label).into(), lead, names: Some((to, name)), at: m.at, opens };
        let body = (opens && self.unfolded(&line.key)).then(|| match m.error.is_empty() {
            true => spoken(looks, Some(by), true, self.relayed_bubble(chat, m, cx)),
            false => div().w_full().text_center().text_size(px(12.5)).text_color(TEXT_2).child(m.error.clone()),
        });
        self.line(line, body, false, cx)
    }

    /// Says under the bot's message `m` which teammate it went to.
    pub(super) fn sent_to(&self, m: &Message, cx: &mut Context<Self>) -> Div {
        let peer = self.agents.bots.get(&m.peer_id).map(|b| (b.id.clone(), b.name.clone()));
        let label = i18n::tf("Sent to {}", &[peer.as_ref().map_or(&m.title, |(_, name)| name)]);
        let text = div().id(SharedString::from(format!("told-{}", m.id))).child(label);
        act("arrow-up", TEXT_3).child(match peer {
            Some((id, _)) => text
                .cursor_pointer()
                .hover(|s| s.text_color(TEXT))
                .on_click(cx.listener(move |this, _: &ClickEvent, window, cx| this.open_bot(&id, window, cx))),
            None => text,
        })
    }

    /// Answers that came one after the other, as one line that opens to a line each.
    pub(super) fn answers(&mut self, chat: &str, bot: &Bot, answers: &[Message], cx: &mut Context<Self>) -> AnyElement {
        let [first, .., last] = answers else { return Empty.into_any_element() };
        let line = Line {
            key: format!("answers-{}", first.id),
            label: i18n::tf("{} updates from threads", &[&answers.len().to_string()]),
            lead: icon("conversation", 14., TEXT_3).into_any_element(),
            names: None,
            at: last.at,
            opens: true,
        };
        let body = self.unfolded(&line.key).then(|| {
            let lines: Vec<AnyElement> = answers.iter().map(|m| self.relay(chat, bot, m, false, cx)).collect();
            div().w_full().flex().flex_col().gap(px(3.)).children(lines)
        });
        self.line(line, body, false, cx)
    }

    /// The text of `m` as the card of a thread shows it.
    pub(super) fn relayed_text(&mut self, chat: &str, m: &Message, cx: &mut Context<Self>) -> impl IntoElement + use<> {
        self.message_text(chat, m, cx).text_size(px(13.5)).line_height(px(20.)).text_color(TEXT_2)
    }

    fn relayed_bubble(&mut self, chat: &str, m: &Message, cx: &mut Context<Self>) -> Div {
        let fills = wide(&m.text);
        let bubble = words(sized(theirs(Near { over: false, under: false }), &m.text)).text_color(TEXT).child(self.message_text(chat, m, cx));
        let held = div().flex().min_w_0().max_w(relative(SHARE)).when(fills, |d| d.flex_1()).child(bubble);
        div().w_full().flex().child(held)
    }

    fn line(&self, l: Line, body: Option<Div>, inside: bool, cx: &mut Context<Self>) -> AnyElement {
        let (key, open) = (l.key.clone(), body.is_some());
        let title = l.names.map(|(to, title)| {
            let title =
                div().id(SharedString::from(format!("relay-to-{key}"))).min_w_0().truncate().font_weight(FontWeight::MEDIUM).text_color(TEXT).child(title);
            if matches!(to, To::Gone) {
                return title;
            }
            title.cursor_pointer().hover(|s| s.underline()).on_click(cx.listener(move |this, _: &ClickEvent, window, cx| {
                cx.stop_propagation();
                match &to {
                    To::Thread(id) => this.open_thread(id, window, cx),
                    To::Bot(id) => this.open_bot(id, window, cx),
                    To::Gone => {}
                }
            }))
        });
        let chevron = if open { "chevron-up" } else { "chevron-down" };
        let head = div()
            .id(SharedString::from(format!("relay-{key}")))
            .group("relay")
            .min_w_0()
            .max_w_full()
            .h(px(32.))
            .flex()
            .items_center()
            .gap(px(6.))
            .text_size(px(13.))
            .text_color(TEXT_3)
            .child(div().flex_none().child(l.label))
            .children(title.is_some().then(|| div().flex_none().child(l.lead)))
            .children(title)
            .child(div().flex_none().child(clock(l.at, &chrono::Local)))
            .when(l.opens, |d| {
                let button = div().id(SharedString::from(format!("relay-open-{key}"))).size(px(24.)).flex_none().flex().items_center().justify_center();
                let button = button.rounded(px(8.)).bg(FILL_1).group_hover("relay", |s| s.bg(FILL_2)).child(icon(chevron, 13., TEXT_2));
                d.cursor_pointer().child(button).on_click(cx.listener(move |this, _: &ClickEvent, _, cx| this.toggle_fold(&key, cx)))
            });
        let body = body.map(|b| b.mt(px(4.)).mb(px(8.)));
        div().w_full().min_w_0().flex().flex_col().when(!inside, |d| d.items_center()).child(head).children(body).into_any_element()
    }
}
