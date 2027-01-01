//! The box under a group's chat.

use super::{Desktop, EDGE, WIDE};
use crate::bots::chat::composer::MessageBox;
use agents::groups::Group;
use gpui_kit::*;
use theme::MD_LINK;

impl Desktop {
    pub(super) fn group_composer(&mut self, g: &Group, window: &mut Window, cx: &mut Context<Self>) -> Div {
        let chat = self.agents.bots.chat(&g.id);
        let asks = chat.into_iter().flat_map(|c| c.open_asks().rev()).find(|m| m.open_ask().is_some_and(|a| a.feedback || !a.questions().is_empty()));
        let alone = self.bots.talks.get(&g.id).is_none_or(|t| t.attached.is_empty() && !t.quotes(cx));
        let hint = match asks.filter(|_| alone) {
            Some(m) => i18n::tf("Answer {}", &[&self.who(g, &m.author).name]),
            None => i18n::tf("Message {}", &[&self.group_name(g)]),
        };
        let hint = if self.away(&g.id).is_some() { i18n::tf("Write to {} for later", &[&self.group_name(g)]) } else { hint };
        let working = self.talk_busy(&g.id);
        let agent = self.agents.bots.get(&g.lead).map(|b| b.provider.clone()).unwrap_or_default();
        let pill = self.message_box(&g.id, MessageBox { hint, working, model: None, link: MD_LINK.into(), agent }, window, cx);
        let whole = self.takes_names(&g.id, div().w_full().max_w(px(WIDE)).mx_auto(), window, cx);
        div().flex_none().w_full().px(px(EDGE)).pb(px(14.)).child(whole.flex().flex_col().children(self.tray(&g.id, &self.group_name(g), cx)).child(pill))
    }
}
