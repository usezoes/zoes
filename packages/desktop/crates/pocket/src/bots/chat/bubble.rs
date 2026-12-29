use super::Desktop;
use super::bar::pin_mark;
use super::links::Links;
use super::look::{self, draws_diagram, has_code, look, sized, wide};
use super::typed::typed;
use crate::automations::logic::stamp;
use crate::bots::fold::Fold;
use crate::bots::logic::Tab;
use crate::chat::markdown::Open;
use crate::chat::tool_row::{self, Arg};
use crate::status::Status;
use crate::util::now_ms;
use agents::bot_chat::{From, Message, Said, Says};
use agents::bots::{Bot, Verb};
use agents::groups::GroupVerb;
use chat::Block;
use gpui_kit::base::text::TextView;
use gpui_kit::prelude::FluentBuilder as _;
use gpui_kit::*;
use std::sync::Arc;
use theme::*;

const RADIUS: f32 = 19.;
/// The corner next to a bubble of the same side.
const NEAR_RADIUS: f32 = 7.;
pub(super) const LINE: f32 = 21.;
/// How much of the chat's width a bubble takes at most.
pub(super) const SHARE: f32 = 0.8;

/// How tall a sent image is drawn.
const IMAGE: f32 = 168.;

/// When what follows was said.
pub(in crate::bots) fn time(at: i64) -> Div {
    div().w_full().text_center().text_size(px(12.)).font_weight(FontWeight::MEDIUM).text_color(TEXT_4).child(stamp(at, now_ms(), &chrono::Local))
}

/// A line between the bubbles: something that happened, not said.
pub(in crate::bots) fn act(glyph: &str, ink: Token) -> Div {
    div().w_full().flex().items_center().justify_center().gap(px(6.)).text_size(px(12.5)).text_color(TEXT_3).child(icon(glyph, 14., ink))
}

/// Whether the bubbles right over and under one are of its side, so that it closes up with them.
#[derive(Clone, Copy, Debug, PartialEq)]
pub(in crate::bots) struct Near {
    pub(in crate::bots) over: bool,
    pub(in crate::bots) under: bool,
}

/// The bot's side of the chat: a bubble or a card.
pub(in crate::bots) fn theirs(near: Near) -> Div {
    let close = px(NEAR_RADIUS);
    div().min_w_0().rounded(px(RADIUS)).when(near.over, |d| d.rounded_tl(close)).when(near.under, |d| d.rounded_bl(close)).bg(THEIRS)
}

pub(in crate::bots) fn words(d: Div) -> Div {
    d.px(px(15.)).py(px(9.)).text_size(px(14.)).line_height(px(LINE))
}

/// `text` in a bubble on the side of whoever writes to the bot.
pub(in crate::bots) fn ours(near: Near, text: impl IntoElement) -> Div {
    let close = px(NEAR_RADIUS);
    let bubble = div().max_w(px(look::WORDS)).min_w_0().rounded(px(RADIUS));
    words(bubble.when(near.over, |d| d.rounded_tr(close)).when(near.under, |d| d.rounded_br(close))).child(text)
}

impl Desktop {
    /// The message `m` of `chat`; `first` is the chat's first held one.
    #[expect(clippy::too_many_arguments, reason = "a row's own facts, which nothing else holds together")]
    pub(super) fn talk_message(&mut self, chat: &str, bot: &Bot, thread: &str, m: &Message, near: Near, first: bool, cx: &mut Context<Self>) -> AnyElement {
        match (m.kind, m.from) {
            _ if m.relayed(thread.is_empty()) => self.relay(chat, bot, m, first, false, cx),
            (Says::Threads, _) => self.threads_card(chat, m, near, cx),
            (Says::Ask, _) => self.ask_card(chat, thread, m, near, cx),
            (Says::Ended, _) => self.ended(thread, m, near, cx),
            (_, From::User) => self.said_by_user(chat, &bot.id, m, near, cx).into_any_element(),
            (_, From::Automation) => act("bolt", TEXT_3).child(div().min_w_0().truncate().child(m.title.clone())).into_any_element(),
            _ => self.said_by_bot(chat, &bot.id, &bot.provider, thread, m, near, cx).into_any_element(),
        }
    }

