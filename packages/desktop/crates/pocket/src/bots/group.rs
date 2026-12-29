//! A group: one chat of the user with several bots, and the panel beside it.

mod compose;
mod faces;
mod feed;
mod make;
mod side;
mod tail;

pub(super) use faces::{cluster, joined};
pub(crate) use make::Making;
pub(super) use side::Side;

use super::beside::ChatPane;
use super::chat::Kind;
use super::face::{Looks, face};
use super::page::banner;
use super::panel::{RESPONSE, gone, panel_toggle};
use super::{Bots, Desktop};
use crate::glide::Glide;
use crate::status::Status;
use agents::Summary;
use agents::groups::{Group, GroupVerb};
use compose::Naming;
use gpui_kit::component::input::{InputEvent, InputState, TextareaState};
use gpui_kit::prelude::FluentBuilder as _;
use gpui_kit::*;
use side::Filled;
use theme::*;

/// The widest a group's chat and its box get.
const WIDE: f32 = 860.;
/// The room on each side of them.
const EDGE: f32 = 20.;
/// The widest a group's name gets in the bar.
const NAME_MAX: f32 = 320.;

pub(super) struct Groups {
    /// What the panel shows, while it is open.
    side: Option<Side>,
    /// What it shows as it springs shut.
    was: Option<Side>,
    glide: Glide,
    name: Entity<InputState>,
    purpose: Entity<TextareaState>,
    /// What the two fields were filled with.
    filled: Option<Filled>,
    naming: Naming,
}

impl Groups {
    pub(super) fn new(window: &mut Window, cx: &mut Context<Desktop>) -> (Self, Vec<Subscription>) {
        let name = cx.new(|cx| InputState::new(window, cx));
        let purpose = cx.new(|cx| TextareaState::new(window, cx).auto_grow(1, 5).submit_on_enter(true).placeholder(i18n::t("What are they here to do?")));
        let saves = |this: &mut Desktop, ev: &InputEvent, window: &mut Window, cx: &mut Context<Desktop>| match ev {
            InputEvent::PressEnter { shift: false, .. } => {
                this.save_group_fields(cx);
                window.focus(&this.root, cx);
            }
            InputEvent::Blur => this.save_group_fields(cx),
            _ => {}
        };
        let subs = vec![
            cx.subscribe_in(&name, window, move |this, _, ev: &InputEvent, window, cx| saves(this, ev, window, cx)),
            cx.subscribe_in(&purpose, window, move |this, _, ev: &InputEvent, window, cx| saves(this, ev, window, cx)),
        ];
        let glide = Glide::from(0.).response(RESPONSE);
        (Self { side: None, was: None, glide, name, purpose, filled: None, naming: Naming::default() }, subs)
    }

    pub(super) fn show(&mut self, side: Side) {
        self.side = Some(side);
    }

    pub(super) fn shut_side(&mut self) -> bool {
        self.was = self.side.take();
        self.was.is_some()
    }

    pub(super) fn side_moving(&self) -> bool {
        self.was.is_some() && !gone(self.glide.at(), false)
    }

    /// Forgets the panel at once, as another chat takes the group's place.
    pub(super) fn leave(&mut self) {
        (self.side, self.was, self.naming) = (None, None, Naming::default());
    }
}

/// A bot as a group shows it, though it was deleted since.
struct Who {
    id: String,
    name: String,
    looks: Looks,
    provider: String,
}

impl Bots {
    fn side_holds_caption(&self) -> bool {
        self.groups.side.is_some() && self.groups.glide.at() >= 1.
    }
}

impl Desktop {
    pub(super) fn group_shown(&self) -> Option<&Group> {
        self.store.bots.at.as_deref().and_then(|id| self.agents.bots.group(id))
    }

    pub(super) fn group_online(&self, g: &Group) -> bool {
        self.machine_reach(hosts::session::untag(&g.id).0) == project::start::Reach::Online
    }

