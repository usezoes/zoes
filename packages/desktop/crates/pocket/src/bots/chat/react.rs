//! The emoji on a bubble: the ones it has at its upper corner, and the few to pick from at once.

use super::Desktop;
use super::notch::{CHIP, IN, OVER, Pop, popped};
use crate::bots::group::joined;
use crate::bots::menu::Menu;
use crate::bots::menu_message;
use agents::bot_chat::{Message, Reacted};
use agents::bots::Verb;
use agents::groups::GroupVerb;
use gpui_kit::component::tooltip::Tooltip;
use gpui_kit::prelude::FluentBuilder as _;
use gpui_kit::*;
use theme::*;

/// The emoji offered before the button to all of them.
const QUICK: [&str; 5] = ["❤️", "👍", "👎", "😂", "🎉"];
const QUICK_CELL: f32 = 38.;

/// The width of what `quick_emoji` draws.
pub(in crate::bots) const QUICK_W: f32 = QUICK_CELL * (QUICK.len() + 1) as f32;

impl Desktop {
    /// The button that offers the emoji for `m`, a message of the bot or group `of`.
    pub(super) fn react_button(&self, of: &str, m: &Message, right: bool, cx: &mut Context<Self>) -> Div {
        let button = ui::icon_button_sized(SharedString::from(format!("react-{}", m.id)), "smile", 24., TEXT_3)
            .tooltip(|window, cx| Tooltip::new(i18n::t("React")).build(window, cx));
        self.hang_bot_menu(reacting(of, m), button, 28., right, cx).flex_none()
    }

    /// Whether the emoji for `m` are open at its button.
    pub(super) fn is_reacting(&self, of: &str, m: &Message) -> bool {
        self.bots.menu_at.is_none() && self.bots.menu.as_ref().is_some_and(|menu| menu.home() == reacting(of, m))
    }

    /// The emoji on `m` in `chat`, over the outer upper corner of its bubble: the left one for the user's, `mine`.
    pub(super) fn reacted(&self, chat: &str, of: &str, m: &Message, mine: bool, cx: &mut Context<Self>) -> Option<Div> {
        if m.reactions.is_empty() {
            return None;
        }
        let chips = m.reacted().into_iter().map(|r| {
            let pop = self.pop(chat, m, &r.emoji);
            self.chip(of, m, r, pop, cx)
        });
        let row = div().absolute().top(px(-OVER)).flex().gap(px(3.)).children(chips.collect::<Vec<_>>());
        Some(if mine { row.right(relative(1.)).mr(px(-IN)).flex_row_reverse() } else { row.left(relative(1.)).ml(px(-IN)) })
    }

    /// `emoji` on `m` in `chat` while it comes in.
    pub(super) fn pop(&self, chat: &str, m: &Message, emoji: &str) -> Option<Pop> {
        self.bots.talks.get(chat)?.pops.of(&m.id, emoji)
    }

    fn chip(&self, of: &str, m: &Message, r: Reacted, pop: Option<Pop>, cx: &mut Context<Self>) -> Stateful<Div> {
        let bots = r.by.iter().filter_map(|by| self.bot_named(of, by));
        let who = joined(&r.mine.then(|| i18n::t("You").to_string()).into_iter().chain(bots).collect::<Vec<_>>());
        let (of, id, count) = (of.to_string(), m.id.clone(), r.by.len());
        let key = format!("reacted-{}-{}", m.id, r.emoji);
        let emoji = if r.mine { String::new() } else { r.emoji.clone() };
        let draw = move |size: f32, on: f32| {
            let count = (count > 1).then(|| div().text_size(px(11.5 * size)).text_color(TEXT_2).child(count.to_string()));
            let chip = div()
                .opacity(on)
                .h(px(CHIP * size))
                .min_w(px(CHIP * size))
                .when(count.is_some(), |d| d.px(px(8. * size)))
                .flex()
                .flex_none()
                .items_center()
                .justify_center()
                .gap(px(4. * size))
                .rounded_full()
                .border(px(0.5))
                .border_color(SEPARATOR_STRONG)
                .bg(POPOVER)
                .text_size(px(14. * size))
                .line_height(px(18. * size))
                .child(r.emoji.clone())
                .children(count);
            div().h(px(CHIP)).min_w(px(CHIP)).flex().items_center().justify_center().child(chip)
        };
        div()
            .id(SharedString::from(key.clone()))
            .flex_none()
            .cursor_pointer()
            .child(popped(key, pop, cx.reduce_motion(), draw))
            .tooltip(move |window, cx| Tooltip::new(who.clone()).build(window, cx))
            .on_click(cx.listener(move |this, _: &ClickEvent, _, cx| {
                this.react(&of, id.clone(), emoji.clone(), cx);
            }))
    }

    fn react(&self, of: &str, message_id: String, emoji: String, cx: &mut Context<Self>) {
        if self.agents.bots.group(of).is_some() {
            self.ask_group(of, GroupVerb::React { message_id, emoji }, cx);
        } else {
            self.ask_bot(of, Verb::React { message_id, emoji }, cx);
        }
    }

    /// A few emoji for the message `id` of the bot or group `of`, and the button to all of them.
    pub(in crate::bots) fn quick_emoji(&self, of: &str, id: &str, cx: &mut Context<Self>) -> Div {
        let (home, message) = (of.to_string(), id.to_string());
        let all = cell("pick-more".into(), QUICK_CELL)
            .child(icon("smile-plus", 18., TEXT_2))
            .tooltip(|window, cx| Tooltip::new(i18n::t("More emoji")).build(window, cx))
            .on_click(cx.listener(move |this, _: &ClickEvent, window, cx| this.open_emoji(&home, &message, window, cx)));
        let quick: Vec<_> = QUICK.iter().map(|e| self.pick(of, id, e, QUICK_CELL, cx)).collect();
        div().flex().flex_none().children(quick).child(all)
    }

    /// Puts `emoji` on the message `id` of the bot or group `of`, or takes it off when it is the one the user has there.
    pub(super) fn pick(&self, of: &str, id: &str, emoji: &'static str, size: f32, cx: &mut Context<Self>) -> Stateful<Div> {
        let on = menu_message(&self.agents, of, id).and_then(Message::my_reaction) == Some(emoji);
        let (of, id) = (of.to_string(), id.to_string());
        emoji_cell(emoji, size, on).on_click(cx.listener(move |this, _: &ClickEvent, window, cx| {
            this.shut_emoji(window, cx);
            let emoji = if on { String::new() } else { emoji.to_string() };
            this.react(&of, id.clone(), emoji, cx);
        }))
    }
}

/// `emoji` to pick, `on` when it is the one there is.
pub(super) fn emoji_cell(emoji: &'static str, size: f32, on: bool) -> Stateful<Div> {
    cell(format!("pick-{emoji}").into(), size).text_size(px(size * 0.58)).when(on, |d| d.bg(FILL_2)).child(emoji)
}

fn cell(id: SharedString, size: f32) -> Stateful<Div> {
    div().id(id).size(px(size)).flex().flex_none().items_center().justify_center().rounded(px(9.)).cursor_pointer().hover(|s| s.bg(FILL_2))
}

fn reacting(of: &str, m: &Message) -> Menu {
    Menu::React { of: of.into(), message: m.id.clone() }
}
