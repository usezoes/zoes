//! The panel beside a group's chat: what the group is, remembers and does by itself, or what its bots said to each other.

use super::faces::stack;
use super::feed::{my_answer, over, placed};
use super::{Desktop, Groups, joined};
use crate::bots::chat::bubble::time;
use crate::bots::chat::doing::said;
use crate::bots::dialog::{Dialog, NAME_MAX};
use crate::bots::face::{Looks, face};
use crate::bots::page::small;
use crate::bots::panel::{bar, dock, gone, tab};
use crate::bots::settings::toggles;
use crate::status::Status;
use agents::bot_chat::Row;
use agents::groups::{Group, GroupEdit, GroupVerb, MOST, wider};
use gpui_kit::component::input::{Input, Textarea};
use gpui_kit::component::tooltip::Tooltip;
use gpui_kit::prelude::FluentBuilder as _;
use gpui_kit::*;
use std::time::Instant;
use theme::*;

/// The fewest bots a group has.
const LEAST: usize = 2;
const TABS: [(Side, &str); 3] = [(Side::About, "About"), (Side::Memory, "Memory"), (Side::Automations, "Automations")];

#[derive(Clone, Debug, PartialEq)]
pub(in crate::bots) enum Side {
    About,
    Memory,
    Automations,
    /// What the bots said for the message of this id, in which one asked the others.
    Exchange(String),
}

/// The group the fields were filled for, and what it was called and for.
#[derive(Clone, PartialEq)]
pub(super) struct Filled {
    group: String,
    name: String,
    purpose: String,
}

impl Filled {
    fn of(g: &Group) -> Self {
        Self { group: g.id.clone(), name: g.name.clone(), purpose: g.purpose.clone() }
    }

    /// What `name` and `purpose`, as typed, change of it; `None` for nothing.
    fn edit(&self, name: &str, purpose: &str) -> Option<GroupEdit> {
        let name: String = name.trim().chars().take(NAME_MAX).collect();
        let edit = GroupEdit {
            name: (name != self.name).then_some(name),
            purpose: (purpose.trim() != self.purpose).then(|| purpose.trim().to_string()),
            ..GroupEdit::default()
        };
        (edit != GroupEdit::default()).then_some(edit)
    }
}

impl Groups {
    /// The message whose exchange is open beside its group.
    pub(in crate::bots) fn exchange(&self) -> Option<&str> {
        match &self.side {
            Some(Side::Exchange(id)) => Some(id),
            _ => None,
        }
    }
}

impl Desktop {
    pub(super) fn group_panel(&mut self, g: &Group, window: &mut Window, cx: &mut Context<Self>) -> Option<AnyElement> {
        self.fill_group_fields(g, window, cx);
        let gone_message = |id: &str| self.agents.bots.chat(&g.id).is_none_or(|c| c.asking(id).is_none());
        if matches!(&self.bots.groups.side, Some(Side::Exchange(id)) if gone_message(id)) {
            self.bots.groups.shut_side();
        }
        let open = self.bots.groups.side.is_some();
        if self.bots.groups.glide.tick(if open { 1. } else { 0. }, Instant::now(), cx.reduce_motion() || self.capturing) {
            window.request_animation_frame();
        }
        let at = self.bots.groups.glide.at();
        let side = self.bots.groups.side.clone().or_else(|| self.bots.groups.was.clone()).filter(|_| !gone(at, open))?;
        let (title, body) = match &side {
            Side::About => (None, self.about_group(g, window, cx).into_any_element()),
            Side::Memory => (None, self.group_memory(g, cx)),
            Side::Automations => (None, self.group_automations(g, cx)),
            Side::Exchange(asked) => {
                let (title, body) = self.exchange_view(g, asked, cx);
                (Some(title), body)
            }
        };
        let lead = match title {
            Some(title) => {
                let title = div().pl(px(8.)).min_w_0().truncate().text_size(px(13.)).font_weight(FontWeight::SEMIBOLD).text_color(TEXT).child(title);
                vec![title.into_any_element()]
            }
            None => TABS.into_iter().map(|(to, label)| self.side_tab(to, label, &side, cx)).collect(),
        };
        let close = cx.listener(|this, _: &ClickEvent, _, cx| {
            this.bots.groups.shut_side();
            cx.notify();
        });
        let bar = bar(lead, "group-panel-close", self.bots.side_holds_caption(), close);
        let key = match &side {
            Side::Exchange(id) => format!("group-side-{id}"),
            side => format!("group-side-{side:?}-{}", g.id),
        };
        let body = div().id(SharedString::from(key)).flex_1().min_h_0().overflow_y_scroll().px(px(12.)).pb(px(20.)).child(body);
        Some(dock("group-panel", at, self.panel_floats(), bar, body).into_any_element())
    }

