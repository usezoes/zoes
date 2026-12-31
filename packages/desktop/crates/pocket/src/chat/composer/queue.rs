use super::{ChatBoxEvent, ComposerState};
use crate::desktop::Desktop;
use crate::desktop::chrome::id;
use agents::queue::Entry;
use chat::{Delivery, Pending};
use gpui_kit::component::input::RopeExt as _;
use gpui_kit::component::scroll::ScrollableElement as _;
use gpui_kit::component::tooltip::Tooltip;
use gpui_kit::prelude::FluentBuilder as _;
use gpui_kit::*;
use std::rc::Rc;
use theme::*;

const ROW_HEIGHT: f32 = 32.;
const VISIBLE_ROWS: usize = 4;

/// The composer's text once a held send comes back to it: under what was already typed, which it doesn't replace.
fn editing(draft: &str, held: &str) -> String {
    if draft.trim().is_empty() { held.to_string() } else { format!("{draft}\n\n{held}") }
}

/// The sends held behind the agent's turn; the transcript shows the rest.
pub(super) fn waiting(sends: &[Pending]) -> Vec<&Pending> {
    sends.iter().filter(|p| p.delivery == Delivery::Queued).collect()
}

/// The place in the order it goes.
fn number(n: usize) -> Div {
    div()
        .size(px(18.))
        .flex_none()
        .flex()
        .items_center()
        .justify_center()
        .rounded_full()
        .bg(FILL_4)
        .text_size(px(10.5))
        .font_weight(FontWeight::SEMIBOLD)
        .text_color(TEXT_3)
        .child((n + 1).to_string())
}

fn first_line(text: &str) -> &str {
    text.lines().map(str::trim).find(|line| !line.is_empty()).unwrap_or_default()
}

pub(super) fn control(key: String, tip: &'static str) -> Stateful<Div> {
    div()
        .id(id(key))
        .h(px(26.))
        .min_w(px(26.))
        .flex_none()
        .flex()
        .items_center()
        .justify_center()
        .rounded(px(7.))
        .cursor_pointer()
        .hover(|s| s.bg(FILL_3))
        .active(|s| s.bg(FILL_4))
        .tooltip(move |window, cx| Tooltip::new(tip).build(window, cx))
}

pub(crate) struct Tray {
    pub(crate) agent: String,
    pub(crate) sends: Vec<Pending>,
    pub(crate) entries: Vec<Waiting>,
    pub(crate) paused: bool,
    pub(crate) held: bool,
}

pub(crate) struct Waiting {
    pub(crate) entry: Entry,
    pub(crate) up: bool,
    pub(crate) down: bool,
}

#[derive(Clone)]
pub(crate) enum Queue {
    Resume,
    Steer(u64),
    Edit(u64),
    Remove(u64),
    EntrySendNow(String),
    EntryUp(String),
    EntryDown(String),
    EntryEdit(String),
    EntryCancel(String),
}

struct QueueView {
    composer: Entity<ComposerState>,
    tray: Rc<Tray>,
    scroll: UniformListScrollHandle,
}

impl ComposerState {
    pub(super) fn queue_tray(tray: Tray, window: &mut Window, cx: &mut Context<Self>) -> Option<Div> {
        if tray.sends.is_empty() && tray.entries.is_empty() {
            return None;
        }
        let tray = Rc::new(tray);
        let composer = cx.entity();
        // GPUI's use_keyed_state would forward each spring tick to Desktop.
        let view = window.with_global_id(id(format!("chat-queue:{}", tray.agent)), |id, window| {
            window.with_element_state(id, |view: Option<Entity<QueueView>>, _| {
                let view = view.unwrap_or_else(|| cx.new(|_| QueueView { composer, tray: tray.clone(), scroll: UniformListScrollHandle::new() }));
                (view.clone(), view)
            })
        });
        view.update(cx, |view, _| view.tray = tray);
        Some(surface().py(px(6.)).child(view))
    }
}

