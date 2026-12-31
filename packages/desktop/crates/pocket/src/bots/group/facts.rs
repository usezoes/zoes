//! What a group remembers: every bot in it is told all of it.

use super::{Desktop, Side};
use crate::automations::logic::stamp;
use crate::bots::page::small;
use crate::bots::panel::boxed;
use crate::util::now_ms;
use agents::groups::{Fact, Group, GroupVerb, LONGEST_FACT, MOST_FACTS};
use chrono::Local;
use gpui_kit::component::input::{Input, InputEvent, InputState, Textarea, TextareaState};
use gpui_kit::component::tooltip::Tooltip;
use gpui_kit::*;
use std::collections::HashMap;
use theme::*;

pub(super) struct Remembered {
    held: Held,
    new: Entity<InputState>,
    text: Entity<TextareaState>,
}

#[derive(Default)]
struct Held {
    of: HashMap<String, Vec<Fact>>,
    /// The group and the fact whose text is being changed.
    editing: Option<(String, String)>,
}

impl Held {
    fn hold(&mut self, group: String, facts: Vec<Fact>) {
        self.editing.take_if(|(of, id)| *of == group && !facts.iter().any(|f| f.id == *id));
        self.of.insert(group, facts);
    }

    fn edits(&self, group: &str, fact: &str) -> bool {
        self.editing.as_ref().is_some_and(|(of, id)| of == group && id == fact)
    }
}

impl Remembered {
    pub(super) fn new(window: &mut Window, cx: &mut Context<Desktop>) -> (Self, Vec<Subscription>) {
        let new = cx.new(|cx| InputState::new(window, cx).placeholder(i18n::t("Add something to remember")));
        let text = cx.new(|cx| TextareaState::new(window, cx).auto_grow(1, 8).submit_on_enter(true));
        let subs = vec![
            cx.subscribe_in(&new, window, |this, _, ev: &InputEvent, window, cx| {
                if let InputEvent::PressEnter { .. } = ev {
                    this.add_fact(window, cx);
                }
            }),
            cx.subscribe_in(&text, window, |this, _, ev: &InputEvent, _, cx| {
                if let InputEvent::PressEnter { shift: false, .. } = ev {
                    this.save_fact(cx);
                }
            }),
        ];
        (Self { held: Held::default(), new, text }, subs)
    }

    pub(super) fn leave(&mut self) {
        self.held.editing = None;
    }

    pub(super) fn clear_new(&self, window: &mut Window, cx: &mut Context<Desktop>) {
        self.new.update(cx, |s, cx| s.set_value("", window, cx));
    }
}

impl super::Groups {
    pub(in crate::bots) fn hold_facts(&mut self, group: String, facts: Vec<Fact>) {
        self.memory.held.hold(group, facts);
    }
}

fn as_fact(text: &str) -> Result<String, String> {
    let text = text.split_whitespace().collect::<Vec<_>>().join(" ");
    if text.chars().count() > LONGEST_FACT { Err(i18n::tf("Shorten it to {} characters", &[&LONGEST_FACT.to_string()])) } else { Ok(text) }
}

impl Desktop {
    pub(in crate::bots) fn ask_facts(&self) {
        if let Some(g) = self.group_shown().filter(|_| self.bots.groups.side == Some(Side::Memory)) {
            self.outbox.group(&g.id, GroupVerb::Facts {});
        }
    }

    pub(in crate::bots) fn facts_changed(&self, group: &str) {
        if self.group_shown().is_some_and(|g| g.id == group) {
            self.ask_facts();
        }
    }

    pub(super) fn group_memory(&self, g: &Group, cx: &mut Context<Self>) -> AnyElement {
        let Some(facts) = self.bots.groups.memory.held.of.get(&g.id) else {
            return div().py(px(20.)).text_center().text_size(px(12.5)).text_color(TEXT_3).child(i18n::t("Reading…")).into_any_element();
        };
        let mut rows: Vec<AnyElement> = facts.iter().enumerate().map(|(i, f)| self.fact_row(i, f, g, cx)).collect();
        if facts.len() < MOST_FACTS {
            let field = Input::new(&self.bots.groups.memory.new).appearance(false).p_0().text_size(px(13.));
            let add = div().h(px(40.)).px(px(12.)).flex().items_center().gap(px(10.)).child(icon("plus", 15., TEXT_3)).child(div().flex_1().child(field));
            rows.push(add.into_any_element());
        }
        let hint = match facts.len() {
            n if n < MOST_FACTS => i18n::t("Every bot in the group knows this. They add what you tell them here."),
            _ => i18n::t("The group remembers all it can. Remove something to add more."),
        };
        let hint = div().px(px(4.)).text_size(px(12.)).line_height(px(17.)).text_color(TEXT_3).child(hint);
        div().pt(px(12.)).flex().flex_col().gap(px(10.)).child(boxed(rows)).child(hint).into_any_element()
    }

