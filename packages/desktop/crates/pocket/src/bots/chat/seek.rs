//! Going to a message of a chat, which may be further up than what is held of it.

use super::{Desktop, Talk};
use crate::bots::group::Side;
use agents::bot_chat::Chat;
use agents::bots::Page;
use gpui_kit::*;
use std::time::Duration;

/// How long the message gone to stays lit.
const LIT: Duration = Duration::from_millis(1600);
/// How many messages are asked for at a time on the way up.
const STRIDE: u32 = 200;

/// Where the message looked for is.
#[derive(Debug, PartialEq)]
enum Found {
    /// In the exchange of bots that this message started.
    Under(String),
    Row(usize),
    /// Before the messages held.
    Further,
    Nowhere,
}

fn find(chat: &Chat, rows: &[agents::bot_chat::Row], id: &str) -> Found {
    let Some(m) = chat.messages.iter().find(|m| m.id == id) else {
        return if chat.older || !chat.loaded { Found::Further } else { Found::Nowhere };
    };
    if !m.under.is_empty() {
        return Found::Under(m.under.clone());
    }
    chat.row_of(rows, id).map_or(Found::Nowhere, Found::Row)
}

impl Talk {
    fn light(&mut self, row: usize, cx: &mut Context<Desktop>) {
        self.glide = None;
        self.list.pause_following_tail();
        // Under the row before it, so that it doesn't stand right at the top.
        self.list.scroll_to(ListOffset { item_ix: row.saturating_sub(1), offset_in_item: px(0.) });
        let Some(id) = self.ids.get(row).cloned() else { return };
        let out = cx.spawn(async move |this, cx| {
            cx.background_executor().timer(LIT).await;
            this.update(cx, |_, cx| cx.notify()).ok();
        });
        self.lit = Some((id, std::time::Instant::now(), out));
    }

    /// Whether the row `ix` was just gone to.
    pub(in crate::bots) fn is_lit(&self, ix: usize) -> bool {
        self.lit.as_ref().is_some_and(|(id, since, _)| self.ids.get(ix) == Some(id) && since.elapsed() < LIT)
    }
}

impl Desktop {
    pub(in crate::bots) fn go_to_message(&mut self, chat: &str, id: &str, cx: &mut Context<Self>) {
        if let Some(talk) = self.bots.talks.get_mut(chat) {
            talk.wanted = Some(id.to_string());
        }
        cx.notify();
    }

    /// Goes on to the message `chat` was asked to show, once its rows are laid out.
    pub(in crate::bots) fn seek(&mut self, chat: &str, cx: &mut Context<Self>) {
        let Some(talk) = self.bots.talks.get(chat) else { return };
        let Some(id) = talk.wanted.clone() else { return };
        let found = self.agents.bots.chat(chat).map_or(Found::Further, |c| find(c, &talk.rows, &id));
        let next = match found {
            Found::Further => {
                if self.away(chat) == Some(crate::bots::outbox::Away::Offline) {
                    self.tell(i18n::t("That message is too far back to show while offline"), cx);
                    None
                } else {
                    self.ask_further(chat);
                    Some(id)
                }
            }
            Found::Under(asked) => {
                self.bots.groups.show(Side::Exchange(asked.clone()));
                Some(asked)
            }
            Found::Row(row) => {
                if let Some(talk) = self.bots.talks.get_mut(chat) {
                    talk.light(row, cx);
                }
                None
            }
            Found::Nowhere => None,
        };
        let Some(talk) = self.bots.talks.get_mut(chat) else { return };
        if talk.wanted != next {
            talk.wanted = next;
            cx.notify();
        }
    }

    fn ask_further(&mut self, chat: &str) {
        let Some(before) = self.agents.bots.wants_older(chat) else { return };
        let page = Page { limit: Some(STRIDE), ..Page::older(before) };
        self.request_page(chat, page);
    }
}

#[cfg(test)]
mod tests {
    use super::{Chat, Found, find};
    use agents::bot_chat::{Message, rows};

    #[test]
    fn a_message_is_looked_for_further_up_until_the_chat_has_no_more() {
        let said = |id: &str, under: &str| Message { id: id.into(), under: under.into(), text: "hi".into(), at: 1, ..Message::default() };
        let mut c = Chat::default();
        (c.messages, c.older, c.loaded) = (vec![said("a", ""), said("b", "a")], true, true);
        let rows = rows(&c.messages, true);
        assert!(matches!(find(&c, &rows, "a"), Found::Row(_)));
        assert_eq!(find(&c, &rows, "b"), Found::Under("a".into()));
        assert_eq!(find(&c, &rows, "z"), Found::Further);
        c.older = false;
        assert_eq!(find(&c, &rows, "z"), Found::Nowhere);
    }
}