impl Render for QueueView {
    fn render(&mut self, _: &mut Window, cx: &mut Context<Self>) -> impl IntoElement {
        let folded = self.composer.read(cx).queue_folded;
        let tray = self.tray.clone();
        let composer = self.composer.clone();
        let scroll = self.scroll.clone();
        div().flex().flex_col().with_spring(id(format!("queue-fold:{}", tray.agent)), SpringAnimation::new(SPRING).to(!folded), move |d, t| {
            let open = t.0.clamp(0., 1.);
            let d = d.child(tray.header(&composer, folded, open));
            if open == 0. {
                return d;
            }
            let count = tray.entries.len() + tray.sends.len();
            let height = ROW_HEIGHT * count.min(VISIBLE_ROWS) as f32;
            let rows =
                uniform_list("queued-messages", count, move |range, _, _| range.map(|i| tray.row(i, &composer)).collect()).h(px(height)).track_scroll(&scroll);
            let list = div().id("queue-rows").relative().when(count > VISIBLE_ROWS, |d| d.pr(px(12.))).child(rows).vertical_scrollbar(&scroll);
            d.child(div().h(px(height * open)).overflow_hidden().opacity(open).child(list))
        })
    }
}

impl Tray {
    fn note(&self, folded: bool) -> &str {
        if self.held {
            return "Held after Stop · send a message to resume";
        }
        if self.paused {
            return "Paused";
        }
        if folded {
            let next = self.entries.first().map(|e| &e.entry.text).or_else(|| self.sends.first().map(|p| &p.text));
            if let Some(line) = next.map(|text| first_line(text)).filter(|line| !line.is_empty()) {
                return line;
            }
        }
        "After this turn"
    }

    fn header(&self, composer: &Entity<ComposerState>, folded: bool, open: f32) -> Stateful<Div> {
        let agent = &self.agent;
        let resume = self.paused.then(|| {
            let composer = composer.clone();
            let agent = agent.clone();
            control(format!("chat-queue-resume:{agent}"), "Send the queued messages in order")
                .px(px(8.))
                .gap(px(5.))
                .text_color(TEXT_2)
                .child(icon("play", 12., TEXT_2))
                .child("Resume")
                .on_click(move |_: &ClickEvent, _, cx| {
                    cx.stop_propagation();
                    composer.update(cx, |_, cx| cx.emit(ChatBoxEvent::Queue { agent: agent.clone(), what: Queue::Resume }));
                })
        });
        let composer = composer.clone();
        let chevron = icon("chevron-right", 13., TEXT_3).with_transformation(Transformation::rotate(radians(std::f32::consts::FRAC_PI_2 * open)));
        div()
            .id(id(format!("chat-queue-fold:{agent}")))
            .h(px(30.))
            .mx(px(-6.))
            .px(px(6.))
            .flex()
            .items_center()
            .gap(px(8.))
            .rounded(px(7.))
            .cursor_pointer()
            .hover(|s| s.bg(FILL_3))
            .active(|s| s.bg(FILL_4))
            .text_size(px(12.))
            .text_color(TEXT_2)
            .child(icon("list", 13., TEXT_2))
            .child(div().flex_none().font_weight(FontWeight::SEMIBOLD).text_color(TEXT).child(format!("{} queued", self.sends.len() + self.entries.len())))
            .child(
                div()
                    .flex_1()
                    .min_w_0()
                    .truncate()
                    .text_color(if self.paused || self.held { WAITING_TEXT } else { TEXT_3 })
                    .child(self.note(folded).to_string()),
            )
            .children(resume)
            .child(chevron)
            .on_click(move |_, _, cx| {
                composer.update(cx, |this, cx| {
                    this.queue_folded ^= true;
                    cx.notify();
                })
            })
    }