    /// What the user said in `chat`, which is of the bot or group `of`.
    pub(in crate::bots) fn said_by_user(&self, chat: &str, of: &str, m: &Message, near: Near, cx: &mut Context<Self>) -> Div {
        let fold = Fold { id: format!("said-{}", m.id), text: &m.text, cols: 72, line: LINE, ink: ON_MINE };
        let said = self.folded(fold, typed(&format!("typed-{}", m.id), &m.text, &self.group_names(chat)), cx);
        let group = SharedString::from(format!("mine-{}", m.id));
        let bar = self.bar(chat, of, m, group.clone(), self.is_reacting(of, m), None, cx);
        let quote = m.reply.as_ref().map(|q| self.quote_block(chat, m, q, m.text.is_empty(), cx));
        let worded = !m.text.is_empty() || quote.is_some();
        let bubble = worded.then(|| {
            let said = div().children(quote).children((!m.text.is_empty()).then_some(said));
            let over = near.over || !m.images.is_empty();
            div().relative().min_w_0().child(ours(Near { over, ..near }, said).bg(MINE).text_color(ON_MINE)).children(pin_mark(m, true))
        });
        let images = (!m.images.is_empty()).then(|| {
            let images = div().relative().flex().flex_wrap().justify_end().gap(px(4.)).children(self.sent_images(m, cx));
            images.children(pin_mark(m, true).filter(|_| !worded))
        });
        let held = div().relative().min_w_0().flex().flex_col().items_end().gap(px(3.)).children(images).children(bubble).child(bar);
        let line = div().group(group).w_full().pl(relative(1. - SHARE)).flex().justify_end().child(held);
        let text = div().w_full().child(line).children(self.reacted(of, m, cx).map(|r| r.justify_end()));
        if m.queued {
            let waits = queued_until(self.chat_session(chat).and_then(Status::of));
            return text.child(div().mt(px(4.)).text_right().text_size(px(12.)).text_color(TEXT_3).child(i18n::t(waits)));
        }
        if !m.unsent {
            return text;
        }
        let (chat, id, said) = (chat.to_string(), m.id.clone(), Said::of(m));
        let again = ui::link(SharedString::from(format!("again-{}", m.id)), i18n::t("Try again")).on_click(cx.listener(move |this, _: &ClickEvent, _, cx| {
            this.say(&chat, id.clone(), said.clone(), cx);
        }));
        let why = div().min_w_0().truncate().child(i18n::tf("Not sent: {}", &[&m.error]));
        text.child(div().mt(px(4.)).flex().items_center().justify_end().gap(px(8.)).text_size(px(12.)).text_color(FAILED_TEXT).child(why).child(again))
    }

    fn sent_images(&self, m: &Message, cx: &App) -> Vec<Stateful<Div>> {
        let draw = |(i, key): (usize, &String)| {
            let image = img(self.bots.pictures.read(cx).source(key))
                .h(px(IMAGE))
                .min_w(px(IMAGE / 2.))
                .max_w(px(IMAGE * 2.))
                .rounded(px(16.))
                .bg(FILL_2)
                .border(px(0.5))
                .border_color(SEPARATOR_STRONG);
            self.picture(&format!("sent-{}", m.id), &m.images, i, image.object_fit(ObjectFit::Cover), cx)
        };
        m.images.iter().enumerate().map(draw).collect()
    }

    /// What a bot run by `provider` said in `chat`, which is of the bot or group `of`.
    #[expect(clippy::too_many_arguments, reason = "a row's own facts, which nothing else holds together")]
    pub(in crate::bots) fn said_by_bot(&mut self, chat: &str, of: &str, provider: &str, thread: &str, m: &Message, near: Near, cx: &mut Context<Self>) -> Div {
        let text = self.message_text(chat, m, cx);
        let bubble = words(sized(theirs(near), &m.text)).text_color(TEXT).child(text);
        let group = SharedString::from(format!("said-{}", m.id));
        let open = self.bots.talks.get(chat).is_some_and(|t| t.steps.contains(&m.id));
        let steps = (m.steps > 0).then(|| self.steps_button(chat, of, m, cx));
        let bar = self.bar(chat, of, m, group.clone(), open || self.is_reacting(of, m), steps, cx);
        let fills = wide(&m.text);
        let held = div().relative().flex().min_w_0().max_w(relative(SHARE)).when(fills, |d| d.flex_1()).child(bubble).children(pin_mark(m, false)).child(bar);
        let line = div().w_full().when(fills, |d| d.max_w(px(look::WIDE / SHARE))).flex().child(held);
        let told = (m.told && !thread.is_empty()).then(|| {
            div().mt(px(8.)).child(
                act("arrow-up", TEXT_3).child(
                    div()
                        .id(SharedString::from(format!("told-{}", m.id)))
                        .cursor_pointer()
                        .hover(|s| s.text_color(TEXT))
                        .child(i18n::t("Sent to the main chat"))
                        .on_click(cx.listener(|this, _: &ClickEvent, window, cx| this.open_bot_tab(Tab::Chat, window, cx))),
                ),
            )
        });
        let sent = (m.told && !m.peer_id.is_empty() && m.author.is_empty()).then(|| div().mt(px(8.)).child(self.sent_to(m, cx)));
        let reacted = self.reacted(of, m, cx);
        div().group(group).w_full().child(line).children(reacted).children(open.then(|| self.steps(provider, m))).children(told).children(sent)
    }