    fn side_tab(&self, to: Side, label: &'static str, shown: &Side, cx: &mut Context<Self>) -> AnyElement {
        let on = to == *shown;
        let press = cx.listener(move |this, _: &ClickEvent, _, cx| {
            this.bots.groups.show(to.clone());
            this.ask_facts();
            cx.notify();
        });
        tab(label, on).child(i18n::t(label)).on_click(press).into_any_element()
    }

    /// What the message `asked` had the other bots say, under the names of all of them.
    fn exchange_view(&mut self, g: &Group, asked: &str, cx: &mut Context<Self>) -> (String, AnyElement) {
        let chat = self.agents.bots.chat(&g.id);
        let Some((c, m)) = chat.and_then(|c| Some((c, c.asking(asked)?))) else { return (String::new(), Empty.into_any_element()) };
        let names: Vec<String> = [&m.author].into_iter().chain(&m.to).map(|b| self.who(g, b).name).collect();
        let working = self.helpers_at_work(g, m, |bot| c.is_over(m, bot));
        let rows = c.exchange(asked);
        let drawn: Vec<_> = rows.iter().enumerate().map(|(ix, row)| (*row, placed(&rows, &c.messages, ix))).collect();
        let answers: Vec<_> = rows.iter().map(|r| if let Row::Answered(at) = r { c.messages.get(*at).cloned() } else { None }).collect();
        let mut talk = div().pt(px(6.)).flex().flex_col();
        for (ix, ((row, said), answer)) in drawn.into_iter().zip(answers).enumerate() {
            let body = match (row, said, answer) {
                (Row::Time { at, .. }, ..) => time(at).into_any_element(),
                (_, Some((m, place)), _) => self.group_said(g, &m, place, m.id == asked, Vec::new(), cx),
                (_, _, Some(m)) => my_answer(&m).into_any_element(),
                _ => continue,
            };
            talk = talk.child(div().w_full().pt(px(if ix == 0 { 0. } else { over(row, ix) })).child(body));
        }
        (joined(&names), talk.children(working).into_any_element())
    }

    /// Puts the group's name and purpose in their fields, unless the user is changing them.
    fn fill_group_fields(&mut self, g: &Group, window: &mut Window, cx: &mut Context<Self>) {
        let now = Filled::of(g);
        let groups = &self.bots.groups;
        let typing = groups.name.read(cx).focus_handle(cx).is_focused(window) || groups.purpose.read(cx).focus_handle(cx).is_focused(window);
        match &groups.filled {
            Some(was) if *was == now || (was.group == now.group && typing) => return,
            // This draw can come before the fields hear that they lost focus.
            Some(was) if was.group != now.group => self.save_group_fields(cx),
            _ => {}
        }
        if self.bots.groups.filled.as_ref().is_some_and(|was| was.group != now.group) {
            self.bots.groups.memory.clear_new(window, cx);
        }
        let names = self.member_names(g);
        self.bots.groups.name.update(cx, |s, cx| {
            s.set_placeholder(names, window, cx);
            s.set_value(now.name.clone(), window, cx);
        });
        self.bots.groups.purpose.update(cx, |s, cx| s.set_value(now.purpose.clone(), window, cx));
        self.bots.groups.filled = Some(now);
    }

    /// Saves what was typed for the group the fields are of, which may be off screen by now.
    pub(super) fn save_group_fields(&mut self, cx: &mut Context<Self>) {
        let (name, purpose) = (self.bots.groups.name.read(cx).value(), self.bots.groups.purpose.read(cx).value());
        let Some(filled) = self.bots.groups.filled.clone() else { return };
        let Some(edit) = filled.edit(&name, &purpose) else { return };
        let now = Filled { name: edit.name.clone().unwrap_or(filled.name), purpose: edit.purpose.clone().unwrap_or(filled.purpose), group: filled.group };
        if self.ask_group(&now.group, GroupVerb::Update(edit), cx) {
            self.bots.groups.filled = Some(now);
        }
        cx.notify();
    }

    fn edit_group(&self, group: &str, edit: GroupEdit, cx: &mut Context<Self>) {
        self.ask_group(group, GroupVerb::Update(edit), cx);
        cx.notify();
    }

