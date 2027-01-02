use super::Desktop;
use super::bar::pin_mark;
use super::links::{Links, Turn};
use super::look::{self, draws_diagram, has_code, look, sized, wide};
use super::notch::{ROOM, notched, popped};
use super::typed::typed;
use crate::automations::logic::stamp;
use crate::bots::face::{Bubble, Looks};
use crate::bots::fold::Fold;
use crate::chat::markdown::{Open, Press, Target, target};
use crate::status::Status;
use crate::util::now_ms;
use agents::bot_chat::{From, Message, Said, Says};
use agents::bots::Bot;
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
    /// The message `m` of `chat`.
    pub(super) fn talk_message(&mut self, chat: &str, bot: &Bot, thread: &str, m: &Message, near: Near, cx: &mut Context<Self>) -> AnyElement {
        match (m.kind, m.from) {
            _ if m.relayed(thread.is_empty()) => self.relay(chat, bot, m, false, cx),
            (Says::Threads, _) => self.threads_card(chat, m, near, cx),
            (Says::Ask, _) => self.ask_card(chat, thread, m, near, cx),
            (Says::Ended, _) => self.ended(thread, m, near, cx),
            (Says::Moved, _) => act("arrow-right", TEXT_3).child(div().min_w_0().child(m.text.clone())).into_any_element(),
            (_, From::User) => self.said_by_user(chat, &bot.id, m, near, cx).into_any_element(),
            (_, From::Automation) => act("bolt", TEXT_3).child(div().min_w_0().truncate().child(m.title.clone())).into_any_element(),
            _ => self.said_by_bot(chat, &bot.id, m, near, cx).when(!m.reactions.is_empty(), |d| d.pt(px(ROOM))).into_any_element(),
        }
    }

    /// What the user said in `chat`, which is of the bot or group `of`.
    pub(in crate::bots) fn said_by_user(&self, chat: &str, of: &str, m: &Message, near: Near, cx: &mut Context<Self>) -> Div {
        let bubble = self.agents.bots.get(of).map(|b| Looks::of(b).bubble()).unwrap_or_default();
        let Bubble { fill, on } = bubble;
        let fold = Fold { id: format!("said-{}", m.id), text: &m.text, cols: 72, line: LINE, ink: on };
        let said = self.folded(fold, typed(&format!("typed-{}", m.id), &m.text, &self.names_in(chat), bubble), cx);
        let group = SharedString::from(format!("mine-{}", m.id));
        let bar = self.bar(chat, of, m, group.clone(), true, cx);
        let quote = m.reply.as_ref().map(|q| self.quote_block(chat, m, q, m.text.is_empty(), on, cx));
        let worded = !m.text.is_empty() || quote.is_some();
        let bubble = worded.then(|| {
            let said = div().children(quote).children((!m.text.is_empty()).then_some(said));
            let over = near.over || !m.images.is_empty();
            let near = Near { over, ..near };
            let notch = self.notch(chat, m, near, Some(fill), cx).filter(|_| m.images.is_empty());
            let whole = notch.is_none();
            let bubble = ours(near, div().relative().child(said)).text_color(on).when(whole, |d| d.bg(fill));
            div().relative().min_w_0().children(notch).child(bubble).children(pin_mark(m, false))
        });
        let images = (!m.images.is_empty()).then(|| {
            let images = div().relative().flex().flex_wrap().justify_end().gap(px(4.)).children(self.sent_images(m, cx));
            images.children(pin_mark(m, false).filter(|_| !worded))
        });
        let held = div()
            .relative()
            .min_w_0()
            .flex()
            .flex_col()
            .items_end()
            .gap(px(3.))
            .children(images)
            .children(bubble)
            .children(self.reacted(chat, of, m, true, cx))
            .children(bar);
        let held = held.on_mouse_down(MouseButton::Right, Self::on_message_menu(chat, of, m, cx));
        let line = div().group(group).w_full().pl(relative(1. - SHARE)).flex().justify_end().child(held);
        let text = div().w_full().when(!m.reactions.is_empty(), |d| d.pt(px(ROOM))).child(line);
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

    /// The fill of `m`'s bubble in `chat` when it makes room for emoji, in its upper left corner for the user's, which
    /// is filled with `mine`.
    fn notch(&self, chat: &str, m: &Message, near: Near, mine: Option<Token>, cx: &App) -> Option<Div> {
        let first = &m.reactions.first()?.emoji;
        // The bubble gives way as the first of them comes in, and stays so for those after it.
        let pop = self.pop(chat, m, first).filter(|_| m.reacted().len() == 1);
        let radius = |near| if near { NEAR_RADIUS } else { RADIUS };
        let far = [radius(near.over), radius(near.under)];
        let fill = mine.unwrap_or(THEIRS);
        let draw = move |size, _| notched(fill, mine.is_some(), RADIUS, far, size);
        Some(div().absolute().inset_0().child(popped(format!("notch-{}", m.id), pop, cx.reduce_motion(), draw)))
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

    /// What a bot said in `chat`, which is of the bot or group `of`.
    pub(in crate::bots) fn said_by_bot(&mut self, chat: &str, of: &str, m: &Message, near: Near, cx: &mut Context<Self>) -> Div {
        let text = self.message_text(chat, m, cx);
        let notch = self.notch(chat, m, near, None, cx);
        let bubble = words(sized(theirs(near), &m.text)).text_color(TEXT).when(notch.is_some(), |d| d.bg(transparent_black())).child(text);
        let group = SharedString::from(format!("said-{}", m.id));
        let bar = self.bar(chat, of, m, group.clone(), false, cx);
        let fills = wide(&m.text);
        let held = div().relative().flex().min_w_0().max_w(relative(SHARE)).when(fills, |d| d.flex_1()).children(notch).child(bubble);
        let held = held.children(pin_mark(m, true)).children(self.reacted(chat, of, m, false, cx)).children(bar);
        let held = held.on_mouse_down(MouseButton::Right, Self::on_message_menu(chat, of, m, cx));
        let line = div().w_full().when(fills, |d| d.max_w(px(look::WIDE / SHARE))).flex().child(held);
        let sent = (m.told && !m.peer_id.is_empty() && m.author.is_empty()).then(|| div().mt(px(8.)).child(self.sent_to(m, cx)));
        div().group(group).w_full().child(line).children(sent)
    }

    /// The looks of the bot that said `m` in `chat`.
    fn speaker(&self, chat: &str, m: &Message) -> Option<Looks> {
        if let Some(g) = self.agents.bots.group(chat) {
            return Some(self.looks_in(g, &m.author));
        }
        let bots = &self.agents.bots;
        let peer = (m.from == From::Teammate).then_some(&m.peer_id).and_then(|id| bots.get(id));
        peer.or_else(|| bots.get(chat)).or_else(|| bots.get(&bots.thread(chat)?.bot_id)).map(Looks::of)
    }

    /// `m`'s markdown, kept parsed while it is scrolled off.
    pub(super) fn message_text(&mut self, chat: &str, m: &Message, cx: &mut Context<Self>) -> TextView {
        let (agent, cwd) = self.message_session(chat, m).map(|a| (a.id.clone(), a.cwd.clone())).unwrap_or_default();
        let (this, dir) = (cx.weak_entity(), cwd.clone());
        let turn: Turn = Arc::new(move |link, opened, cx| {
            this.update(cx, |this, cx| this.turn_preview(link, opened, &dir, cx)).ok();
        });
        let this = cx.weak_entity();
        let home = self.host_agents.home_of(&cwd);
        let (dir, root) = (cwd.clone(), home.clone());
        let open: Open = Arc::new(move |link, press, window, cx| {
            if press == Press::Menu {
                return;
            }
            this.update(cx, |this, cx| match target(link, &dir, &root) {
                Target::File(path) => this.open_file_beside(path, window, cx),
                _ => this.chat_open(&agent, link, &dir, window, cx),
            })
            .ok();
        });
        let ink = self.speaker(chat, m).map_or(MD_LINK.into(), Looks::link);
        let links = Links::new(m, ink, &self.prs, &self.bots.previews, self.open_link_card(&m.id), turn, open.clone());
        let Some(talk) = self.bots.talks.get_mut(chat) else {
            return look(TextView::markdown(SharedString::from(m.id.clone()), m.text.clone()), links, open, None, None);
        };
        let diagrams = draws_diagram(&m.text).then(|| talk.diagrams_of(chat, &m.id, cx));
        let colours = has_code(&m.text).then(|| talk.colours_of(chat, m, cx)).flatten();
        let text = talk.files.linked(chat, m, cwd, home, cx).unwrap_or_else(|| m.text.clone().into());
        talk.docs.get(&m.id, &text, false, cx, |doc| look(TextView::new(doc), links, open, colours, diagrams)).1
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
