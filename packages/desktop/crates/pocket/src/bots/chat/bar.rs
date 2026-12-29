//! What can be done with a message: the bar over its bubble while the pointer is on it, and the mark of a pinned one.

use super::Desktop;
use agents::bot_chat::Message;
use agents::bots::Verb;
use agents::groups::GroupVerb;
use gpui_kit::component::tooltip::Tooltip;
use gpui_kit::prelude::FluentBuilder as _;
use gpui_kit::*;
use theme::*;

fn button(key: &str, m: &Message, glyph: &str, tip: &'static str) -> Stateful<Div> {
    ui::icon_button_sized(SharedString::from(format!("{key}-{}", m.id)), glyph, 24., TEXT_3)
        .tooltip(move |window, cx| Tooltip::new(i18n::t(tip)).build(window, cx))
}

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

impl Desktop {
    /// The bar of `m` in `chat`, which is of the bot or group `of`, shown while the pointer is on what `group` names or
    /// it is `held` open. `steps` is the button to what was done before it.
    #[expect(clippy::too_many_arguments, reason = "a row's own facts, which nothing else holds together")]
    pub(super) fn bar(&self, chat: &str, of: &str, m: &Message, group: SharedString, held: bool, steps: Option<Stateful<Div>>, cx: &mut Context<Self>) -> Div {
        let sent = !m.unsent && !m.queued;
        // What answers another bot is read in the panel beside the chat, where nothing is written.
        let answered = sent && m.under.is_empty() && !self.agents.observe_only();
        let (own, said) = (chat.to_string(), m.clone());
        let reply = answered.then(|| {
            button("reply", m, "reply", "Reply").on_click(cx.listener(move |this, _: &ClickEvent, window, cx| this.reply_to(&own, &said, window, cx)))
        });
        let pinned = m.pinned_at > 0;
        let (home, message_id) = (of.to_string(), m.id.clone());
        let pin = answered.then(|| {
            button("pin", m, "pin", if pinned { "Unpin" } else { "Pin" }).when(pinned, |b| b.bg(FILL_2)).on_click(cx.listener(
                move |this, _: &ClickEvent, _, cx| {
                    let (message_id, pinned) = (message_id.clone(), !pinned);
                    if this.agents.bots.group(&home).is_some() {
                        this.ask_group(&home, GroupVerb::Pin { message_id, pinned }, cx);
                    } else {
                        this.ask_bot(&home, Verb::Pin { message_id, pinned }, cx);
                    }
                },
            ))
        });
        let text = m.text.clone();
        let copy = (!text.is_empty())
            .then(|| button("copy", m, "copy", "Copy").on_click(move |_, _, cx| cx.write_to_clipboard(ClipboardItem::new_string(text.clone()))));
        let bar = div()
            .flex()
            .flex_none()
            .items_center()
            .gap(px(2.))
            .p(px(2.))
            .rounded(px(9.))
            .bg(POPOVER)
            .border(px(0.5))
            .border_color(SEPARATOR_STRONG)
            .children(reply)
            .children(sent.then(|| self.react_button(of, m, true, cx)))
            .children(pin)
            .children(copy)
            .children(steps);
        // At least as wide as its bubble, from the bubble's left, so that over a narrow one it isn't cut off there.
        div()
            .absolute()
            .top(px(-16.))
            .left_0()
            .min_w_full()
            .flex()
            .justify_end()
            // The part over the bubble is outside what `group` names.
            .when(!held, |d| d.invisible().group_hover(group, |s| s.visible()).hover(|s| s.visible()))
            .child(bar)
    }
}