    fn about_group(&self, g: &Group, window: &Window, cx: &mut Context<Self>) -> Div {
        let field =
            |typing: bool| div().w_full().px(px(8.)).py(px(4.)).rounded(px(10.)).when(typing, |d| d.bg(FILL_1)).when(!typing, |d| d.hover(|s| s.bg(FILL_1)));
        let (name, purpose) = (&self.bots.groups.name, &self.bots.groups.purpose);
        let head = div()
            .pt(px(10.))
            .pb(px(18.))
            .flex()
            .flex_col()
            .items_center()
            .gap(px(2.))
            .child(self.group_face(g, 72.).mb(px(8.)))
            .child(
                field(name.read(cx).focus_handle(cx).is_focused(window))
                    .font_weight(FontWeight::SEMIBOLD)
                    .child(Input::new(name).appearance(false).p_0().text_center().text_size(px(18.))),
            )
            .child(
                field(purpose.read(cx).focus_handle(cx).is_focused(window))
                    .py_0()
                    .child(Textarea::new(purpose).appearance(false).text_size(px(13.5)).line_height(px(20.))),
            );
        let label = div().px(px(8.)).mb(px(4.)).text_size(px(12.5)).text_color(TEXT_3).child(i18n::t("Bots"));
        let bots: Vec<&str> = g.bots().collect();
        let members: Vec<_> = bots.iter().map(|b| self.member_row(g, b, bots.len() > LEAST, cx)).collect();
        let more: Vec<_> = self.could_join(g).into_iter().map(|b| self.join_row(g, b, cx)).collect();
        let (id, notify, delete) = (g.id.clone(), g.notify, g.id.clone());
        let tells = toggles("Notifications", Some("When a bot answers or needs you"), notify)
            .rounded(px(12.))
            .hover(|s| s.bg(FILL_1))
            .on_click(cx.listener(move |this, _: &ClickEvent, _, cx| this.edit_group(&id, GroupEdit { notify: Some(!notify), ..GroupEdit::default() }, cx)));
        let delete = small("group-delete", ui::Variant::Secondary, i18n::t("Delete group chat"))
            .text_color(FAILED_TEXT)
            .on_click(cx.listener(move |this, _: &ClickEvent, window, cx| this.open_bot_dialog(Dialog::DeleteGroup(delete.clone()), window, cx)));
        div()
            .flex()
            .flex_col()
            .child(head)
            .child(label)
            .children(members)
            .children(more)
            .children(self.access_note(g))
            .child(div().my(px(8.)).h(px(0.5)).mx(px(8.)).bg(SEPARATOR_STRONG))
            .child(tells)
            .child(div().mt(px(12.)).px(px(8.)).flex().child(delete))
    }

    /// What the bot is at in the group, or what it runs on.
    fn seat_line(&self, g: &Group, bot: &str) -> String {
        let who = self.who(g, bot);
        let waits = self.group_seats(g).any(|(b, a)| b == bot && Status::of(a) == Some(Status::NeedsYou));
        let work = self.agents.bots.group_work(&g.id).and_then(|w| w.bots.iter().find(|b| b.bot_id == bot));
        match work {
            _ if waits => i18n::t("Waits for your answer").into(),
            Some(w) if w.waits => i18n::t("Is next").into(),
            Some(w) => w.item.as_deref().and_then(|i| said(i, &who.provider)).map_or_else(|| i18n::t("Thinking").into(), |(does, _)| does),
            None if self.agents.bots.get(bot).is_some_and(|b| b.paused) => i18n::t("Paused").into(),
            None => self.agents.bots.get(bot).map(|b| self.bot_model_name(b)).unwrap_or_default(),
        }
    }

