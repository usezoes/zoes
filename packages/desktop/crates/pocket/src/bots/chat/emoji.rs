//! Every emoji a message can be given, by what they are of, or those a search finds.

use super::Desktop;
use super::react::emoji_cell;
use crate::bots::dialog::Dialog;
use crate::bots::folders::plain_row;
use crate::bots::menu::Menu;
use emojis::{Group, UnicodeVersion};
use gpui_kit::component::input::{Escape, Input, InputEvent, InputState};
use gpui_kit::component::scroll::ScrollableElement as _;
use gpui_kit::*;
use std::ops::Range;
use std::rc::Rc;
use theme::*;

const ACROSS: usize = 8;
const CELL: f32 = 32.;
const PAD: f32 = 10.;
/// How tall the list gets.
const TALL: f32 = 290.;
pub(in crate::bots) const EMOJI_W: f32 = CELL * ACROSS as f32 + 2. * PAD;

const SECTIONS: [(&str, &[Group]); 8] = [
    ("Smileys & People", &[Group::SmileysAndEmotion, Group::PeopleAndBody]),
    ("Animals & Nature", &[Group::AnimalsAndNature]),
    ("Food & Drink", &[Group::FoodAndDrink]),
    ("Activities", &[Group::Activities]),
    ("Travel & Places", &[Group::TravelAndPlaces]),
    ("Objects", &[Group::Objects]),
    ("Symbols", &[Group::Symbols]),
    ("Flags", &[Group::Flags]),
];

/// The newest emoji the fonts of the systems Zoes runs on can be counted on to have.
const NEWEST: UnicodeVersion = UnicodeVersion::new(15, 0);

pub(in crate::bots) struct Emoji {
    input: Entity<InputState>,
    scroll: UniformListScrollHandle,
    lines: Rc<[Line]>,
}

#[derive(Debug, PartialEq)]
enum Line {
    Title(&'static str),
    Emoji(Vec<&'static str>),
}

/// All emoji under their titles, or those whose name has each of `words`.
fn lines(words: &str) -> Vec<Line> {
    let words = words.to_lowercase();
    let named = |e: &emojis::Emoji| words.split_whitespace().all(|w| e.name().to_lowercase().contains(w) || e.shortcodes().any(|s| s.contains(w)));
    let of = |groups: &'static [Group]| {
        let all = groups.iter().flat_map(|g| g.emojis());
        all.filter(|e| e.unicode_version() <= NEWEST && named(e)).map(|e| e.as_str()).collect::<Vec<_>>()
    };
    let rows = |emoji: Vec<&'static str>| emoji.chunks(ACROSS).map(|c| Line::Emoji(c.to_vec())).collect::<Vec<_>>();
    if words.trim().is_empty() {
        return SECTIONS.into_iter().flat_map(|(title, groups)| std::iter::once(Line::Title(title)).chain(rows(of(groups)))).collect();
    }
    rows(SECTIONS.into_iter().flat_map(|(_, groups)| of(groups)).collect())
}

impl Emoji {
    pub(in crate::bots) fn new(window: &mut Window, cx: &mut Context<Desktop>) -> (Self, Subscription) {
        let input = cx.new(|cx| InputState::new(window, cx).placeholder(i18n::t("Search emoji")));
        let sub = cx.subscribe(&input, |this, input, ev: &InputEvent, cx| {
            if let InputEvent::Change = ev {
                let words = input.read(cx).value();
                this.bots.emoji.show(&words);
                cx.notify();
            }
        });
        (Self { input, scroll: UniformListScrollHandle::new(), lines: Rc::new([]) }, sub)
    }

    fn show(&mut self, words: &str) {
        self.lines = lines(words).into();
        self.scroll.scroll_to_item(0, ScrollStrategy::Top);
    }
}

impl Desktop {
    /// Shows all emoji for `message` of the bot or group `of`, where the menu open is.
    pub(super) fn open_emoji(&mut self, of: &str, message: &str, window: &mut Window, cx: &mut Context<Self>) {
        self.bots.menu = Some(Menu::Emoji { of: of.into(), message: message.into() });
        self.all_emoji(window, cx);
        cx.notify();
    }

    /// Has the search of all emoji find them all again, and take the keys.
    pub(in crate::bots) fn all_emoji(&mut self, window: &mut Window, cx: &mut Context<Self>) {
        self.bots.emoji.show("");
        self.bots.emoji.input.clone().update(cx, |s, cx| {
            s.set_value("", window, cx);
            s.focus(window, cx);
        });
    }

    /// Shuts the menu the emoji are in. The keys go back to where they were when the search had them.
    pub(in crate::bots) fn shut_emoji(&mut self, window: &mut Window, cx: &mut Context<Self>) {
        match self.bots.menu.take() {
            Some(Menu::Emoji { .. }) => self.focus_bot_body(window, cx),
            Some(Menu::FolderIcon) => self.bots.fields.name.update(cx, |s, cx| s.focus(window, cx)),
            _ => {}
        }
        cx.notify();
    }

