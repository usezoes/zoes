//! The bots a chat's box offers as an `@` is written in it: a group's own, and in a bot's chat its teammates.

use super::face::{Looks, face};
use crate::composer::pills::{self, kept_pills};
use crate::desktop::Desktop;
use agents::groups::{named, naming, same_name};
use gpui_kit::component::input::{Enter, Escape, IndentInline, InlineToken, InlineTokenContext, MoveDown, MoveUp, RopeExt as _, Textarea, TextareaState};
use gpui_kit::prelude::FluentBuilder as _;
use gpui_kit::*;
use hosts::session::untag;
use std::ops::Range;
use theme::*;

const EVERYONE: &str = "all";
/// What the id of a name's token begins with.
const NAME: &str = "name:";
const FACE: f32 = 17.;

/// A bot a message can call, by its name.
pub(super) type Known<'a> = (&'a str, Looks);

/// The one of `names` that `text`, an `@` and a name, calls; none for everyone.
pub(super) fn called(text: &str, names: &[Known]) -> Option<Looks> {
    names.iter().find(|(name, _)| same_name(&text[1..], name)).map(|(_, looks)| *looks)
}

/// What the `@name` in `text` shows as in the box.
fn name_token(text: &str, looks: Option<Looks>) -> InlineToken {
    let (id, label) = match looks {
        Some(l) => (format!("{NAME}{}:{}", l.shape(), l.color()), &text[1..]),
        None => (NAME.to_string(), text),
    };
    InlineToken::new(id, text.to_string()).with_label(label.to_string())
}

/// The names in `text` to show as tokens, but the one that is still written at `cursor`.
fn names_to_mark(text: &str, cursor: Option<usize>, names: &[Known]) -> Vec<(Range<usize>, InlineToken)> {
    if names.is_empty() || !text.contains('@') {
        return Vec::new();
    }
    let known: Vec<&str> = names.iter().map(|(name, _)| *name).collect();
    let whole = named(text, &known).into_iter().filter(|r| cursor != Some(r.end));
    whole.map(|r| (r.clone(), name_token(&text[r.clone()], called(&text[r], names)))).collect()
}

/// `textarea` with what was picked into it drawn: a bot's name by its mascot, in its colour.
pub(super) fn with_names(textarea: Textarea) -> Textarea {
    textarea.token(|t, _, _| match t.token().id().strip_prefix(NAME) {
        Some(looks) => drawn_name(t, looks.split_once(':').map(|(shape, color)| Looks::named(shape, color))),
        None => pills::drawn(t),
    })
}

fn drawn_name(t: &InlineTokenContext, looks: Option<Looks>) -> Div {
    let ink = looks.map_or(Hsla::from(TEXT), |l| l.ink().into());
    div()
        .h(t.line_height())
        .max_w(t.available_width())
        .flex()
        .items_center()
        .gap(px(4.))
        .rounded(px(5.))
        .when(t.is_selected(), |d| d.bg(ink.opacity(0.14)))
        .text_color(ink)
        .when(looks.is_none(), |d| d.font_weight(FontWeight::SEMIBOLD))
        .children(looks.map(|l| face(l, FACE)))
        .child(div().min_w_0().truncate().child(t.token().label().clone()))
}

/// The list of bots an `@` opens.
#[derive(Default)]
pub(super) struct Naming {
    /// The one that is picked with a key.
    at: usize,
    /// The place of the `@` whose list the user shut.
    shut: Option<usize>,
    scroll: ScrollHandle,
}

impl Naming {
    /// Picks the row `by` further in a list of `rows`, around its ends.
    fn step(&mut self, by: isize, rows: usize) {
        self.at = (self.at as isize + by).rem_euclid(rows as isize) as usize;
        self.scroll.scroll_to_item(self.at);
    }

    /// Whether the list for the `@` at `place`, of `rows`, shows. The picked row stays in it.
    fn shows(&mut self, place: usize, rows: usize) -> bool {
        self.at = self.at.min(rows.saturating_sub(1));
        rows > 0 && self.shut != Some(place)
    }
}