    fn member_row(&self, g: &Group, bot: &str, can_go: bool, cx: &mut Context<Self>) -> Stateful<Div> {
        let who = self.who(g, bot);
        let group = SharedString::from(format!("member-{bot}"));
        let does = |key: &str, glyph: &str, label: &'static str, edit: GroupEdit, cx: &mut Context<Self>| {
            let id = g.id.clone();
            ui::icon_button_sized(SharedString::from(format!("member-{key}-{bot}")), glyph, 26., TEXT_2)
                .tooltip(move |window, cx| Tooltip::new(i18n::t(label)).build(window, cx))
                .on_click(cx.listener(move |this, _: &ClickEvent, _, cx| {
                    cx.stop_propagation();
                    this.edit_group(&id, edit.clone(), cx);
                }))
        };
        let end = if bot == g.lead {
            div().flex_none().text_size(px(12.5)).text_color(TEXT_3).child(i18n::t("Lead"))
        } else {
            let rest = g.bots().filter(|b| *b != bot).map(String::from).collect();
            let lead = does("lead", "star", "Make lead", GroupEdit { lead: Some(bot.into()), ..GroupEdit::default() }, cx);
            let remove = can_go.then(|| does("remove", "x", "Remove", GroupEdit { bot_ids: Some(rest), ..GroupEdit::default() }, cx));
            div().flex().flex_none().gap(px(2.)).invisible().group_hover(group.clone(), |s| s.visible()).child(lead).children(remove)
        };
        let words = div()
            .flex_1()
            .min_w_0()
            .child(div().truncate().text_size(px(13.5)).line_height(px(19.)).font_weight(FontWeight::MEDIUM).text_color(TEXT).child(who.name))
            .child(div().truncate().text_size(px(12.5)).line_height(px(16.)).text_color(TEXT_3).child(self.seat_line(g, bot)));
        let open = bot.to_string();
        div()
            .id(group.clone())
            .group(group)
            .h(px(50.))
            .px(px(8.))
            .flex()
            .items_center()
            .gap(px(11.))
            .rounded(px(12.))
            .cursor_pointer()
            .hover(|s| s.bg(FILL_1))
            .child(face(who.looks, 30.))
            .child(words)
            .child(end)
            .on_click(cx.listener(move |this, _: &ClickEvent, window, cx| this.open_bot(&open, window, cx)))
    }

    /// The bots that could be added to `g`: those of its computer.
    fn could_join(&self, g: &Group) -> Vec<String> {
        let host = hosts::session::untag(&g.id).0;
        let here = self.bots_listed().into_iter().filter(|b| hosts::session::untag(&b.id).0 == host && !self.is_making(&b.id));
        let more: Vec<String> = here.filter(|b| !g.bots().any(|m| m == b.id)).map(|b| b.id.clone()).collect();
        if g.bots().count() < MOST { more } else { Vec::new() }
    }

    fn join_row(&self, g: &Group, bot: String, cx: &mut Context<Self>) -> Stateful<Div> {
        let who = self.who(g, &bot);
        let id = g.id.clone();
        let all: Vec<String> = g.bots().map(String::from).chain([bot.clone()]).collect();
        div()
            .id(SharedString::from(format!("join-{bot}")))
            .h(px(44.))
            .px(px(8.))
            .flex()
            .items_center()
            .gap(px(11.))
            .rounded(px(12.))
            .cursor_pointer()
            .hover(|s| s.bg(FILL_1))
            .text_size(px(13.5))
            .text_color(TEXT_2)
            .child(face(who.looks, 30.).opacity(0.55))
            .child(div().flex_1().min_w_0().truncate().child(i18n::tf("Add {}", &[&who.name])))
            .child(icon("plus", 15., TEXT_3))
            .on_click(
                cx.listener(move |this, _: &ClickEvent, _, cx| this.edit_group(&id, GroupEdit { bot_ids: Some(all.clone()), ..GroupEdit::default() }, cx)),
            )
    }

    /// Says which bots the others can't have work for them.
    fn access_note(&self, g: &Group) -> Option<Div> {
        let bots: Vec<_> = g.bots().filter_map(|b| self.agents.bots.get(b)).collect();
        let more = wider(&bots);
        if more.is_empty() {
            return None;
        }
        let looks: Vec<Looks> = more.iter().map(|b| Looks::of(b)).collect();
        let names = joined(&more.iter().map(|b| b.name.as_str()).collect::<Vec<_>>());
        let text = i18n::tf("More access: {}. A bot with less can't ask them for work.", &[&names]);
        let text = div().flex_1().min_w_0().text_size(px(12.5)).line_height(px(18.)).text_color(TEXT_3).child(text);
        Some(div().mt(px(10.)).px(px(8.)).flex().items_start().gap(px(8.)).child(stack(&looks, 18.)).child(text))
    }
}

#[cfg(test)]
mod tests {
    use super::Filled;
    use agents::groups::GroupEdit;

    #[test]
    fn only_what_was_changed_in_the_fields_is_saved() {
        let was = Filled { group: "g".into(), name: "Release".into(), purpose: "Ship it".into() };
        assert_eq!(was.edit(" Release ", "Ship it\n"), None);
        assert_eq!(was.edit("Launch", "Ship it"), Some(GroupEdit { name: Some("Launch".into()), ..GroupEdit::default() }));
        assert_eq!(was.edit("", "Ship it"), Some(GroupEdit { name: Some(String::new()), ..GroupEdit::default() }), "it goes by its bots' names again");
        assert_eq!(was.edit("Release", ""), Some(GroupEdit { purpose: Some(String::new()), ..GroupEdit::default() }));
    }
}