    fn row(&self, index: usize, composer: &Entity<ComposerState>) -> Div {
        let Tray { agent, sends: rows, entries, .. } = self;
        let ask = |what: Queue| {
            let composer = composer.clone();
            let agent = agent.clone();
            move |_: &ClickEvent, _: &mut Window, cx: &mut App| {
                composer.update(cx, |_, cx| cx.emit(ChatBoxEvent::Queue { agent: agent.clone(), what: what.clone() }))
            }
        };
        let row = div().w_full().h(px(ROW_HEIGHT)).flex().items_center().gap(px(8.)).text_size(px(13.)).child(number(index));
        if index >= entries.len() {
            let p = &rows[index - entries.len()];
            let key = |what: &str| format!("chat-queue-{what}:{agent}:{}", p.id);
            let steer = control(key("steer"), "Send into the turn underway")
                .px(px(8.))
                .gap(px(5.))
                .text_size(px(12.))
                .text_color(TEXT_2)
                .child(icon("forward", 12., TEXT_2))
                .child("Steer")
                .on_click(ask(Queue::Steer(p.id)));
            return row
                .child(div().flex_1().min_w_0().truncate().text_color(TEXT_BODY).child(first_line(&p.text).to_string()))
                .child(steer)
                .child(control(key("edit"), "Edit queued message").child(icon("pencil", 13., TEXT_3)).on_click(ask(Queue::Edit(p.id))))
                .child(control(key("remove"), "Remove queued message").child(icon("x", 13., TEXT_3)).on_click(ask(Queue::Remove(p.id))));
        }
        let w = &entries[index];
        let e = &w.entry;
        let key = |what: &str| format!("chat-queue-{what}:{agent}:{}", e.id);
        let move_by = |up: bool, tip: &'static str, name: &'static str| {
            let to = if up { w.up } else { w.down };
            let button = control(key(if up { "up" } else { "down" }), tip).child(icon(name, 12., if to { TEXT_3 } else { TEXT_6 }));
            if to { button.on_click(ask(if up { Queue::EntryUp(e.id.clone()) } else { Queue::EntryDown(e.id.clone()) })) } else { button.cursor_default() }
        };
        let sending = e.state == "sending";
        let controls = (!sending).then(|| {
            div()
                .flex()
                .items_center()
                .child(move_by(true, "Move up", "chevron-up"))
                .child(move_by(false, "Move down", "chevron-down"))
                .child(
                    control(key("send-now"), "Send now, ahead of the turn's end")
                        .px(px(8.))
                        .gap(px(5.))
                        .text_size(px(12.))
                        .text_color(TEXT_2)
                        .child(icon("forward", 12., TEXT_2))
                        .child("Send now")
                        .on_click(ask(Queue::EntrySendNow(e.id.clone()))),
                )
                .child(control(key("edit"), "Edit queued message").child(icon("pencil", 13., TEXT_3)).on_click(ask(Queue::EntryEdit(e.id.clone()))))
                .child(control(key("remove"), "Remove queued message").child(icon("x", 13., TEXT_3)).on_click(ask(Queue::EntryCancel(e.id.clone()))))
        });
        row.child(div().flex_1().min_w_0().truncate().text_color(if e.origin == "user" { TEXT_BODY } else { TEXT_3 }).child(first_line(&e.text).to_string()))
            .children(controls)
    }
}

impl Desktop {
    pub(super) fn queue_of(&self, agent: &str, sends: &[Pending], paused: bool) -> Tray {
        let queues = &self.agents.queues;
        let entries = queues
            .of(agent)
            .iter()
            .map(|e| Waiting {
                entry: e.clone(),
                up: queues.before_move(agent, &e.id, true).is_some(),
                down: queues.before_move(agent, &e.id, false).is_some(),
            })
            .collect();
        Tray { agent: agent.to_string(), sends: waiting(sends).into_iter().cloned().collect(), entries, paused, held: queues.paused(agent) }
    }