/// Who a message can call.
#[derive(Clone, Debug, PartialEq)]
enum Called {
    Everyone,
    Bot { id: String, name: String },
}

impl Called {
    fn name(&self) -> &str {
        match self {
            Called::Everyone => EVERYONE,
            Called::Bot { name, .. } => name,
        }
    }

    /// How well `word` fits it, 0 being best: what its name begins with, or a later word of that.
    fn fits(&self, word: &str) -> Option<usize> {
        let (name, word) = (self.name().to_lowercase(), word.to_lowercase());
        if name.starts_with(&word) || *self == Called::Everyone && "everyone".starts_with(&word) {
            return Some(0);
        }
        name.split(|c: char| !c.is_alphanumeric()).any(|w| w.starts_with(&word)).then_some(1)
    }
}

/// Those of `all` that `word` may stand for, the likeliest first.
fn offered(all: Vec<Called>, word: &str) -> Vec<Called> {
    let mut found: Vec<(usize, Called)> = all.into_iter().filter_map(|c| Some((c.fits(word)?, c))).collect();
    found.sort_by_key(|(fit, _)| *fit);
    found.into_iter().map(|(_, c)| c).collect()
}

/// `text` with `name` in place of the `@` word that ends at `cursor`, and where the cursor is then.
fn put(text: &str, cursor: usize, name: &str) -> Option<(String, usize)> {
    let (at, _) = naming(&text[..cursor])?;
    let said = format!("{}@{name} ", &text[..at]);
    Some((format!("{said}{}", text[cursor..].trim_start_matches(' ')), said.len()))
}

impl Desktop {
    /// `d`, which holds the box of `chat`, with the list of who an `@` there can call over it.
    pub(super) fn takes_names(&mut self, chat: &str, d: Div, window: &Window, cx: &mut Context<Self>) -> Div {
        let list = self.names_offered(chat, window, cx).map(|found| self.names_menu(chat, &found, cx));
        self.naming_keys(d.relative(), chat, cx).children(list)
    }

