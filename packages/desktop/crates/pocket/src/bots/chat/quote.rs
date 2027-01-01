//! The message another one answers: over the text in the box, and in the bubble once it is said.

use super::Desktop;
use crate::composer::quotes::excerpt;
use agents::bot_chat::{From, Message, Quote, one_line};
use gpui_kit::prelude::FluentBuilder as _;
use gpui_kit::*;
use theme::*;

const THUMB: f32 = 30.;
/// How many letters of what it answers the box shows at most.
const SHOWN: usize = 40;
/// How wide a quoted line makes the bubble at most.
const QUOTED: f32 = 340.;

/// `m`, said in the chat of the bot `bot`, as what answers it quotes it.
fn quoted(m: &Message, bot: &str) -> Quote {
    let by = match m.from {
        From::User => "user",
        _ if m.author.is_empty() => bot,
        _ => &m.author,
    };
    Quote { id: m.id.clone(), by: by.into(), text: m.gist(), image: m.images.first().cloned().unwrap_or_default() }
}

/// What `q` said, in a line.
fn line(q: &Quote) -> String {
    let text = one_line(&q.text);
    if text.is_empty() { i18n::t("Image").into() } else { text }
}

fn thumb(source: ImageSource) -> Img {
    img(source).size(px(THUMB)).flex_none().rounded(px(7.)).object_fit(ObjectFit::Cover)
}

/// `q` in the box.
pub(super) fn reply_row(q: &Quote, drop: impl Fn(&ClickEvent, &mut Window, &mut App) + 'static) -> Div {
    div()
        .w_full()
        .pl(px(6.))
        .pt(px(2.))
        .pb(px(4.))
        .flex()
        .items_center()
        .gap(px(7.))
        .text_size(px(13.))
        .line_height(px(18.))
        .text_color(TEXT_2)
        .child(icon("quote", 15., TEXT_2))
        .child(div().min_w_0().truncate().child(excerpt(&line(q), SHOWN)))
        .child(ui::icon_button_sized("reply-drop", "x", 22., TEXT_2).on_click(drop))
}

impl Desktop {
    /// Who said what `q` quotes from `chat`.
    pub(super) fn quoted_name(&self, chat: &str, q: &Quote) -> String {
        if q.by == "user" { i18n::t("You").into() } else { self.bot_named(chat, &q.by).unwrap_or_default() }
    }

    /// Has what is typed next in `chat` answer `m`.
    pub(super) fn reply_to(&mut self, chat: &str, m: &Message, window: &mut Window, cx: &mut Context<Self>) {
        let bot = self.talk_of(chat).map(|(bot, _)| bot.id).unwrap_or_default();
        let talk = self.talk(chat, window, cx);
        talk.attached.reply = Some(quoted(m, &bot));
        talk.focus(window, cx);
        cx.notify();
    }

    /// `q` in the bubble, with the ink `on`, of what answers it in `chat`, which a press goes to.
    pub(super) fn quote_block(&self, chat: &str, m: &Message, q: &Quote, alone: bool, on: Token, cx: &mut Context<Self>) -> Stateful<Div> {
        let image = (!q.image.is_empty()).then(|| thumb(self.bots.pictures.read(cx).source(&q.image)));
        let (chat, id) = (chat.to_string(), q.id.clone());
        let words = div()
            .flex_1()
            .min_w_0()
            .max_w(px(QUOTED))
            .child(div().truncate().font_weight(FontWeight::MEDIUM).child(self.quoted_name(&chat, q)))
            .child(div().truncate().opacity(0.7).child(line(q)));
        ui::control(div().id(SharedString::from(format!("quote-{}", m.id))))
            .mx(px(-7.))
            .mt(px(-1.))
            .when(!alone, |d| d.mb(px(6.)))
            .px(px(10.))
            .py(px(5.))
            .flex()
            .items_center()
            .gap(px(9.))
            .rounded(px(12.))
            .bg(Hsla::from(on).opacity(0.13))
            .cursor_pointer()
            .hover(|s| s.bg(Hsla::from(on).opacity(0.2)))
            .text_size(px(13.))
            .line_height(px(17.))
            .children(image)
            .child(words)
            .on_click(cx.listener(move |this, _: &ClickEvent, _, cx| this.go_to_message(&chat, &id, cx)))
    }
}

#[cfg(test)]
mod tests {
    use super::{From, Message, line, quoted};

    #[test]
    fn what_a_bot_said_in_its_own_chat_is_quoted_as_the_bots() {
        let bot = Message { id: "m".into(), text: "Both\nare fixed.".into(), ..Message::default() };
        let q = quoted(&bot, "b1");
        assert_eq!((q.by.as_str(), line(&q).as_str()), ("b1", "Both are fixed."));
        assert_eq!(quoted(&Message { author: "b2".into(), ..bot.clone() }, "").by, "b2");
        let mine = Message { from: From::User, text: String::new(), images: vec!["/a.png".into()], ..bot };
        let q = quoted(&mine, "b1");
        assert_eq!((q.by.as_str(), q.image.as_str(), line(&q).as_str()), ("user", "/a.png", "Image"));
    }
}
