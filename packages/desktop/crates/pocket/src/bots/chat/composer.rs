use super::Desktop;
use super::attach::Attached;
use crate::bots::menu::Menu;
use crate::chat::composer::voice::{self, Target};
use crate::chat::composer::{drop_zone, hand_focus};
use agents::bot_chat::Said;
use agents::bots::{Bot, Verb, new_id};
use agents::groups::{GroupVerb, named};
use gpui_kit::component::input::Textarea;
use gpui_kit::component::tooltip::Tooltip;
use gpui_kit::prelude::FluentBuilder as _;
use gpui_kit::*;
use std::cell::Cell;
use std::rc::Rc;
use theme::*;

/// How wide a button in the box is, and how tall one line of it.
const SIDE: f32 = 28.;
/// From the box's edge to what is in it, and between two things in it.
const PAD: f32 = 7.;
const GAP: f32 = 8.;
const TYPED: f32 = 14.5;
/// What the field keeps free beside its text: its padding, and room for the caret at a line's end.
const FIELD_PAD: f32 = 10.;
const CARET_ROOM: f32 = 10.;
/// More than one line of any box holds, in bytes, so that a long paste isn't measured.
const LONG: usize = 1000;

/// What the box under a chat holds beside its text.
pub(in crate::bots) struct MessageBox {
    pub(in crate::bots) hint: String,
    pub(in crate::bots) working: bool,
    pub(in crate::bots) model: Option<Div>,
    /// The agent whose own voice dictation uses when it has one.
    pub(in crate::bots) agent: String,
}

/// Whether `text` needs more than one line `room` wide, so that it gets the box's whole width over the controls. `None`
/// is a box not drawn yet.
fn stacks(text: &str, room: Option<f32>, width: impl Fn(&str) -> f32) -> bool {
    text.contains('\n') || text.len() > LONG || room.is_some_and(|room| width(text) > room)
}

/// How wide a line of text is between the controls of a box `whole` wide, those after it `after` wide.
fn room(whole: f32, after: f32, attaches: bool) -> Option<f32> {
    let before = if attaches { SIDE } else { 0. };
    (whole > 0.).then_some(whole - 2. * PAD - before - GAP - after - 2. * FIELD_PAD - CARET_ROOM)
}

/// Has `keep` told how wide what it is laid over is drawn, and the window drawn again when that changes.
fn measured(boxed: &Rc<Cell<(f32, f32)>>, keep: fn(&mut (f32, f32), f32)) -> impl IntoElement {
    let boxed = boxed.clone();
    canvas(
        move |b, window, _| {
            let mut now = boxed.get();
            keep(&mut now, b.size.width.into());
            if boxed.replace(now) != now {
                window.request_animation_frame();
            }
        },
        |_, _, _, _| {},
    )
    .absolute()
    .inset_0()
}

fn round(id: impl Into<ElementId>, tip: &'static str) -> Stateful<Div> {
    ui::control(div().id(id))
        .size(px(SIDE))
        .flex_none()
        .flex()
        .items_center()
        .justify_center()
        .rounded_full()
        .tooltip(move |window, cx| Tooltip::new(i18n::t(tip)).build(window, cx))
}

fn send(id: SharedString, stops: bool, off: bool) -> Stateful<Div> {
    let sign = if stops { div().size(px(9.)).rounded(px(2.)).bg(ON_TEXT).into_any_element() } else { icon("arrow-up", 15., ON_TEXT).into_any_element() };
    round(id, if stops { "Stop" } else { "Send" })
        .bg(TEXT)
        .child(sign)
        .when(off, |d| d.opacity(0.35))
        .when(!off, |d| d.cursor_pointer().hover(|s| s.opacity(0.85)).active(|s| s.opacity(0.7)))
}

