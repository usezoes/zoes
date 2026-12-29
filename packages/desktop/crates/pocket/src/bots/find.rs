//! The popover that searches the chat on screen, and lists its pinned messages until something is searched for.

use super::Desktop;
use super::face::{Looks, face};
use super::menu::Menu;
use super::outbox::Away;
use crate::util::{ago, now_ms};
use agents::bot_chat::{From, Message, one_line};
use agents::bots::Page;
use gpui_kit::component::input::{Enter, Escape, Input, InputEvent, InputState, MoveDown, MoveUp};
use gpui_kit::component::tooltip::Tooltip;
use gpui_kit::prelude::FluentBuilder as _;
use gpui_kit::*;
use std::ops::Range;
use theme::*;

const WIDE: f32 = 420.;
/// How many messages it lists.
const MOST: u32 = 50;
/// How much of a message shows before what was found in it, in characters.
const LEAD: usize = 40;

pub(super) struct Find {
    pub(super) input: Entity<InputState>,
    list: Hits,
}

#[derive(Default)]
struct Hits {
    /// The search the list waits for; the answer to an earlier one is dropped.
    run: u64,
    /// What was searched for, and what was found, newest first; `None` until the first answer.
    found: Option<(String, Vec<Message>)>,
    /// Whether there were more than are listed.
    more: bool,
    /// The one that is picked with a key.
    at: usize,
}

impl Find {
    pub(super) fn new(window: &mut Window, cx: &mut Context<Desktop>) -> (Self, Subscription) {
        let input = cx.new(|cx| InputState::new(window, cx).placeholder(i18n::t("Search this chat")));
        let sub = cx.subscribe(&input, |this, _, ev: &InputEvent, cx| {
            if let InputEvent::Change = ev {
                this.ask_find(cx);
            }
        });
        (Self { input, list: Hits::default() }, sub)
    }
}

impl Hits {
    /// Takes the answer to the search `run`; false for one that was given up.
    fn take(&mut self, run: u64, words: String, mut messages: Vec<Message>, older: bool) -> bool {
        if run != self.run {
            return false;
        }
        messages.reverse();
        if words.is_empty() {
            messages.sort_by_key(|m| std::cmp::Reverse(m.pinned_at));
        }
        (self.found, self.more, self.at) = (Some((words, messages)), older, 0);
        true
    }

    fn step(&mut self, by: isize) {
        let rows = self.found.as_ref().map_or(0, |(_, m)| m.len());
        if rows > 0 {
            self.at = (self.at as isize + by).rem_euclid(rows as isize) as usize;
        }
    }
}

/// `text` in a line from a little before `words` in it, and where they are in that.
fn excerpt(text: &str, words: &str) -> (String, Option<Range<usize>>) {
    let text = one_line(text);
    let Some(hit) = matched(&text, words) else { return (text, None) };
    let from = text[..hit.start].char_indices().rev().nth(LEAD).map(|(i, _)| i);
    // Start on a whole word.
    let from = from.map(|i| text[i..hit.start].find(' ').map_or(i, |space| i + space + 1));
    match from {
        None => (text, Some(hit)),
        Some(from) => {
            let cut = '…'.len_utf8();
            (format!("…{}", &text[from..]), Some(hit.start - from + cut..hit.end - from + cut))
        }
    }
}

/// Where `words` are first in `text`, in any case.
fn matched(text: &str, words: &str) -> Option<Range<usize>> {
    let words: Vec<char> = one_line(words).chars().flat_map(char::to_lowercase).collect();
    if words.is_empty() {
        return None;
    }
    text.char_indices().find_map(|(start, _)| {
        let mut left = words.as_slice();
        for (i, c) in text[start..].char_indices() {
            for low in c.to_lowercase() {
                left = left.strip_prefix(&[low])?;
                if left.is_empty() {
                    return Some(start..start + i + c.len_utf8());
                }
            }
        }
        None
    })
}

impl Desktop {
    /// The button of the popover over the chat on screen, with the popover while it is open.
    pub(super) fn find_button(&self, cx: &mut Context<Self>) -> AnyElement {
        let open = self.bots.menu == Some(Menu::Find);
        let button = ui::icon_button_sized("bot-find", "search", 24., TEXT_2)
            .when(open, |d| d.bg(FILL_3))
            .when(!open, |d| d.tooltip(|window, cx| Tooltip::new(ui::os_keys(i18n::t("Search and pinned messages (⌘F)"))).build(window, cx)));
        let trigger = ui::popover_trigger(button, open, cx.listener(|this, _: &MouseDownEvent, window, cx| _ = this.open_find(window, cx)));
        div().relative().flex_none().child(trigger).children(open.then(|| ui::dropdown_right(30., self.find_view(cx)))).into_any_element()
    }

