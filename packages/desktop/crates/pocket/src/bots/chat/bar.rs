//! What can be done with a message: the buttons beside its bubble while the pointer is on it, the menu a right click
//! opens, and the mark of a pinned one.

use super::Desktop;
use crate::bots::menu::{Menu, acts};
use crate::bots::menu_message;
use agents::bot_chat::Message;
use gpui_kit::component::tooltip::Tooltip;
use gpui_kit::prelude::FluentBuilder as _;
use gpui_kit::*;
use theme::*;

/// The mark on the corner of a pinned bubble, `left` for the user's.
pub(super) fn pin_mark(m: &Message, left: bool) -> Option<Div> {
    let mark = || {
        div()
            .absolute()
            .top(px(-5.))
            .map(|d| if left { d.left(px(-5.)) } else { d.right(px(-5.)) })
            .size(px(18.))
            .flex()
            .items_center()
            .justify_center()
            .rounded_full()
            .bg(POPOVER)
            .border(px(0.5))
            .border_color(SEPARATOR_STRONG)
            .child(icon("pin", 11., TEXT_2))
    };
    (m.pinned_at > 0).then(mark)
}

fn sent(m: &Message) -> bool {
    !m.unsent && !m.queued
}

impl Desktop {
    /// Whether `m` can be replied to. What answers another bot is read in the panel beside the chat, where nothing is written.
    fn answerable(&self, m: &Message) -> bool {
        sent(m) && m.under.is_empty() && !self.agents.observe_only()
    }

    /// The buttons beside the bubble of `m` in `chat`, which is of the bot or group `of`, shown while the pointer is on
    /// what `group` names. They stand on its left for the user's, `mine`.
    pub(super) fn bar(&self, chat: &str, of: &str, m: &Message, group: SharedString, mine: bool, cx: &mut Context<Self>) -> Option<Div> {
        if !sent(m) {
            return None;
        }
        let react = self.react_button(of, m, mine, cx).into_any_element();
        let (chat, said) = (chat.to_string(), m.clone());
        let reply = self.answerable(m).then(|| {
            ui::icon_button_sized(SharedString::from(format!("reply-{}", m.id)), "reply", 24., TEXT_3)
                .tooltip(|window, cx| Tooltip::new(i18n::t("Reply")).build(window, cx))
                .on_click(cx.listener(move |this, _: &ClickEvent, window, cx| this.reply_to(&chat, &said, window, cx)))
                .into_any_element()
        });
        let bar = div().absolute().bottom(px(7.)).flex().items_center().gap(px(2.)).px(px(6.));
        let bar = if mine { bar.right(relative(1.)).children(reply).child(react) } else { bar.left(relative(1.)).child(react).children(reply) };
        Some(bar.when(!self.is_reacting(of, m), |d| d.invisible().group_hover(group, |s| s.visible())))
    }

    /// Opens the menu of `m` where a right click landed on its bubble.
    pub(super) fn on_message_menu(chat: &str, of: &str, m: &Message, cx: &mut Context<Self>) -> impl Fn(&MouseDownEvent, &mut Window, &mut App) + 'static {
        let menu = Menu::Message { chat: chat.into(), of: of.into(), message: m.id.clone() };
        cx.listener(move |this, e: &MouseDownEvent, _, cx| this.bot_menu_at(menu.clone(), e.position, cx))
    }

    pub(in crate::bots) fn message_rows(&self, chat: &str, of: &str, id: &str, cx: &mut Context<Self>) -> Vec<AnyElement> {
        let Some(m) = menu_message(&self.agents, of, id).cloned() else { return Vec::new() };
        let mut rows = Vec::new();
        if sent(&m) {
            rows.extend([self.quick_emoji(of, id, cx).into_any_element(), ui::menu_divider().into_any_element()]);
        }
        let text = m.text.clone();
        if self.answerable(&m) {
            let chat = chat.to_string();
            rows.push(acts(ui::menu_row("message-reply", "reply", "Reply", None), move |this, window, cx| this.reply_to(&chat, &m, window, cx), cx));
        }
        if !text.is_empty() {
            let copy = move |_: &mut Self, _: &mut Window, cx: &mut Context<Self>| cx.write_to_clipboard(ClipboardItem::new_string(text.clone()));
            rows.push(acts(ui::menu_row("message-copy", "copy", "Copy", None), copy, cx));
        }
        rows
    }
}