    pub(super) fn on_queue(&mut self, agent: &str, what: &Queue, window: &mut Window, cx: &mut Context<Self>) {
        match what {
            Queue::Resume => self.chat_queue_resume(agent, cx),
            Queue::Steer(send) => self.chat_queue_steer(agent, *send, window, cx),
            Queue::Edit(send) => self.chat_queue_edit(agent, *send, window, cx),
            Queue::Remove(send) => self.chat_queue_remove(agent, *send, window, cx),
            Queue::EntrySendNow(entry) => self.chat_entry_send_now(agent, entry, window, cx),
            Queue::EntryUp(entry) => self.chat_entry_up(agent, entry, window, cx),
            Queue::EntryDown(entry) => self.chat_entry_down(agent, entry, window, cx),
            Queue::EntryEdit(entry) => self.chat_entry_edit(agent, entry, window, cx),
            Queue::EntryCancel(entry) => self.chat_entry_cancel(agent, entry, window, cx),
        }
    }

    fn entry_do(&mut self, agent: &str, entry: &str, send: impl FnOnce(&mut Self)) {
        if self.agents.queues.of(agent).iter().any(|e| e.id == entry) {
            send(self);
        }
    }

    pub(crate) fn chat_entry_send_now(&mut self, agent: &str, entry: &str, _: &mut Window, cx: &mut Context<Self>) {
        self.entry_do(agent, entry, |this| {
            this.outbox.queue_send_now(agent, entry);
            this.agents.queues.send_now(agent, entry);
        });
        cx.notify();
    }

    pub(crate) fn chat_entries_steered(&mut self, cx: &mut Context<Self>) {
        for (agent, text) in self.agents.queues.take_steered() {
            if let Some(v) = self.chats.views.get(&agent) {
                v.update(cx, |v, _| v.steer(text, None));
            }
        }
    }

    pub(crate) fn chat_entry_cancel(&mut self, agent: &str, entry: &str, _: &mut Window, cx: &mut Context<Self>) {
        self.entry_do(agent, entry, |this| {
            this.outbox.queue_cancel(agent, entry);
            this.agents.queues.cancel(agent, entry);
        });
        cx.notify();
    }

    pub(crate) fn chat_entry_up(&mut self, agent: &str, entry: &str, _: &mut Window, cx: &mut Context<Self>) {
        self.chat_entry_move(agent, entry, true, cx);
    }

    pub(crate) fn chat_entry_down(&mut self, agent: &str, entry: &str, _: &mut Window, cx: &mut Context<Self>) {
        self.chat_entry_move(agent, entry, false, cx);
    }

    fn chat_entry_move(&mut self, agent: &str, entry: &str, up: bool, cx: &mut Context<Self>) {
        if let Some(before) = self.agents.queues.before_move(agent, entry, up) {
            self.outbox.queue_reorder(agent, entry, &before);
            cx.notify();
        }
    }

    /// Takes a queued entry's text into the composer; the next send changes the entry itself, keeping its place.
    pub(crate) fn chat_entry_edit(&mut self, agent: &str, entry: &str, window: &mut Window, cx: &mut Context<Self>) {
        let Some(text) = self.agents.queues.of(agent).iter().find(|e| e.id == entry).map(|e| e.text.clone()) else { return };
        self.chats.editing.insert(agent.to_string(), entry.to_string());
        self.chat_take_back(agent, &text, window, cx);
    }

    /// The entry the composer's text will replace, while pocketd still has it queued.
    pub(crate) fn chat_editing(&mut self, agent: &str) -> Option<String> {
        let entry = self.chats.editing.remove(agent)?;
        self.agents.queues.of(agent).iter().any(|e| e.id == entry).then_some(entry)
    }

    pub(crate) fn chat_queue_remove(&mut self, agent: &str, send: u64, _: &mut Window, cx: &mut Context<Self>) {
        if let Some(v) = self.chats.views.get(agent) {
            v.update(cx, |v, _| v.withdraw(send));
            cx.notify();
        }
    }

    /// Takes a held send back into the composer to rework.
    pub(crate) fn chat_queue_edit(&mut self, agent: &str, send: u64, window: &mut Window, cx: &mut Context<Self>) {
        let Some(text) = self.chats.views.get(agent).and_then(|v| v.update(cx, |v, _| v.withdraw(send))) else { return };
        self.chat_take_back(agent, &text, window, cx);
    }

