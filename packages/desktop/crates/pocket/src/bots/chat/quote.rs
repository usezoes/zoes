//! The message another one answers: over the text in the box, and in the bubble once it is said.

use super::Desktop;
use agents::bot_chat::{From, Message, Quote, one_line};
use gpui_kit::prelude::FluentBuilder as _;
use gpui_kit::*;
use theme::*;

const THUMB: f32 = 30.;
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

/// `q` in the box, by `name`. `answers` is the bot that will.
pub(super) fn reply_row(
    q: &Quote,
    name: String,
    answers: Option<String>,
    image: Option<ImageSource>,
    drop: impl Fn(&ClickEvent, &mut Window, &mut App) + 'static,
) -> Div {
    let to = if q.by == "user" { i18n::t("Reply to yourself").to_string() } else { i18n::tf("Reply to {}", &[&name]) };
    let words = div()
        .flex_1()
        .min_w_0()
        .child(div().truncate().font_weight(FontWeight::MEDIUM).text_color(TEXT).child(to))
        .child(div().truncate().text_color(TEXT_3).child(line(q)));
    div()
        .w_full()
        .pl(px(8.))
        .pr(px(2.))
        .pt(px(2.))
        .pb(px(6.))
        .flex()
        .items_center()
        .gap(px(9.))
        .text_size(px(12.5))
        .line_height(px(17.))
        .child(icon("reply", 15., TEXT_3))
        .children(image.map(thumb))
        .child(words)
        .children(answers.map(|bot| div().flex_none().text_color(TEXT_3).child(i18n::tf("{} answers", &[&bot]))))
        .child(ui::icon_button_sized("reply-drop", "x", 24., TEXT_3).on_click(drop))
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

    /// `q` in the bubble of what answers it in `chat`, which a press goes to.
    pub(super) fn quote_block(&self, chat: &str, m: &Message, q: &Quote, alone: bool, cx: &mut Context<Self>) -> Stateful<Div> {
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
            .bg(Hsla::from(ON_MINE).opacity(0.13))
            .cursor_pointer()
            .hover(|s| s.bg(Hsla::from(ON_MINE).opacity(0.2)))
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