    /// Opens the search of the chat on screen; false when none is.
    pub(crate) fn open_find(&mut self, window: &mut Window, cx: &mut Context<Self>) -> bool {
        if !self.chat_shows() || self.bot_body_chat().is_none() {
            return false;
        }
        self.close_menus(cx);
        (self.bots.menu, self.bots.menu_at) = (Some(Menu::Find), None);
        self.bots.find.list.found = None;
        self.bots.find.input.clone().update(cx, |s, cx| {
            s.set_value("", window, cx);
            s.focus(window, cx);
        });
        self.ask_find(cx);
        true
    }

    fn shut_find(&mut self, window: &mut Window, cx: &mut Context<Self>) {
        self.bots.menu = None;
        self.focus_bot_body(window, cx);
    }

    fn ask_find(&mut self, cx: &mut Context<Self>) {
        cx.notify();
        let Some(chat) = self.bot_body_chat().filter(|_| self.bots.menu == Some(Menu::Find)) else { return };
        if self.away(&chat) == Some(Away::Offline) {
            return;
        }
        let find = &mut self.bots.find;
        find.list.run += 1;
        let words = find.input.read(cx).value().trim().to_string();
        let page = Page { pinned: words.is_empty(), words, limit: Some(MOST), search: Some(find.list.run), ..Page::default() };
        self.request_page(&chat, page);
    }

    pub(super) fn found(&mut self, run: u64, messages: Vec<Message>, older: bool, cx: &mut Context<Self>) {
        let words = self.bots.find.input.read(cx).value().trim().to_string();
        if self.bots.find.list.take(run, words, messages, older) {
            cx.notify();
        }
    }

    fn pick_found(&mut self, at: usize, window: &mut Window, cx: &mut Context<Self>) {
        let Some(id) = self.bots.find.list.found.as_ref().and_then(|(_, m)| m.get(at)).map(|m| m.id.clone()) else { return };
        let Some(chat) = self.bot_body_chat() else { return };
        self.shut_find(window, cx);
        self.go_to_message(&chat, &id, cx);
    }

    fn find_view(&self, cx: &mut Context<Self>) -> AnyElement {
        let chat = self.bot_body_chat().unwrap_or_default();
        let note = |text: String| div().px(px(12.)).py(px(14.)).text_size(px(13.)).line_height(px(19.)).text_color(TEXT_3).child(text).into_any_element();
        let find = &self.bots.find;
        let list = match &find.list.found {
            _ if self.away(&chat) == Some(Away::Offline) => note(i18n::tf("{} is offline, so this chat can't be searched.", &[&self.bot_host_name(&chat)])),
            None => note(i18n::t("Reading…").into()),
            Some((words, found)) if found.is_empty() && words.is_empty() => {
                note(i18n::t("Search what was said here. Messages you pin show up in this list.").into())
            }
            Some((words, found)) if found.is_empty() => note(i18n::tf("Nothing here says “{}”.", &[words])),
            Some((words, found)) => {
                let rows = found.iter().enumerate().map(|(i, m)| self.found_row(&chat, i, m, words, cx));
                let title = words.is_empty().then(|| ui::menu_label("Pinned"));
                let more = find.list.more.then(|| {
                    div().px(px(10.)).py(px(8.)).text_size(px(12.)).text_color(TEXT_4).child(i18n::tf("Only the newest {} are listed.", &[&MOST.to_string()]))
                });
                let list = div().id("bot-found").max_h(px(420.)).overflow_y_scroll().p(px(5.)).flex().flex_col();
                list.children(title).children(rows).children(more).into_any_element()
            }
        };
        let field = div()
            .h(px(42.))
            .px(px(13.))
            .flex()
            .items_center()
            .gap(px(9.))
            .border_b(px(0.5))
            .border_color(SEPARATOR_STRONG)
            .child(icon("search", 15., TEXT_3))
            .child(div().flex_1().min_w_0().child(Input::new(&find.input).appearance(false).p_0().text_size(px(14.))));
        // Solid: in the dark, the white bubbles and images under it would shine through.
        ui::pop(div())
            .bg(POPOVER)
            .id("bot-find-view")
            .w(px(WIDE))
            .occlude()
            .flex()
            .flex_col()
            .child(field)
            .child(list)
            .capture_action(cx.listener(|this, _: &MoveUp, _, cx| this.step_found(-1, cx)))
            .capture_action(cx.listener(|this, _: &MoveDown, _, cx| this.step_found(1, cx)))
            .capture_action(cx.listener(|this, _: &Enter, window, cx| {
                cx.stop_propagation();
                this.pick_found(this.bots.find.list.at, window, cx);
            }))
            .capture_action(cx.listener(|this, _: &Escape, window, cx| {
                cx.stop_propagation();
                this.shut_find(window, cx);
            }))
            .on_mouse_down_out(cx.listener(|this, _: &MouseDownEvent, _, cx| {
                this.bots.menu = None;
                cx.notify();
            }))
            .into_any_element()
    }