    /// All emoji for what `menu` is of.
    pub(in crate::bots) fn emoji_view(&self, menu: &Menu, cx: &mut Context<Self>) -> Stateful<Div> {
        let emoji = &self.bots.emoji;
        let field = div()
            .h(px(42.))
            .flex_none()
            .px(px(13.))
            .flex()
            .items_center()
            .gap(px(9.))
            .border_b(px(0.5))
            .border_color(SEPARATOR_STRONG)
            .child(icon("search", 15., TEXT_3))
            .child(div().flex_1().min_w_0().child(Input::new(&emoji.input).appearance(false).p_0().text_size(px(14.))));
        let list = if emoji.lines.is_empty() {
            let words = emoji.input.read(cx).value();
            div().px(px(13.)).py(px(14.)).text_size(px(13.)).text_color(TEXT_3).child(i18n::tf("No emoji for “{}”.", &[words.trim()]))
        } else {
            let menu = menu.clone();
            let draw = cx.processor(move |this, range: Range<usize>, _, cx| this.emoji_lines(&menu, range, cx));
            let list = uniform_list("emoji", emoji.lines.len(), draw).track_scroll(&emoji.scroll).size_full();
            let tall = (emoji.lines.len() as f32 * CELL).min(TALL);
            div().relative().my(px(6.)).h(px(tall)).child(list).vertical_scrollbar(&emoji.scroll)
        };
        let plain = match &self.bots.dialog {
            Some(Dialog::Folder { icon, color, .. }) if *menu == Menu::FolderIcon && !icon.is_empty() => {
                Some(div().p(px(5.)).border_t(px(0.5)).border_color(SEPARATOR_STRONG).child(plain_row(color, cx)))
            }
            _ => None,
        };
        ui::pop(div())
            .id("emoji-view")
            .w(px(EMOJI_W))
            .occlude()
            .flex()
            .flex_col()
            .text_color(TEXT)
            .child(field)
            .child(list)
            .children(plain)
            .capture_action(cx.listener(|this, _: &Escape, window, cx| {
                cx.stop_propagation();
                this.shut_emoji(window, cx);
            }))
            .on_mouse_down_out(cx.listener(|this, _: &MouseDownEvent, window, cx| {
                if this.bots.menu == Some(Menu::FolderIcon) {
                    return this.shut_emoji(window, cx);
                }
                this.bots.menu = None;
                cx.notify();
            }))
    }

    fn emoji_cell(&self, menu: &Menu, emoji: &'static str, cx: &mut Context<Self>) -> Option<Stateful<Div>> {
        match menu {
            Menu::Emoji { of, message } => Some(self.pick(of, message, emoji, CELL, cx)),
            Menu::FolderIcon => {
                let on = matches!(&self.bots.dialog, Some(Dialog::Folder { icon, .. }) if icon == emoji);
                let set = move |this: &mut Self, _: &ClickEvent, window: &mut Window, cx: &mut Context<Self>| {
                    this.set_folder(|icon, _| *icon = emoji.into());
                    this.shut_emoji(window, cx);
                };
                Some(emoji_cell(emoji, CELL, on).on_click(cx.listener(set)))
            }
            _ => None,
        }
    }

    fn emoji_lines(&self, menu: &Menu, range: Range<usize>, cx: &mut Context<Self>) -> Vec<Div> {
        let lines = self.bots.emoji.lines.clone();
        let row = |line: &Line| {
            let row = div().w_full().h(px(CELL)).px(px(PAD)).flex().items_center();
            match line {
                Line::Title(title) => row.child(div().px(px(5.)).text_size(px(12.)).font_weight(FontWeight::MEDIUM).text_color(TEXT_3).child(i18n::t(title))),
                Line::Emoji(emoji) => row.children(emoji.iter().filter_map(|e| self.emoji_cell(menu, e, cx)).collect::<Vec<_>>()),
            }
        };
        lines.get(range).unwrap_or_default().iter().map(row).collect()
    }
}

#[cfg(test)]
mod tests {
    use super::{ACROSS, Line, SECTIONS, lines};

    fn found(words: &str) -> Vec<&'static str> {
        lines(words).into_iter().flat_map(|l| if let Line::Emoji(e) = l { e } else { panic!("a title among what was found") }).collect()
    }

    #[test]
    fn every_kind_of_emoji_stands_under_its_title() {
        let all = lines(" ");
        let titles: Vec<_> = all.iter().filter_map(|l| if let Line::Title(t) = l { Some(*t) } else { None }).collect();
        assert_eq!(titles, SECTIONS.map(|(t, _)| t));
        assert_eq!(all[0], Line::Title("Smileys & People"));
        assert!(matches!(&all[1], Line::Emoji(e) if e.len() == ACROSS && e[0] == "😀"));
    }

    #[test]
    fn a_search_finds_emoji_by_each_word_of_their_name_in_any_case() {
        assert!(found("Red HEART").contains(&"❤️") && !found("red heart").contains(&"💙"));
        assert!(found("tada").contains(&"🎉"), "by the name GitHub has for it");
        assert_eq!(found("no such emoji"), Vec::<&str>::new());
    }
}