impl Desktop {
    /// The box under `chat`: what is typed goes to the bot, or answers what the chat asks.
    pub(super) fn talk_composer(&mut self, chat: &str, bot: &Bot, thread: &str, window: &mut Window, cx: &mut Context<Self>) -> Div {
        let asks = self.agents.bots.chat(chat).and_then(|c| c.asks(thread));
        let hint = match (asks, thread) {
            (Some(p), _) if !p.questions().is_empty() => i18n::t("Write your answer").to_string(),
            (Some(p), _) if p.feedback => i18n::t("Say what to do instead").to_string(),
            (_, "") => i18n::tf("Message {}", &[&bot.name]),
            _ => i18n::t("Reply in this thread").to_string(),
        };
        let away = self.away(chat).filter(|_| !self.is_making(chat));
        let hint = if away.is_some() { i18n::tf("Write to {} for later", &[&bot.name]) } else { hint };
        // A thread runs on what it was started with.
        // Its pill is taller than the box's other buttons.
        let input = self.talk(chat, window, cx).input.read(cx).focus_handle(cx);
        let model = thread.is_empty().then(|| div().my(px(-1.)).child(self.bot_model_pill(bot, input, cx)));
        let working = self.talk_busy(chat);
        let pill = self.message_box(chat, MessageBox { hint, working, model, agent: bot.provider.clone() }, window, cx);
        div().flex_none().w_full().px(px(10.)).pb(px(10.)).flex().flex_col().children(self.tray(chat, &bot.name, cx)).child(pill)
    }

    pub(in crate::bots) fn message_box(&mut self, chat: &str, holds: MessageBox, window: &mut Window, cx: &mut Context<Self>) -> Div {
        let MessageBox { hint, working, model, agent } = holds;
        let shut = self.agents.observe_only();
        let own = chat.to_string();
        let attach = (!shut).then(|| {
            round(SharedString::from(format!("talk-attach-{chat}")), "Attach files")
                .bg(FILL_2)
                .cursor_pointer()
                .hover(|s| s.bg(FILL_4))
                .child(icon("plus", 16., TEXT_2))
                .on_click(cx.listener(move |this, _: &ClickEvent, window, cx| this.attach_to_talk(&own, window, cx)))
        });
        let over = self.attached(chat, cx);
        let talk = self.talk(chat, window, cx);
        if talk.hint != hint {
            talk.input.update(cx, |s, cx| s.set_placeholder(hint.clone(), window, cx));
            talk.hint = hint;
        }
        let (input, boxed) = (talk.input.clone(), talk.boxed.clone());
        let said = input.read(cx).value();
        let empty = said.trim().is_empty() && talk.attached.images.is_empty();
        let typing = input.read(cx).focus_handle(cx).is_focused(window);
        let target = Target::Prompt(input.clone());
        let host = &self.chats.composer;
        let dictates = host.read(cx).voice.owns(&target);
        let to = voice::Recipient { agent, account: String::new(), project: String::new() };
        let mic =
            (!shut).then(|| voice::control(host, &host.read(cx).voice, target, to, format!("talk-mic-{chat}").into(), SIDE, cx.reduce_motion())).flatten();
        let stops = working && empty && !dictates;
        let off = shut || dictates;
        let own = chat.to_string();
        let button = send(format!("talk-send-{chat}").into(), stops, off)
            .on_click(cx.listener(move |this, _: &ClickEvent, window, cx| if stops { this.stop_talk(&own, cx) } else { this.send_talk(&own, window, cx) }));
        let (this, own) = (cx.weak_entity(), chat.to_string());
        let field = Textarea::new(&input)
            .appearance(false)
            .disabled(shut)
            .text_size(px(TYPED))
            .line_height(px(20.))
            .on_paste(move |item, window, cx| this.update(cx, |this, cx| this.paste_in_talk(&own, item, window, cx)).unwrap_or(false));
        let (whole, after) = boxed.get();
        let stacked = stacks(&said, room(whole, after, attach.is_some()), |s| {
            let run = window.text_style().to_run(s.len());
            window.text_system().shape_line(s.to_string().into(), px(TYPED), &[run], None).width.into()
        });
        let after = div().relative().flex_none().flex().items_center().gap(px(6.)).children(model).children(mic).child(button);
        let after = after.child(measured(&boxed, |boxed, w| boxed.1 = w));
        // The search takes the keys while it is open; shut by a press elsewhere, it would leave them nowhere.
        let search = self.bots.find.input.read(cx).focus_handle(cx);
        let handoff = (self.bots.menu != Some(Menu::Find)).then(|| hand_focus(vec![search], input.read(cx).focus_handle(cx)));
        let pill = crate::chat::composer::frame(typing).border(px(0.5)).rounded(px(22.)).p(px(PAD)).child(measured(&boxed, |boxed, w| boxed.0 = w));
        let pill = pill.children(handoff).children(over);
        // The field pads its text, more than this box has room for.
        let pill = if stacked {
            let controls = div().flex().items_center().justify_between().child(div().children(attach)).child(after);
            pill.gap(px(2.)).child(div().mt(px(-6.)).mx(px(-6.)).child(field)).child(controls)
        } else {
            let field = div().flex_1().min_w_0().my(px(-4.)).when(attach.is_some(), |d| d.ml(px(-GAP))).child(field);
            pill.child(div().flex().items_end().gap(px(GAP)).children(attach).child(field).child(after))
        };
        self.talk_commands(chat, pill, cx)
    }

