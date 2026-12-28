//! What the main chat and the threads, or two bots, say to each other: a line between the bubbles that opens to the message.

use super::Desktop;
use super::bubble::act;
use crate::automations::logic::clock;
use crate::bots::face::{Looks, face};
use agents::bot_chat::{From, Message, Says};
use agents::bots::Bot;
use gpui_kit::prelude::FluentBuilder as _;
use gpui_kit::*;
use theme::*;

/// The widest an opened message gets.
const OPEN: f32 = 600.;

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
    lead: AnyElement,
    label: String,
    names: Option<(To, String)>,
    at: Option<i64>,
    opens: bool,
}

impl Desktop {
    /// Message `m` of `chat` that passed between a thread and the main chat, or another thread. `inside` is one in an
    /// opened line; `first` is the chat's first held message.
    pub(in crate::bots) fn relay(&mut self, chat: &str, bot: &Bot, m: &Message, first: bool, inside: bool, cx: &mut Context<Self>) -> AnyElement {
        if !m.peer_id.is_empty() {
            return self.teammate(chat, m, cx);
        }
        let id = if m.thread_id.is_empty() || m.from == From::Thread { m.thread_ids.first() } else { Some(&m.thread_id) };
        let thread = id.and_then(|id| self.named_thread(id)).map(|t| (To::Thread(t.thread.id.clone()), t.title()));
        let gone = thread.is_none();
        let glyph = |name: &str| icon(name, 14., TEXT_3).into_any_element();
        let (lead, label, thread, at) = match (m.kind, m.from) {
            (Says::Passed, _) => {
                (glyph("corner-down-right"), i18n::t(if gone { "Passed to a deleted thread" } else { "Passed to" }).into(), thread, Some(m.at))
            }
            (_, From::Main) => (face(Looks::of(bot), 16.).into_any_element(), i18n::tf(if first { "{} asked" } else { "{} added" }, &[&bot.name]), None, None),
            (_, From::Thread) => (glyph("conversation"), i18n::t(if gone { "From another thread" } else { "From" }).into(), thread, None),
            _ => (glyph("reply"), i18n::t(if gone { "Answer from a deleted thread" } else { "Answer from" }).into(), thread, Some(m.at)),
        };
        let line = Line { key: format!("{chat}-{}", m.id), lead, label, names: thread, at, opens: !m.text.is_empty() };
        let body = (line.opens && self.unfolded(&line.key)).then(|| self.relayed_text(chat, m, cx).into_any_element());
        self.line(line, body, inside, cx)
    }

    /// Message `m` of `chat` that passed between its bot and another one.
    fn teammate(&mut self, chat: &str, m: &Message, cx: &mut Context<Self>) -> AnyElement {
        let label = match (m.kind, m.from) {
            (Says::Passed, _) => "Asked",
            (Says::Answer, _) => "Answer from",
            (Says::Waits, _) => "A question for you from",
            (Says::Ended, _) => "No answer from",
            _ => "Asked by",
        };
        let peer = self.agents.bots.get(&m.peer_id);
        let lead = peer.map_or_else(|| icon("bot", 14., TEXT_3).into_any_element(), |b| face(Looks::of(b), 16.).into_any_element());
        let names = peer.map_or((To::Gone, m.title.clone()), |b| (To::Bot(b.id.clone()), b.name.clone()));
        let opens = !m.text.is_empty() || !m.error.is_empty();
        let line = Line { key: format!("{chat}-{}", m.id), lead, label: i18n::t(label).into(), names: Some(names), at: Some(m.at), opens };
        let body = (opens && self.unfolded(&line.key)).then(|| match m.error.is_empty() {
            true => self.relayed_text(chat, m, cx).into_any_element(),
            false => div().text_size(px(13.5)).line_height(px(20.)).text_color(TEXT_2).child(m.error.clone()).into_any_element(),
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
            lead: icon("reply", 14., TEXT_3).into_any_element(),
            label: i18n::tf("{} answers from threads", &[&answers.len().to_string()]),
            names: None,
            at: Some(last.at),
            opens: true,
        };
        let body = self.unfolded(&line.key).then(|| {
            let lines: Vec<AnyElement> = answers.iter().map(|m| self.relay(chat, bot, m, false, true, cx)).collect();
            div().mx(px(-10.)).my(px(-4.)).flex().flex_col().children(lines).into_any_element()
        });
        self.line(line, body, false, cx)
    }

    /// The text of `m` as an opened line shows it.
    pub(super) fn relayed_text(&mut self, chat: &str, m: &Message, cx: &mut Context<Self>) -> impl IntoElement + use<> {
        self.message_text(chat, m, cx).text_size(px(13.5)).line_height(px(20.)).text_color(TEXT_2)
    }

    fn line(&self, l: Line, body: Option<AnyElement>, inside: bool, cx: &mut Context<Self>) -> AnyElement {
        let (key, open) = (l.key.clone(), body.is_some());
        let title = l.names.map(|(to, title)| {
            let title =
                div().id(SharedString::from(format!("relay-to-{key}"))).min_w_0().truncate().font_weight(FontWeight::MEDIUM).text_color(TEXT_2).child(title);
            if matches!(to, To::Gone) {
                return title;
            }
            title.cursor_pointer().hover(|s| s.text_color(TEXT).underline()).on_click(cx.listener(move |this, _: &ClickEvent, window, cx| {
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
            .min_w_0()
            .max_w_full()
            .h(px(32.))
            .px(px(10.))
            .flex()
            .items_center()
            .gap(px(7.))
            .rounded(px(10.))
            .text_size(px(12.5))
            .text_color(TEXT_3)
            .child(div().flex_none().child(l.lead))
            .child(div().flex_none().child(l.label))
            .children(title)
            .when(inside, |d| d.child(div().flex_1()))
            .children(l.at.map(|at| div().flex_none().text_size(px(12.)).text_color(TEXT_4).child(clock(at, &chrono::Local))))
            .when(l.opens, |d| {
                d.cursor_pointer()
                    .hover(|s| s.bg(FILL_1))
                    .child(div().id(SharedString::from(format!("relay-open-{key}"))).flex_none().child(icon(chevron, 13., TEXT_4)))
                    .on_click(cx.listener(move |this, _: &ClickEvent, _, cx| this.toggle_fold(&key, cx)))
            });
        if inside {
            let body = body.map(|b| div().pl(px(31.)).pr(px(10.)).pb(px(8.)).child(b));
            return div().w_full().min_w_0().flex().flex_col().child(head).children(body).into_any_element();
        }
        let body = body.map(|b| div().w_full().max_w(px(OPEN)).min_w_0().mt(px(4.)).px(px(16.)).py(px(10.)).rounded(px(14.)).bg(FILL_1).child(b));
        div().w_full().flex().flex_col().items_center().child(head).children(body).into_any_element()
    }
}