    fn step_found(&mut self, by: isize, cx: &mut Context<Self>) {
        cx.stop_propagation();
        self.bots.find.list.step(by);
        cx.notify();
    }

    fn found_row(&self, chat: &str, i: usize, m: &Message, words: &str, cx: &mut Context<Self>) -> Stateful<Div> {
        let mine = m.from == From::User;
        let bot = match m.author.as_str() {
            "" => self.talk_of(chat).map(|(bot, _)| bot.id).unwrap_or_default(),
            author => author.to_string(),
        };
        let name = if mine { i18n::t("You").to_string() } else { self.bot_named(chat, &bot).unwrap_or_default() };
        let looks = self.agents.bots.get(&bot).map(Looks::of).filter(|_| !mine);
        let when = if m.queued { i18n::t("Not sent yet").to_string() } else { ago(m.at, now_ms()) };
        let (text, hit) = excerpt(&if m.text.is_empty() { m.gist() } else { m.text.clone() }, words);
        let text = if text.is_empty() { i18n::t("Image").to_string() } else { text };
        let lit = HighlightStyle { color: Some(TEXT.into()), font_weight: Some(FontWeight::SEMIBOLD), ..Default::default() };
        let text = StyledText::new(text).with_highlights(hit.map(|hit| (hit, lit)));
        let head = div()
            .flex()
            .items_center()
            .gap(px(6.))
            .children(looks.map(|l| face(l, 16.)))
            .child(div().min_w_0().truncate().font_weight(FontWeight::MEDIUM).text_color(TEXT).child(name))
            .child(div().flex_none().text_size(px(12.)).text_color(TEXT_4).child(when));
        let thumb =
            m.images.first().map(|key| img(self.bots.pictures.read(cx).source(key)).size(px(40.)).flex_none().rounded(px(8.)).object_fit(ObjectFit::Cover));
        let at = self.bots.find.list.at == i;
        ui::control(div().id(("bot-found", i)))
            .flex_none()
            .px(px(10.))
            .py(px(8.))
            .flex()
            .items_center()
            .gap(px(10.))
            .rounded(px(9.))
            .cursor_pointer()
            .text_size(px(13.))
            .line_height(px(18.))
            .when(at, |d| d.bg(FILL_2))
            .when(!at, |d| d.hover(|s| s.bg(FILL_1)))
            .child(div().flex_1().min_w_0().child(head).child(div().mt(px(1.)).line_clamp(2).text_ellipsis().text_color(TEXT_2).child(text)))
            .children(thumb)
            .on_click(cx.listener(move |this, _: &ClickEvent, window, cx| this.pick_found(i, window, cx)))
    }
}

#[cfg(test)]
mod tests {
    use super::{Hits, Message, excerpt, matched};

    #[test]
    fn a_given_up_search_is_dropped_and_pins_are_listed_by_when_they_were_pinned() {
        let said = |id: &str, pinned_at: i64| Message { id: id.into(), pinned_at, ..Message::default() };
        let mut hits = Hits { run: 2, ..Hits::default() };
        assert!(!hits.take(1, "x".into(), vec![said("old", 0)], false) && hits.found.is_none());
        assert!(hits.take(2, String::new(), vec![said("a", 9), said("b", 5), said("c", 7)], false));
        let ids = |h: &Hits| h.found.as_ref().unwrap().1.iter().map(|m| m.id.clone()).collect::<Vec<_>>();
        assert_eq!(ids(&hits), ["a", "c", "b"]);
        hits.step(-1);
        assert_eq!(hits.at, 2, "up from the first is the last");
        assert!(hits.take(2, "x".into(), vec![said("a", 0), said("b", 0)], false));
        assert_eq!((ids(&hits), hits.at), (vec!["b".to_string(), "a".to_string()], 0));
    }

    #[test]
    fn words_are_found_in_any_case_and_marked_whole() {
        assert_eq!(matched("Dark Crash", "crash"), Some(5..10));
        assert_eq!(matched("Sếp TỔNG nói", "tổng"), Some("Sếp ".len().."Sếp TỔNG".len()));
        assert_eq!(matched("aab", "ab"), Some(1..3), "a start that fails is no end to the search");
        assert_eq!((matched("abc", "x"), matched("abc", " ")), (None, None));
    }

    #[test]
    fn a_long_message_is_cut_before_the_words_found_in_it() {
        let text = format!("{} the crash\nis fixed", "word ".repeat(40));
        let (shown, hit) = excerpt(&text, "crash");
        assert!(shown.starts_with("…word ") && shown.ends_with("the crash is fixed"));
        assert_eq!(&shown[hit.unwrap()], "crash");
        assert_eq!(excerpt("a\n b", ""), ("a b".into(), None));
    }
}