    /// Laid under `chat`, so that images dropped anywhere on it go to its box.
    pub(in crate::bots) fn drop_here(&self, chat: &str, cx: &mut Context<Self>) -> Div {
        let chat = chat.to_string();
        drop_zone(cx.listener(move |this, paths: &ExternalPaths, window, cx| {
            if !this.agents.observe_only() {
                this.add_files(&chat, paths.paths().to_vec(), window, cx);
            }
        }))
    }

    /// Sends what is typed in `chat`.
    pub(super) fn send_talk(&mut self, chat: &str, window: &mut Window, cx: &mut Context<Self>) {
        let input = self.talk(chat, window, cx).input.clone();
        if self.leave_dictation_in(&input, true, window, cx) {
            return;
        }
        let text = input.read(cx).value().trim().to_string();
        if !self.agents.observe_only() && self.run_typed(chat, &text, window, cx) {
            return;
        }
        let Attached { images, reply } = std::mem::take(&mut self.talk(chat, window, cx).attached);
        let said = Said { text, images, reply };
        if said.is_empty() || self.agents.observe_only() {
            self.talk(chat, window, cx).attached = Attached { images: said.images, reply: said.reply };
            return;
        }
        let answers = said.images.is_empty() && said.reply.is_none() && self.away(chat).is_none();
        if answers && self.answer_typed(chat, &said.text, cx) {
            self.talk(chat, window, cx).list.set_follow_mode(FollowMode::Tail);
        } else {
            let id = new_id();
            if self.say(chat, id.clone(), said, cx) {
                self.talk(chat, window, cx).note_sent(id);
            }
        }
        input.update(cx, |s, cx| s.set_value("", window, cx));
        cx.notify();
    }

    /// Puts `text` in the box of `chat`, to be changed or sent.
    pub(in crate::bots) fn write_in_talk(&mut self, chat: &str, text: &str, window: &mut Window, cx: &mut Context<Self>) {
        let input = self.talk(chat, window, cx).input.clone();
        input.update(cx, |s, cx| {
            s.set_value(text.to_string(), window, cx);
            s.focus(window, cx);
        });
        cx.notify();
    }

    /// Adds `text` under what is typed for the chat on screen, or for the main chat where a tab shows none.
    pub(crate) fn quote_in_talk(&mut self, text: &str, window: &mut Window, cx: &mut Context<Self>) {
        let Some(chat) = self.bot_body_chat().or_else(|| self.chat_home()) else { return };
        let typed = self.talk(&chat, window, cx).typed(cx);
        let text = if typed.trim().is_empty() { text.to_string() } else { format!("{}\n\n{text}", typed.trim_end()) };
        self.turn_to_chat();
        self.write_in_talk(&chat, &text, window, cx);
    }