    /// Puts a send's text back in `agent`'s composer, under what was typed there.
    pub(crate) fn chat_take_back(&mut self, agent: &str, text: &str, window: &mut Window, cx: &mut Context<Self>) {
        self.chat_take_input(agent, window, cx);
        let text = editing(&self.chats.input.read(cx).value(), text);
        self.set_chat_text(&text, window, cx);
        self.chats.input.update(cx, |s, cx| {
            let end = s.text().offset_to_position(text.len());
            s.set_cursor_position(end, window, cx);
        });
    }

    /// Lets the queue go on past the turn it was paused behind; the next send goes once the agent is idle.
    pub(crate) fn chat_queue_resume(&mut self, agent: &str, cx: &mut Context<Self>) {
        if let Some(v) = self.chats.views.get(agent) {
            v.update(cx, |v, _| v.resume_queue());
            self.refresh_chats(cx);
            cx.notify();
        }
    }

    /// Sends a held send now: the agent takes it mid-turn.
    pub(crate) fn chat_queue_steer(&mut self, agent: &str, send: u64, _: &mut Window, cx: &mut Context<Self>) {
        let Some(v) = self.chats.views.get(agent) else { return };
        let Some(text) = v.update(cx, |v, _| v.steer_held(send)) else { return };
        if let Some(request) = self.outbox.prompt(agent, &text) {
            v.update(cx, |v, _| v.sent_as(send, request));
        }
        cx.notify();
    }
}

/// A tray resting on the box's top edge.
/// Trays stop at the edge so themes with a translucent surface do not show the overlap through.
pub(crate) fn surface() -> Div {
    div().mx(px(super::RADIUS + 4.)).px(px(12.)).py(px(10.)).flex().flex_col().border_1().border_b_0().border_color(SEPARATOR).bg(SURFACE_SUNKEN)
}

#[cfg(test)]
mod tests {
    use super::{Entry, Tray, Waiting, editing, waiting};
    use chat::{Outgoing, Transcript};

    #[test]
    fn a_folded_queue_follows_the_first_message_but_never_hides_a_pause() {
        let mut out = Outgoing::default();
        out.push("Local follow-up".into(), true, 0);
        let mut tray = Tray { agent: "a".into(), sends: out.list().to_vec(), entries: vec![], paused: false, held: false };
        assert_eq!(tray.note(true), "Local follow-up");
        let entry = Entry { text: "\n  Check the build  \nThen lint".into(), ..Entry::default() };
        tray.entries.push(Waiting { entry, up: false, down: false });
        assert_eq!(tray.note(true), "Check the build");
        assert_eq!(tray.note(false), "After this turn");
        tray.paused = true;
        assert_eq!(tray.note(true), "Paused");
        tray.held = true;
        assert_eq!(tray.note(true), tray.note(false));
        assert!(tray.note(true).contains("Stop"));
        tray.held = false;
        tray.paused = false;
        tray.entries.clear();
        assert_eq!(tray.note(true), "Local follow-up");
        tray.sends.clear();
        assert_eq!(tray.note(true), "After this turn");
    }

    #[test]
    fn the_queue_lists_only_queued_sends() {
        let mut out = Outgoing::default();
        out.push("lost".into(), false, 0);
        out.settle(&Transcript::default(), false, 200_000);
        out.push("next".into(), true, 200_000);
        out.push("sending".into(), false, 200_000);
        let texts: Vec<&str> = waiting(out.list()).iter().map(|p| p.text.as_str()).collect();
        assert_eq!(texts, ["next"], "a send not delivered waits in the transcript, with its retry");
    }

    #[test]
    fn editing_a_held_send_keeps_what_was_typed() {
        assert_eq!(editing("", "held"), "held");
        assert_eq!(editing("  ", "held"), "held");
        assert_eq!(editing("typed", "held"), "typed\n\nheld");
    }
}