    /// `m`'s markdown, kept parsed while it is scrolled off.
    pub(super) fn message_text(&mut self, chat: &str, m: &Message, cx: &mut Context<Self>) -> TextView {
        let (agent, cwd) = self.message_session(chat, m).map(|a| (a.id.clone(), a.cwd.clone())).unwrap_or_default();
        let this = cx.weak_entity();
        let open: Open = Arc::new(move |link, _, window, cx| {
            this.update(cx, |this, cx| this.chat_open(&agent, link, &cwd, window, cx)).ok();
        });
        let links = Links::new(&m.text, &self.prs, open.clone());
        let Some(talk) = self.bots.talks.get_mut(chat) else {
            return look(TextView::markdown(SharedString::from(m.id.clone()), m.text.clone()), links, open, None, None);
        };
        let diagrams = draws_diagram(&m.text).then(|| talk.diagrams_of(chat, &m.id, cx));
        let colours = has_code(&m.text).then(|| talk.colours_of(chat, m, cx)).flatten();
        talk.docs.get(&m.id, &m.text, false, cx, |doc| look(TextView::new(doc), links, open, colours, diagrams)).1
    }

    /// The thread `id`'s name over what came from it in the main chat, which it opens.
    pub(in crate::bots) fn thread_link(&self, id: &str, m: &Message, cx: &mut Context<Self>) -> Option<Stateful<Div>> {
        let title = self.named_thread(id)?.title();
        let id = id.to_string();
        Some(
            div()
                .id(SharedString::from(format!("from-{}", m.id)))
                .mb(px(2.))
                .flex()
                .items_center()
                .gap(px(5.))
                .cursor_pointer()
                .text_size(px(12.))
                .line_height(px(17.))
                .text_color(TEXT_3)
                .hover(|s| s.text_color(TEXT))
                .child(icon("conversation", 12., TEXT_3))
                .child(div().min_w_0().truncate().child(title))
                .on_click(cx.listener(move |this, _: &ClickEvent, window, cx| this.open_thread(&id, window, cx))),
        )
    }

    fn steps_button(&self, chat: &str, of: &str, m: &Message, cx: &mut Context<Self>) -> Stateful<Div> {
        let (chat, of, id) = (chat.to_string(), of.to_string(), m.id.clone());
        let label = if m.steps == 1 { i18n::t("1 step").to_string() } else { i18n::tf("{} steps", &[&m.steps.to_string()]) };
        ui::chip(SharedString::from(format!("steps-{}", m.id)), false).h(px(24.)).text_color(TEXT_3).child(label).on_click(cx.listener(
            move |this, _: &ClickEvent, _, cx| {
                let Some(talk) = this.bots.talks.get_mut(&chat) else { return };
                if !talk.steps.remove(&id) {
                    talk.steps.insert(id.clone());
                    if this.agents.bots.steps(&id).is_none() {
                        if this.agents.bots.group(&of).is_some() {
                            this.ask_group(&of, GroupVerb::Steps { message_id: id.clone() }, cx);
                        } else {
                            this.ask_bot(&of, Verb::Steps { message_id: id.clone() }, cx);
                        }
                    }
                }
                cx.notify();
            },
        ))
    }

    /// What the agent did before it said `m`, a line each.
    fn steps(&self, provider: &str, m: &Message) -> Div {
        let list = div().mt(px(6.)).mb(px(2.)).ml(px(14.)).flex().flex_col().gap(px(5.)).text_size(px(12.5)).text_color(TEXT_3);
        let Some(items) = self.agents.bots.steps(&m.id) else { return list.child(i18n::t("Reading…")) };
        let done = chat::for_provider(provider).transcript(items);
        let lines = done.turns.iter().flat_map(|t| &t.blocks).filter_map(|b| match b {
            Block::Tool(call) => {
                let (verb, arg) = tool_row::line(call);
                let glyph = if call.status == chat::ToolStatus::Failed { icon("x", 12., FAILED_TEXT) } else { icon("check", 12., TEXT_4) };
                let arg = match arg {
                    Arg::File(path) => path.rsplit('/').next().unwrap_or(&path).to_string(),
                    Arg::Text(arg) | Arg::Raw(arg) => arg,
                };
                let text = format!("{verb} {arg}");
                Some(div().flex().items_center().gap(px(8.)).child(glyph).child(div().min_w_0().truncate().child(text.trim().to_string())))
            }
            _ => None,
        });
        list.children(lines)
    }
}

/// What a message in the queue waits for. A stop leaves it there until the user writes again.
fn queued_until(status: Option<Status>) -> &'static str {
    match status {
        Some(Status::Working | Status::NeedsYou) => "Waits until it is done",
        _ => "Waits for your next message",
    }
}

#[cfg(test)]
mod tests {
    use super::{Status, queued_until};

    #[test]
    fn a_queued_message_waits_for_the_turns_end_and_after_a_stop_for_the_users_next() {
        for busy in [Status::Working, Status::NeedsYou] {
            assert_eq!(queued_until(Some(busy)), "Waits until it is done");
        }
        for over in [Some(Status::Done), None] {
            assert_eq!(queued_until(over), "Waits for your next message");
        }
    }
}