    fn fact_row(&self, i: usize, f: &Fact, g: &Group, cx: &mut Context<Self>) -> AnyElement {
        if self.bots.groups.memory.held.edits(&g.id, &f.id) {
            let field = Textarea::new(&self.bots.groups.memory.text).appearance(false).text_size(px(13.)).line_height(px(18.));
            let cancel = small("fact-cancel", ui::Variant::Ghost, i18n::t("Cancel")).on_click(cx.listener(|this, _: &ClickEvent, _, cx| {
                this.bots.groups.memory.held.editing = None;
                cx.notify();
            }));
            let save = small("fact-save", ui::Variant::Primary, i18n::t("Save")).on_click(cx.listener(|this, _: &ClickEvent, _, cx| this.save_fact(cx)));
            let end = div().flex().justify_end().gap(px(4.)).child(cancel).child(save);
            return div().px(px(4.)).py(px(6.)).flex().flex_col().gap(px(4.)).child(field).child(end).into_any_element();
        }
        let who = match f.by.as_str() {
            "user" => i18n::t("You wrote this").to_string(),
            bot => i18n::tf("{} noted this", &[&self.bot_named(&g.id, bot).unwrap_or_default()]),
        };
        let from = format!("{who}, {}", stamp(f.at, now_ms(), &Local));
        let act = |key: &'static str, glyph: &str, label: &'static str| {
            ui::icon_button_sized((key, i), glyph, 24., TEXT_3).tooltip(move |window, cx| Tooltip::new(i18n::t(label)).build(window, cx))
        };
        let (at, text) = ((g.id.clone(), f.id.clone()), f.text.clone());
        let change = act("fact-edit", "pencil", "Edit").on_click(cx.listener(move |this, _: &ClickEvent, window, cx| {
            let memory = &mut this.bots.groups.memory;
            memory.held.editing = Some(at.clone());
            memory.text.update(cx, |s, cx| {
                s.set_value(text.clone(), window, cx);
                s.focus(window, cx);
            });
            cx.notify();
        }));
        let (of, id) = (g.id.clone(), f.id.clone());
        let forget = act("fact-forget", "x", "Forget").on_click(cx.listener(move |this, _: &ClickEvent, _, cx| {
            this.ask_group(&of, GroupVerb::SetFact { fact_id: id.clone(), text: String::new() }, cx);
        }));
        div()
            .group("fact-row")
            .pl(px(12.))
            .pr(px(6.))
            .py(px(9.))
            .flex()
            .items_start()
            .gap(px(8.))
            .child(
                div()
                    .flex_1()
                    .min_w_0()
                    .flex()
                    .flex_col()
                    .gap(px(3.))
                    .child(div().text_size(px(13.)).line_height(px(18.)).text_color(TEXT_BODY).child(f.text.clone()))
                    .child(div().truncate().text_size(px(11.5)).text_color(TEXT_4).child(from)),
            )
            .child(div().flex().flex_none().invisible().group_hover("fact-row", |s| s.visible()).child(change).child(forget))
            .into_any_element()
    }

    fn add_fact(&mut self, window: &mut Window, cx: &mut Context<Self>) {
        let text = self.bots.groups.memory.new.read(cx).value();
        if self.set_fact(String::new(), &text, cx) {
            self.bots.groups.memory.clear_new(window, cx);
        }
    }

    fn save_fact(&mut self, cx: &mut Context<Self>) {
        let Some((_, id)) = self.bots.groups.memory.held.editing.clone() else { return };
        let text = self.bots.groups.memory.text.read(cx).value();
        if self.set_fact(id, &text, cx) {
            self.bots.groups.memory.held.editing = None;
            cx.notify();
        }
    }

    /// An empty `id` adds a fact.
    fn set_fact(&mut self, id: String, typed: &str, cx: &mut Context<Self>) -> bool {
        let Some(group) = self.group_shown().map(|g| g.id.clone()) else { return false };
        match as_fact(typed) {
            Err(reason) => {
                self.fail(reason, cx);
                false
            }
            Ok(text) => !text.is_empty() && self.ask_group(&group, GroupVerb::SetFact { fact_id: id, text }, cx),
        }
    }
}

#[cfg(test)]
mod tests {
    use super::{Fact, Held, as_fact};

    #[test]
    fn a_fact_is_one_line_of_at_most_500_characters() {
        assert_eq!(as_fact(" We ship\n on Fridays "), Ok("We ship on Fridays".into()));
        assert!(as_fact(&"é".repeat(500)).is_ok() && as_fact(&"é".repeat(501)).is_err());
    }
    #[test]
    fn a_fact_being_changed_is_let_go_once_its_own_group_forgets_it() {
        let fact = |id: &str| Fact { id: id.into(), ..Fact::default() };
        let mut held = Held { editing: Some(("g1".into(), "f1".into())), ..Held::default() };
        held.hold("g1".into(), vec![fact("f1"), fact("f2")]);
        held.hold("g2".into(), vec![fact("f3")]);
        assert!(held.edits("g1", "f1") && !held.edits("g2", "f1"));
        held.hold("g1".into(), vec![fact("f2")]);
        assert!(!held.edits("g1", "f1"));
    }
}
