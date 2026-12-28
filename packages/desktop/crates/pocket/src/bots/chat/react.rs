//! The emoji on a bubble: the ones it has at its lower edge, and the ones to pick from.

use super::Desktop;
use crate::bots::group::joined;
use crate::bots::menu::Menu;
use crate::bots::menu_message;
use agents::bot_chat::{Message, REACTIONS, Reacted};
use agents::bots::Verb;
use agents::groups::GroupVerb;
use gpui_kit::component::tooltip::Tooltip;
use gpui_kit::prelude::FluentBuilder as _;
use gpui_kit::*;
use theme::*;

/// How far the chips lie over the bubble they are on.
const LAP: f32 = 7.;
const CHIP: f32 = 24.;
/// How much lower than its bubble a message with emoji ends.
pub(in crate::bots) const HANGS: f32 = CHIP - LAP;
/// How many emoji the picker shows beside each other, and how big each one's button is.
const ACROSS: usize = 7;
const PICK: f32 = 32.;

/// The picker's width without its padding.
pub(in crate::bots) const PICKER: f32 = PICK * ACROSS as f32;

impl Desktop {
    /// The button that opens the picker for `m`, a message of the bot or group `of`.
    pub(super) fn react_button(&self, of: &str, m: &Message, right: bool, cx: &mut Context<Self>) -> Div {
        let button = ui::icon_button_sized(SharedString::from(format!("react-{}", m.id)), "smile", 24., TEXT_3)
            .tooltip(|window, cx| Tooltip::new(i18n::t("React")).build(window, cx));
        self.hang_bot_menu(reacting(of, m), button, 28., right, cx).flex_none()
    }

    /// Whether the picker for `m` is open.
    pub(super) fn is_reacting(&self, of: &str, m: &Message) -> bool {
        self.bots.menu.as_ref() == Some(&reacting(of, m))
    }

    /// The emoji on `m`, under its bubble.
    pub(super) fn reacted(&self, of: &str, m: &Message, cx: &mut Context<Self>) -> Option<Div> {
        if m.reactions.is_empty() {
            return None;
        }
        let chips = m.reacted().into_iter().map(|r| self.chip(of, m, r, cx));
        Some(div().relative().mt(px(-LAP)).px(px(10.)).flex().gap(px(4.)).children(chips))
    }

    fn chip(&self, of: &str, m: &Message, r: Reacted, cx: &mut Context<Self>) -> Stateful<Div> {
        let bots = r.by.iter().filter_map(|by| self.bot_named(of, by));
        let who = joined(&r.mine.then(|| i18n::t("You").to_string()).into_iter().chain(bots).collect::<Vec<_>>());
        let (of, id, count) = (of.to_string(), m.id.clone(), r.by.len());
        let emoji = if r.mine { String::new() } else { r.emoji.clone() };
        let inside = div()
            .h_full()
            .px(px(8.))
            .flex()
            .items_center()
            .gap(px(4.))
            .rounded_full()
            .when(r.mine, |d| d.bg(ACCENT_TINT))
            .child(r.emoji.clone())
            .when(count > 1, |d| d.child(div().text_size(px(11.5)).text_color(TEXT_2).child(count.to_string())));
        div()
            .id(SharedString::from(format!("reacted-{}-{}", m.id, r.emoji)))
            .h(px(CHIP))
            .rounded_full()
            .border(px(0.5))
            .border_color(SEPARATOR_STRONG)
            // Solid, for the bubble's edge runs under it.
            .bg(POPOVER)
            .text_size(px(12.5))
            .line_height(px(16.))
            .cursor_pointer()
            .child(inside)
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

    /// The emoji to pick from for the message `id` of the bot or group `of`. The one the user has there is taken off.
    pub(in crate::bots) fn reaction_rows(&self, of: &str, id: &str, cx: &mut Context<Self>) -> Vec<AnyElement> {
        let mine = menu_message(&self.agents, of, id).and_then(|m| m.my_reaction().map(str::to_string));
        let pick = |emoji: &'static str, cx: &mut Context<Self>| {
            let (of, id) = (of.to_string(), id.to_string());
            let on = mine.as_deref() == Some(emoji);
            div()
                .id(SharedString::from(format!("pick-{emoji}")))
                .size(px(PICK))
                .flex()
                .items_center()
                .justify_center()
                .rounded(px(9.))
                .text_size(px(18.))
                .cursor_pointer()
                .when(on, |d| d.bg(FILL_2))
                .hover(|s| s.bg(FILL_2))
                .child(emoji)
                .on_click(cx.listener(move |this, _: &ClickEvent, _, cx| {
                    this.bots.menu = None;
                    let emoji = if on { String::new() } else { emoji.to_string() };
                    this.react(&of, id.clone(), emoji, cx);
                    cx.notify();
                }))
        };
        REACTIONS.chunks(ACROSS).map(|line| div().flex().children(line.iter().map(|e| pick(e, cx))).into_any_element()).collect()
    }
}

fn reacting(of: &str, m: &Message) -> Menu {
    Menu::React { of: of.into(), message: m.id.clone() }
}