    /// The bots in `g` that have a session there, each with it.
    pub(super) fn group_seats<'a>(&'a self, g: &'a Group) -> impl Iterator<Item = (&'a str, &'a Summary)> {
        g.members.iter().filter(|m| !m.left).filter_map(|m| Some((m.bot_id.as_str(), self.agents.get(&m.agent_id)?)))
    }

    /// The threads that work done in `g` started.
    pub(super) fn group_threads(&self, g: &Group) -> Vec<&str> {
        self.agents.bots.chat(&g.id).into_iter().flat_map(|c| &c.messages).flat_map(|m| &m.thread_ids).map(String::as_str).collect()
    }

    /// Whether a bot in `g` waits for the user.
    pub(super) fn group_waits(&self, g: &Group) -> bool {
        self.group_online(g) && self.group_seats(g).any(|(_, a)| Status::of(a) == Some(Status::NeedsYou))
    }

    /// `g`'s own name, or its bots'.
    pub(super) fn group_name(&self, g: &Group) -> String {
        if g.name.is_empty() { self.member_names(g) } else { g.name.clone() }
    }

    fn member_names(&self, g: &Group) -> String {
        joined(&g.bots().map(|b| self.who(g, b).name).collect::<Vec<_>>())
    }

    /// The names that a message in `chat` can call bots by; none outside a group.
    pub(super) fn group_names(&self, chat: &str) -> Vec<&str> {
        let Some(g) = self.agents.bots.group(chat) else { return Vec::new() };
        g.members.iter().map(|m| self.agents.bots.get(&m.bot_id).map_or(m.name.as_str(), |b| b.name.as_str())).collect()
    }

    /// The name of `bot`, which said or did something in `of`, a group or a bot's chat.
    pub(super) fn bot_named(&self, of: &str, bot: &str) -> Option<String> {
        let held = self.agents.bots.get(bot).map(|b| b.name.clone());
        held.or_else(|| self.agents.bots.group(of)?.member(bot).map(|m| m.name.clone()))
    }

    fn who(&self, g: &Group, bot: &str) -> Who {
        if let Some(b) = self.agents.bots.get(bot) {
            return Who { id: b.id.clone(), name: b.name.clone(), looks: Looks::of(b), provider: b.provider.clone() };
        }
        let (name, looks) = g.member(bot).map_or((String::new(), Looks::named("", "")), |m| (m.name.clone(), Looks::named(&m.shape, &m.color)));
        Who { id: bot.into(), name, looks, provider: String::new() }
    }

    /// The looks of each bot in `g`, for its row in the list.
    pub(super) fn group_faces(&self, g: &Group) -> Vec<Looks> {
        g.bots().map(|b| self.who(g, b).looks).collect()
    }

    fn group_face(&self, g: &Group, side: f32) -> Div {
        let looks = self.group_faces(g);
        cluster(looks.len(), side, |i, side| face(looks[i], side))
    }

    /// Whether some bot in `g` can be written to.
    pub(super) fn group_takes_words(&self, g: &Group) -> bool {
        self.group_online(g) && !self.agents.observe_only() && g.bots().any(|b| self.agents.bots.get(b).is_some_and(|b| !b.paused))
    }

    pub(super) fn ask_group(&self, group: &str, verb: GroupVerb, cx: &mut Context<Self>) -> bool {
        self.asked(group, self.outbox.group(group, verb), cx)
    }

    pub(super) fn delete_group(&mut self, group: &str, cx: &mut Context<Self>) {
        let shown = self.group_shown().is_some_and(|g| g.id == group);
        if self.ask_group(group, GroupVerb::Delete {}, cx) {
            self.store.bots.forget(group);
            self.bots.talks.remove(group);
            self.bots.beside.retain(|chat| chat != group);
            if shown {
                self.bots.groups.leave();
            }
            self.store.save();
        }
    }

    /// The group's chat with the tools open beside it, and its panel.
    pub(super) fn group_page(&mut self, g: &Group, window: &mut Window, cx: &mut Context<Self>) -> Div {
        self.measure_bots(window, cx);
        // Before the card, whose strip holds the caption buttons only when the panel doesn't.
        let panel = self.group_panel(g, window, cx);
        let shows = self.chat_shows();
        let names = (!g.name.is_empty() && !self.tabs_joined()).then(|| {
            let names = self.member_names(g);
            div().min_w_0().ml(px(6.)).truncate().text_size(px(12.5)).text_color(TEXT_3).child(names).into_any_element()
        });
        let chat = ChatPane {
            tabs: self.group_tab(g, shows, cx),
            after: names,
            body: shows.then(|| {
                let away = (!self.group_online(g)).then(|| {
                    banner("laptop", i18n::tf("{} is offline. You can write to {} when it is back.", &[&self.bot_host_name(&g.id), &self.group_name(g)]))
                });
                let chat = self.group_talk(g, window, cx);
                div().flex_1().min_h_0().flex().flex_col().children(away).child(chat).into_any_element()
            }),
            panel: panel_toggle("group-panel-toggle", self.group_side_open()).on_click(cx.listener(|this, _: &ClickEvent, _, cx| {
                if !this.bots.groups.shut_side() {
                    this.bots.groups.show(Side::About);
                }
                cx.notify();
            })),
        };
        crate::panels::shell([self.chat_card(chat, window, cx)], panel)
    }

    pub(super) fn group_side_open(&self) -> bool {
        self.bots.groups.side.is_some()
    }

    /// The group in its strip, lit while its chat `shows`: a press brings the chat back, or tells what the group is.
    fn group_tab(&self, g: &Group, shows: bool, cx: &mut Context<Self>) -> AnyElement {
        ui::control(div().id("group-about"))
            .flex_initial()
            .min_w(px(96.))
            .max_w(px(NAME_MAX))
            .h(px(28.))
            .px(px(8.))
            .flex()
            .items_center()
            .gap(px(6.))
            .rounded(px(7.))
            .cursor_pointer()
            .text_size(px(13.))
            .font_weight(FontWeight::MEDIUM)
            .when(shows, |d| d.bg(FILL_3).text_color(TEXT))
            .when(!shows, |d| d.text_color(TEXT_2).hover(|s| s.bg(FILL_1).text_color(TEXT_BODY)))
            .child(self.group_face(g, 20.))
            .child(div().min_w_0().truncate().child(self.group_name(g)))
            .on_click(cx.listener(move |this, _: &ClickEvent, window, cx| {
                if shows {
                    this.toggle_side(Side::About, cx);
                } else {
                    this.turn_to_chat();
                    this.focus_bot_body(window, cx);
                }
            }))
            .into_any_element()
    }

    /// Shows `side`, or shuts the panel when that is what it shows.
    fn toggle_side(&mut self, side: Side, cx: &mut Context<Self>) {
        if self.bots.groups.side.as_ref() == Some(&side) {
            self.bots.groups.shut_side();
        } else {
            self.bots.groups.show(side);
        }
        cx.notify();
    }

    fn group_talk(&mut self, g: &Group, window: &mut Window, cx: &mut Context<Self>) -> Stateful<Div> {
        self.ask_older_of_group(&g.id);
        let busy = self.talk_busy(&g.id);
        self.talk(&g.id, window, cx);
        let held = self.agents.bots.chat(&g.id);
        let (loaded, empty) = held.map_or((false, true), |c| (c.loaded, c.messages.is_empty()));
        if let (Some(c), Some(talk)) = (held, self.bots.talks.get_mut(&g.id)) {
            let working = talk.at_work(busy, talk.is_last_sent(c.messages.last()));
            talk.works |= working && !empty;
            talk.lay_out(c.revision, &c.messages, Kind::Group, !cx.reduce_motion());
            talk.move_on(window);
        }
        let body = if empty && loaded { self.group_hello(g).into_any_element() } else { self.talk_list(&g.id, cx) };
        let composer = self.group_composer(g, window, cx);
        let whole = div().id(SharedString::from(format!("talk-{}", g.id)));
        whole.relative().flex_1().min_h_0().flex().flex_col().child(div().flex_1().min_h_0().child(body)).child(composer)
    }

    /// A group nothing was said in yet.
    fn group_hello(&self, g: &Group) -> Div {
        div()
            .size_full()
            .flex()
            .flex_col()
            .items_center()
            .justify_center()
            .text_center()
            .child(self.group_face(g, 72.))
            .child(
                div()
                    .mt(px(14.))
                    .max_w(px(420.))
                    .text_size(px(18.))
                    .line_height(px(24.))
                    .font_weight(FontWeight::SEMIBOLD)
                    .text_color(TEXT)
                    .child(self.group_name(g)),
            )
            .child(
                div()
                    .mt(px(4.))
                    .max_w(px(340.))
                    .text_size(px(14.))
                    .line_height(px(20.))
                    .text_color(TEXT_2)
                    .child(i18n::t("Ask anything, and the right bot answers. Write @ to choose who.")),
            )
    }
}