    /// The bots a message in `chat` can call. A thread can't reach its bot's teammates.
    pub(super) fn names_in(&self, chat: &str) -> Vec<Known<'_>> {
        match self.agents.bots.group(chat) {
            Some(g) => self.group_names(chat).into_iter().zip(g.members.iter().map(|m| self.looks_in(g, &m.bot_id))).collect(),
            None => self.teammates(chat).map(|b| (b.name.as_str(), Looks::of(b))).collect(),
        }
    }

    /// Has the names written in `input`, the box of `chat`, show as their bots, however they got there.
    pub(super) fn mark_names(&self, chat: &str, input: &Entity<TextareaState>, window: &Window, cx: &mut App) {
        let s = input.read(cx);
        let cursor = s.focus_handle(cx).is_focused(window).then(|| s.cursor());
        let mut names = names_to_mark(&s.value(), cursor, &self.names_in(chat));
        names.retain(|(range, token)| !s.tokens().iter().any(|t| t.range() == *range && t.token() == token));
        if !names.is_empty() {
            input.update(cx, |s, cx| names.into_iter().for_each(|(range, token)| _ = s.mark_token(range, token, cx)));
        }
    }

    /// The other bots on the computer of `bot`; none for what is no bot.
    fn teammates(&self, bot: &str) -> impl Iterator<Item = &agents::bots::Bot> {
        let (host, own) = (untag(bot).0, bot.to_string());
        let known = self.agents.bots.get(bot).is_some();
        self.agents.bots.iter().filter(move |b| known && b.id != own && untag(&b.id).0 == host)
    }

    fn callable(&self, chat: &str) -> Vec<Called> {
        if let Some(g) = self.agents.bots.group(chat) {
            let bots = g.bots().map(|b| Called::Bot { id: b.into(), name: self.bot_named(chat, b).unwrap_or_default() });
            return [Called::Everyone].into_iter().chain(bots).collect();
        }
        let bots = self.teammates(chat).map(|b| Called::Bot { id: b.id.clone(), name: b.name.clone() }).collect();
        self.store.bots.sorted(bots, |c: &Called| if let Called::Bot { id, .. } = c { id } else { "" })
    }

    /// Who to offer for the `@` word being written in `chat`.
    fn names_offered(&mut self, chat: &str, window: &Window, cx: &App) -> Option<Vec<Called>> {
        let input = self.bots.talks.get(chat)?.input.read(cx);
        let text = input.value();
        let picked = |at: usize| input.tokens().iter().any(|t| t.range().start == at);
        let word = naming(&text[..input.cursor()]).filter(|(at, _)| !picked(*at) && input.focus_handle(cx).is_focused(window));
        let Some((at, word)) = word else {
            self.bots.naming = Naming::default();
            return None;
        };
        let found = offered(self.callable(chat), word);
        self.bots.naming.shows(at, found.len()).then_some(found)
    }

    fn shut_names(&mut self, chat: &str, cx: &mut Context<Self>) {
        let input = self.bots.talks.get(chat).map(|t| t.input.read(cx));
        self.bots.naming.shut = input.and_then(|s| naming(&s.value()[..s.cursor()]).map(|(at, _)| at));
        cx.notify();
    }

    fn names_menu(&self, chat: &str, found: &[Called], cx: &mut Context<Self>) -> Div {
        let at = self.bots.naming.at;
        let group = self.agents.bots.group(chat);
        let rows = found.iter().enumerate().map(|(i, called)| {
            let (face, name, about) = match (called, group) {
                (Called::Everyone, Some(g)) => (self.group_face(g, 22.), i18n::t("Everyone").to_string(), "All of them answer"),
                (Called::Everyone, None) => (div(), String::new(), ""),
                (Called::Bot { id, name }, _) => {
                    let looks = match group {
                        Some(g) => self.looks_in(g, id),
                        None => self.agents.bots.get(id).map_or(Looks::named("", ""), Looks::of),
                    };
                    (face(looks, 22.), name.clone(), if group.is_some_and(|g| g.lead == *id) { "Lead" } else { "Bot" })
                }
            };
            let (chat, called) = (chat.to_string(), called.clone());
            ui::control(div().id(("bot-name", i)))
                .h(px(34.))
                .flex_none()
                .px(px(8.))
                .flex()
                .items_center()
                .gap(px(9.))
                .rounded(px(10.))
                .cursor_pointer()
                .text_size(px(14.))
                .when(i == at, |d| d.bg(FILL_2))
                .when(i != at, |d| d.hover(|s| s.bg(FILL_1)))
                .child(div().flex_none().child(face))
                .child(div().flex_1().min_w_0().truncate().text_color(TEXT).child(name))
                .child(div().flex_none().text_color(TEXT_3).child(i18n::t(about)))
                .on_click(cx.listener(move |this, _: &ClickEvent, window, cx| this.pick_name(&chat, &called, window, cx)))
        });
        let rows: Vec<_> = rows.collect();
        let own = chat.to_string();
        let menu = ui::pop(div())
            .id("bot-names")
            .track_scroll(&self.bots.naming.scroll)
            .w(px(360.))
            .max_w_full()
            .max_h(px(330.))
            .overflow_y_scroll()
            .occlude()
            .rounded(px(16.))
            .p(px(6.))
            .flex()
            .flex_col()
            .children(rows)
            .on_mouse_down_out(cx.listener(move |this, _: &MouseDownEvent, _, cx| this.shut_names(&own, cx)));
        div().absolute().bottom(relative(1.)).left_0().right_0().mb(px(8.)).child(menu)
    }

    fn naming_keys(&self, d: Div, chat: &str, cx: &mut Context<Self>) -> Div {
        let on = |act: fn(&mut Self, &str, Vec<Called>, &mut Window, &mut Context<Self>)| {
            let chat = chat.to_string();
            move |this: &mut Self, window: &mut Window, cx: &mut Context<Self>| {
                if let Some(found) = this.names_offered(&chat, window, cx) {
                    cx.stop_propagation();
                    act(this, &chat, found, window, cx);
                    cx.notify();
                }
            }
        };
        let up = on(|this, _, found, _, _| this.bots.naming.step(-1, found.len()));
        let down = on(|this, _, found, _, _| this.bots.naming.step(1, found.len()));
        let pick = on(|this, chat, found, window, cx| this.pick_name(chat, &found[this.bots.naming.at], window, cx));
        let shut = on(|this, chat, _, _, cx| this.shut_names(chat, cx));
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

    /// Writes the name of `called` in the box of `chat`, in place of what was written of it.
    fn pick_name(&mut self, chat: &str, called: &Called, window: &mut Window, cx: &mut Context<Self>) {
        let input = self.talk(chat, window, cx).input.clone();
        let written = format!("@{}", called.name());
        let token = name_token(&written, self::called(&written, &self.names_in(chat)));
        input.update(cx, |s, cx| {
            if let Some((text, cursor)) = put(&s.value(), s.cursor(), called.name()) {
                let at = cursor - written.len() - 1;
                s.set_value(kept_pills(&s.content(), text, Some((at, token))), window, cx);
                let cursor = s.text().offset_to_position(cursor);
                s.set_cursor_position(cursor, window, cx);
            }
            s.focus(window, cx);
        });
        self.bots.naming = Naming::default();
        cx.notify();
    }
}

