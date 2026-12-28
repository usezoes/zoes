//! The box under a group's chat, and the bots it offers as an `@` is written in it.

use super::{Desktop, EDGE, WIDE};
use crate::bots::chat::composer::{MessageBox, lead};
use crate::bots::face::face;
use agents::groups::{Group, naming};
use gpui_kit::component::input::{Enter, Escape, IndentInline, MoveDown, MoveUp, RopeExt as _};
use gpui_kit::prelude::FluentBuilder as _;
use gpui_kit::*;
use theme::*;

const EVERYONE: &str = "all";

/// The list of bots an `@` opens.
#[derive(Default)]
pub(super) struct Naming {
    /// The one that is picked with a key.
    at: usize,
    /// The place of the `@` whose list the user shut.
    shut: Option<usize>,
}

impl Naming {
    /// Picks the row `by` further in a list of `rows`, around its ends.
    fn step(&mut self, by: isize, rows: usize) {
        self.at = (self.at as isize + by).rem_euclid(rows as isize) as usize;
    }

    /// Whether the list for the `@` at `place`, of `rows`, shows. The picked row stays in it.
    fn shows(&mut self, place: usize, rows: usize) -> bool {
        self.at = self.at.min(rows.saturating_sub(1));
        rows > 0 && self.shut != Some(place)
    }
}

/// The names in `names`, which begins with everyone's, that `word` begins.
fn offered(names: &[&str], word: &str) -> Vec<usize> {
    let word = word.to_lowercase();
    let begins = |name: &str| name.to_lowercase().starts_with(&word);
    let everyone = begins(EVERYONE) || begins("everyone");
    names.iter().enumerate().filter(|(i, name)| if *i == 0 { everyone } else { begins(name) }).map(|(i, _)| i).collect()
}

/// `text` with `name` in place of the `@` word that ends at `cursor`, and where the cursor is then.
fn put(text: &str, cursor: usize, name: &str) -> Option<(String, usize)> {
    let (at, _) = naming(&text[..cursor])?;
    let said = format!("{}@{name} ", &text[..at]);
    Some((format!("{said}{}", text[cursor..].trim_start_matches(' ')), said.len()))
}

impl Desktop {
    pub(super) fn group_composer(&mut self, g: &Group, window: &mut Window, cx: &mut Context<Self>) -> Div {
        let messages = self.agents.bots.chat(&g.id).map_or(&[][..], |c| &c.messages);
        let asks = messages.iter().rev().find(|m| m.open_ask().is_some_and(|a| a.feedback || !a.questions().is_empty()));
        let hint = match asks {
            Some(m) => i18n::tf("Answer {}", &[&self.who(g, &m.author).name]),
            None => i18n::tf("Message {}", &[&self.group_name(g)]),
        };
        let shut = !self.group_takes_words(g);
        let id = g.id.clone();
        let found = self.names_offered(g, window, cx);
        let call = (!shut).then(|| {
            let button = lead(format!("talk-call-{id}"), "Choose who answers");
            let press = cx.listener(move |this, _: &MouseDownEvent, window, cx| this.write_at(&id, window, cx));
            ui::popover_trigger(button, found.is_some(), press)
        });
        let working = self.talk_busy(&g.id);
        let list = found.map(|found| self.names_menu(g, &found, cx));
        let pill = self.message_box(&g.id, MessageBox { hint, shut, working, lead: call, model: None }, window, cx);
        let whole = self.naming_keys(div().w_full().max_w(px(WIDE)).mx_auto().relative(), g, cx);
        div().flex_none().w_full().px(px(EDGE)).pb(px(14.)).child(whole.child(pill).children(list))
    }

    /// The bots' names a message can call them by, everyone's first.
    fn names_of(&self, g: &Group) -> Vec<String> {
        [EVERYONE.to_string()].into_iter().chain(g.bots().map(|b| self.who(g, b).name)).collect()
    }

    /// The names to offer for the `@` word being written, by their place in `names_of`.
    fn names_offered(&mut self, g: &Group, window: &Window, cx: &App) -> Option<Vec<usize>> {
        let input = self.bots.talks.get(&g.id)?.input.read(cx);
        let text = input.value();
        let word = naming(&text[..input.cursor()]).filter(|_| input.focus_handle(cx).is_focused(window));
        let names = self.names_of(g);
        let shown = &mut self.bots.groups.naming;
        let Some((at, word)) = word else {
            *shown = Naming::default();
            return None;
        };
        let found = offered(&names.iter().map(String::as_str).collect::<Vec<_>>(), word);
        shown.shows(at, found.len()).then_some(found)
    }

    fn shut_names(&mut self, group: &str, cx: &mut Context<Self>) {
        let input = self.bots.talks.get(group).map(|t| t.input.read(cx));
        self.bots.groups.naming.shut = input.and_then(|s| naming(&s.value()[..s.cursor()]).map(|(at, _)| at));
        cx.notify();
    }