    /// Answers what `chat` asks with `text`; false when it asks nothing that takes words.
    fn answer_typed(&mut self, chat: &str, text: &str, cx: &mut Context<Self>) -> bool {
        // In a group, what is said to someone by name is no answer.
        if !named(text, &self.group_names(chat)).is_empty() && self.agents.bots.group(chat).is_some() {
            return false;
        }
        let thread = self.agents.bots.thread(chat).map_or("", |t| &t.id);
        let Some(ask) = self.agents.bots.chat(chat).and_then(|c| c.asks(thread)).cloned() else { return false };
        let questions = ask.questions();
        if questions.is_empty() {
            if ask.feedback {
                self.outbox.reply(&ask.request_id, text);
            }
            return ask.feedback;
        }
        let Some(talk) = self.bots.talks.get_mut(chat) else { return false };
        talk.picks.entry(ask.request_id.clone()).or_default().write(&questions, text);
        self.answer_next(chat, &ask, cx);
        true
    }

    pub(super) fn stop_talk(&mut self, chat: &str, cx: &mut Context<Self>) {
        if self.agents.bots.group(chat).is_some() {
            self.ask_group(chat, GroupVerb::Stop {}, cx);
        } else if let Some((bot, thread_id)) = self.talk_of(chat) {
            self.ask_bot(&bot.id, Verb::Stop { thread_id }, cx);
        }
    }

    /// Has what waits in `chat` for a usage limit to reset go on now.
    pub(super) fn go_on_talk(&mut self, chat: &str, cx: &mut Context<Self>) {
        if self.agents.bots.group(chat).is_some() {
            self.ask_group(chat, GroupVerb::GoOn {}, cx);
        } else if let Some((bot, thread_id)) = self.talk_of(chat) {
            self.ask_bot(&bot.id, Verb::GoOn { thread_id }, cx);
        }
    }

    /// Ends the dictation of the chat being typed in without its words, else drops the message it answers, else stops its turn; false when it has none of these.
    pub(in crate::bots) fn leave_typed_talk(&mut self, window: &mut Window, cx: &mut Context<Self>) -> bool {
        let typed = self.bots.talks.iter().find(|(_, t)| t.input.read(cx).focus_handle(cx).is_focused(window));
        let Some((chat, input)) = typed.map(|(chat, t)| (chat.clone(), t.input.clone())) else { return false };
        if self.leave_dictation_in(&input, false, window, cx) {
            return true;
        }
        if self.bots.talks.get_mut(&chat).is_some_and(|t| t.attached.reply.take().is_some()) {
            return true;
        }
        let busy = self.talk_busy(&chat);
        if busy {
            self.stop_talk(&chat, cx);
        }
        busy
    }
}

#[cfg(test)]
mod tests {
    use super::{LONG, SIDE, room, stacks};

    fn tens(s: &str) -> f32 {
        s.len() as f32 * 10.
    }

    #[test]
    fn text_goes_over_the_controls_once_it_needs_a_second_line() {
        assert!(!stacks("", Some(50.), tens));
        assert!(!stacks("fives", Some(50.), tens));
        assert!(stacks("sixsix", Some(50.), tens));
        assert!(stacks("a\n", Some(50.), tens));
        assert!(!stacks("sixsix", None, tens), "a box not drawn yet has room");
        assert!(stacks(&"a".repeat(LONG + 1), None, |_| panic!("measured")));
    }

    #[test]
    fn the_room_for_a_line_is_what_the_controls_leave() {
        assert_eq!(room(0., 0., true), None);
        assert_eq!(room(300., 60., false).unwrap() - room(300., 60., true).unwrap(), SIDE);
        assert_eq!(room(300., 60., true).unwrap() - room(300., 90., true).unwrap(), 30.);
    }
}