#[cfg(test)]
mod tests {
    use super::{Called, Looks, Naming, names_to_mark, offered, put};

    fn bots(names: &[&str]) -> Vec<Called> {
        names.iter().map(|n| Called::Bot { id: n.to_string(), name: n.to_string() }).collect()
    }

    fn found(all: &[Called], word: &str) -> Vec<String> {
        offered(all.to_vec(), word).iter().map(|c| c.name().to_string()).collect()
    }

    #[test]
    fn an_at_offers_everyone_and_then_the_names_it_begins() {
        let all: Vec<Called> = [Called::Everyone].into_iter().chain(bots(&["Scout", "Sếp Tổng", "Eve"])).collect();
        assert_eq!(found(&all, ""), ["all", "Scout", "Sếp Tổng", "Eve"]);
        assert_eq!(found(&all, "s"), ["Scout", "Sếp Tổng"]);
        assert_eq!(found(&all, "SẾ"), ["Sếp Tổng"]);
        assert_eq!(found(&all, "eve"), ["all", "Eve"]);
        assert!(found(&all, "x").is_empty());
    }

    #[test]
    fn a_later_word_of_a_name_finds_it_too_under_those_it_begins() {
        let all = bots(&["Scout Senpai", "Senior QA", "Designer"]);
        assert_eq!(found(&all, "sen"), ["Senior QA", "Scout Senpai"]);
        assert!(found(&all, "out").is_empty());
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
        let mut list = Naming { shut: Some(4), ..Naming::default() };
        assert!(!list.shows(4, 3));
        assert!(list.shows(9, 3));
    }

    #[test]
    fn a_name_shows_as_its_bot_once_it_is_written_out() {
        let names = [("Tally", Looks::named("cloud", "green")), ("Tally Ho", Looks::named("circle", "blue"))];
        let marked = |text: &str, cursor| -> Vec<(String, String)> {
            names_to_mark(text, cursor, &names).iter().map(|(r, t)| (text[r.clone()].to_string(), t.id().to_string())).collect()
        };
        assert!(marked("ask @Tally", Some(10)).is_empty());
        assert_eq!(marked("ask @Tally ", Some(11)), [("@Tally".to_string(), "name:cloud:green".to_string())]);
        assert_eq!(marked("@tally ho and @all", None), [("@tally ho".to_string(), "name:circle:blue".to_string()), ("@all".into(), "name:".into())]);
        assert!(names_to_mark("@all", None, &[]).is_empty());
    }

    #[test]
    fn a_picked_name_takes_the_place_of_the_word_and_leaves_the_rest() {
        assert_eq!(put("hey @sc", 7, "Scout"), Some(("hey @Scout ".into(), 11)));
        assert_eq!(put("@ look", 1, "all"), Some(("@all look".into(), 5)));
        assert_eq!(put("no name", 7, "Scout"), None);
    }
}