    fn names_menu(&self, g: &Group, found: &[usize], cx: &mut Context<Self>) -> Div {
        let bots: Vec<&str> = g.bots().collect();
        let at = self.bots.groups.naming.at;
        let rows: Vec<_> = found
            .iter()
            .enumerate()
            .map(|(i, &ix)| {
                let (face, name, about) = match ix.checked_sub(1) {
                    None => (self.group_face(g, 24.), i18n::t("Everyone").to_string(), i18n::t("All of them answer").to_string()),
                    Some(bot) => {
                        let who = self.who(g, bots[bot]);
                        (face(who.looks, 24.), who.name, if who.id == g.lead { i18n::t("Lead").to_string() } else { String::new() })
                    }
                };
                let id = g.id.clone();
                ui::control(div().id(("group-name", i)))
                    .h(px(38.))
                    .px(px(8.))
                    .flex()
                    .items_center()
                    .gap(px(10.))
                    .rounded(px(10.))
                    .cursor_pointer()
                    .text_size(px(13.5))
                    .when(i == at, |d| d.bg(FILL_2))
                    .when(i != at, |d| d.hover(|s| s.bg(FILL_1)))
                    .child(face)
                    .child(div().min_w_0().truncate().font_weight(FontWeight::MEDIUM).text_color(TEXT).child(name))
                    .child(div().flex_none().text_size(px(13.)).text_color(TEXT_3).child(about))
                    .on_click(cx.listener(move |this, _: &ClickEvent, window, cx| this.pick_name(&id, ix, window, cx)))
            })
            .collect();
        let menu = ui::pop(div()).id("group-names").w(px(320.)).max_h(px(360.)).overflow_y_scroll().occlude().p(px(6.)).flex().flex_col().children(rows);
        let id = g.id.clone();
        let menu = menu.on_mouse_down_out(cx.listener(move |this, _: &MouseDownEvent, _, cx| this.shut_names(&id, cx)));
        div().absolute().bottom(relative(1.)).left_0().mb(px(8.)).child(menu)
    }

    fn naming_keys(&self, d: Div, g: &Group, cx: &mut Context<Self>) -> Div {
        let on = |act: fn(&mut Self, &Group, Vec<usize>, &mut Window, &mut Context<Self>)| {
            let g = g.clone();
            move |this: &mut Self, window: &mut Window, cx: &mut Context<Self>| {
                if let Some(found) = this.names_offered(&g, window, cx) {
                    cx.stop_propagation();
                    act(this, &g, found, window, cx);
                    cx.notify();
                }
            }
        };
        let up = on(|this, _, found, _, _| this.bots.groups.naming.step(-1, found.len()));
        let down = on(|this, _, found, _, _| this.bots.groups.naming.step(1, found.len()));
        let pick = on(|this, g, found, window, cx| this.pick_name(&g.id, found[this.bots.groups.naming.at], window, cx));
        let shut = on(|this, g, _, _, cx| this.shut_names(&g.id, cx));
        let tab = pick.clone();
        d.capture_action(cx.listener(move |this, _: &MoveUp, window, cx| up(this, window, cx)))
            .capture_action(cx.listener(move |this, _: &MoveDown, window, cx| down(this, window, cx)))
            .capture_action(cx.listener(move |this, _: &IndentInline, window, cx| tab(this, window, cx)))
            .capture_action(cx.listener(move |this, e: &Enter, window, cx| {
                if !e.secondary && !e.shift {
                    pick(this, window, cx);
                }
            }))
            .capture_action(cx.listener(move |this, _: &Escape, window, cx| shut(this, window, cx)))
    }

    /// Writes the name at `ix` in `names_of` in place of what was written of it.
    fn pick_name(&mut self, group: &str, ix: usize, window: &mut Window, cx: &mut Context<Self>) {
        let Some(name) = self.agents.bots.group(group).and_then(|g| self.names_of(g).into_iter().nth(ix)) else { return };
        let input = self.talk(group, window, cx).input.clone();
        input.update(cx, |s, cx| {
            if let Some((text, cursor)) = put(&s.value(), s.cursor(), &name) {
                s.set_value(text, window, cx);
                let cursor = s.text().offset_to_position(cursor);
                s.set_cursor_position(cursor, window, cx);
            }
            s.focus(window, cx);
        });
        self.bots.groups.naming = Naming::default();
        cx.notify();
    }

    /// Writes the `@` that opens the list.
    fn write_at(&mut self, group: &str, window: &mut Window, cx: &mut Context<Self>) {
        let input = self.talk(group, window, cx).input.clone();
        input.update(cx, |s, cx| {
            let before = s.value()[..s.cursor()].to_string();
            if naming(&before).is_none_or(|(_, word)| !word.is_empty()) {
                let parted = before.chars().next_back().is_none_or(char::is_whitespace);
                s.insert(if parted { "@" } else { " @" }, window, cx);
            }
            s.focus(window, cx);
        });
        self.bots.groups.naming = Naming::default();
        cx.notify();
    }
}

#[cfg(test)]
mod tests {
    use super::{Naming, offered, put};

    #[test]
    fn an_at_offers_everyone_and_then_the_names_it_begins() {
        let names = ["all", "Scout", "Sếp Tổng", "Eve"];
        assert_eq!(offered(&names, ""), [0, 1, 2, 3]);
        assert_eq!(offered(&names, "s"), [1, 2]);
        assert_eq!(offered(&names, "SẾ"), [2]);
        assert_eq!(offered(&names, "eve"), [0, 3]);
        assert!(offered(&names, "x").is_empty());
    }

    #[test]
    fn the_keys_go_round_the_list_and_a_shorter_one_keeps_a_row_picked() {
        let mut list = Naming::default();
        list.step(-1, 4);
        assert_eq!(list.at, 3);
        list.step(1, 4);
        assert_eq!(list.at, 0);
        list.at = 3;
        assert!(list.shows(0, 2));
        assert_eq!(list.at, 1);
        assert!(!list.shows(0, 0));
    }

    #[test]
    fn a_shut_list_stays_shut_until_the_next_at() {
        let mut list = Naming { at: 0, shut: Some(4) };
        assert!(!list.shows(4, 3));
        assert!(list.shows(9, 3));
    }

    #[test]
    fn a_picked_name_takes_the_place_of_the_word_and_leaves_the_rest() {
        assert_eq!(put("hey @sc", 7, "Scout"), Some(("hey @Scout ".into(), 11)));
        assert_eq!(put("@ look", 1, "all"), Some(("@all look".into(), 5)));
        assert_eq!(put("no name", 7, "Scout"), None);
    }
}
