//! What goes with the text in a chat's box: the images, the message it answers, and what is quoted in it.

use super::Desktop;
use super::quote::reply_row;
use crate::add_to_chat;
use crate::composer::file_card::{attachment_strip, image_card, remove_button};
use crate::composer::quotes::{self, HeldQuote};
use crate::composer::{NewImage, copied_files, is_image, pasted_image};
use agents::bot_chat::{Quote, Said};
use gpui_kit::base::TextSelection;
use gpui_kit::*;
use std::path::PathBuf;

/// How many images a message takes.
const MOST: usize = 10;

#[derive(Default)]
pub(in crate::bots) struct Attached {
    pub(in crate::bots) images: Vec<String>,
    pub(in crate::bots) reply: Option<Quote>,
    /// What was picked out of the chat, each where its marker stands in what is typed. One whose marker was deleted
    /// stays, as an undo brings that back.
    pub(in crate::bots) quotes: Vec<HeldQuote>,
}

impl Attached {
    /// Whether nothing goes with the text but what is quoted in it.
    pub(in crate::bots) fn is_empty(&self) -> bool {
        self.images.is_empty() && self.reply.is_none()
    }

    /// Adds the images of `keys` it doesn't have, up to what a message takes; false when some had no room.
    fn add(&mut self, keys: Vec<String>) -> bool {
        for key in keys {
            if self.images.contains(&key) {
                continue;
            }
            if self.images.len() == MOST {
                return false;
            }
            self.images.push(key);
        }
        true
    }
}

/// `typed` with the words of `back`, a message taken back to be changed, under it.
fn joined_words(typed: &str, back: &str) -> String {
    [typed.trim(), back].into_iter().filter(|t| !t.is_empty()).collect::<Vec<_>>().join("\n\n")
}

impl Desktop {
    pub(crate) fn is_talk(&self, chat: &str) -> bool {
        self.bots.talks.contains_key(chat)
    }

    /// Puts `text`, selected in `chat`, where the user types in its box.
    pub(crate) fn quote_to_talk(&mut self, chat: &str, text: &str, window: &mut Window, cx: &mut Context<Self>) {
        self.chats.select.update(cx, |s, _| s.dismiss());
        let Some(quote) = add_to_chat::Quote::chat(text).filter(|_| !self.agents.observe_only()) else { return cx.notify() };
        TextSelection::clear(window, cx);
        let talk = self.talk(chat, window, cx);
        let (input, token) = (talk.input.clone(), quotes::hold(&mut talk.attached.quotes, &quote));
        if !input.read(cx).value().contains(token.text().as_ref() as &str) {
            quotes::type_quote(&input, token, "", window, cx);
        }
        input.update(cx, |s, cx| s.focus(window, cx));
        cx.notify();
    }

    pub(crate) fn quote_talk_selection(&mut self, window: &mut Window, cx: &mut Context<Self>) {
        let Some(chat) = self.bot_body_chat() else { return };
        let text = TextSelection::selected_text(window, cx);
        self.quote_to_talk(&chat, &text, window, cx);
    }

    pub(in crate::bots) fn attach_to_talk(&mut self, chat: &str, window: &mut Window, cx: &mut Context<Self>) {
        let chat = chat.to_string();
        self.pick_path(false, window, cx, move |this, paths, window, cx| this.add_files(&chat, paths, window, cx));
    }

    /// Why nothing can be attached in `chat`; `None` when it can.
    fn unattachable(&self, chat: &str) -> Option<String> {
        let host = hosts::session::untag(chat).0?;
        self.fleet.cloud.plan.direct(host).is_some().then(|| self.attachment_error(host))
    }

    /// Attaches the images among `paths` to what is typed in `chat`, and writes where the other files are.
    pub(super) fn add_files(&mut self, chat: &str, paths: Vec<PathBuf>, window: &mut Window, cx: &mut Context<Self>) {
        if let Some(why) = self.unattachable(chat) {
            return self.fail(why, cx);
        }
        let (images, files): (Vec<_>, Vec<_>) = paths.into_iter().partition(|p| is_image(p));
        self.add_images(chat, images.into_iter().map(NewImage::File).collect(), cx);
        let input = self.talk(chat, window, cx).input.clone();
        input.update(cx, |s, cx| s.focus(window, cx));
        if files.is_empty() {
            return;
        }
        // A path here says nothing to a bot on another computer.
        if hosts::session::untag(chat).0.is_some() {
            return self.tell(i18n::tf("Only images can be sent to {}", &[&self.bot_host_name(chat)]), cx);
        }
        let said: String = files.iter().map(|p| format!("`{}` ", p.display())).collect();
        input.update(cx, |s, cx| s.insert(said, window, cx));
    }

    /// Takes the images and files of a paste; false for one that is text.
    pub(super) fn paste_in_talk(&mut self, chat: &str, item: &ClipboardItem, window: &mut Window, cx: &mut Context<Self>) -> bool {
        if let Some(paths) = copied_files(item) {
            self.add_files(chat, paths.paths().to_vec(), window, cx);
            return true;
        }
        let Some(image) = pasted_image(item) else { return false };
        match self.unattachable(chat) {
            Some(why) => self.fail(why, cx),
            None => self.add_images(chat, vec![NewImage::Pasted(image)], cx),
        }
        true
    }

    fn add_images(&mut self, chat: &str, images: Vec<NewImage>, cx: &mut Context<Self>) {
        if images.is_empty() {
            return;
        }
        let (chat, here) = (chat.to_string(), self.store.home().join("attachments"));
        let keeping = cx.background_spawn(async move { images.into_iter().map(|i| i.keep(&here)).collect::<Vec<_>>() });
        cx.spawn(async move |this, cx| {
            let kept = keeping.await;
            this.update(cx, |this, cx| {
                let mut keys = Vec::new();
                for image in kept {
                    match image {
                        Ok(path) => keys.push(path.to_string_lossy().into_owned()),
                        Err(e) => this.fail(i18n::tf("Couldn't attach the image: {}", &[&e.to_string()]), cx),
                    }
                }
                let Some(talk) = this.bots.talks.get_mut(&chat) else { return };
                if !talk.attached.add(keys) {
                    this.tell_most(cx);
                }
                cx.notify();
            })
            .ok();
        })
        .detach();
    }

    fn tell_most(&mut self, cx: &mut Context<Self>) {
        self.tell(i18n::tf("A message takes {} images at most", &[&MOST.to_string()]), cx);
    }

    /// Puts `said`, a message that was waiting, in the box of `chat` with what is typed there.
    pub(super) fn bring_back(&mut self, chat: &str, said: Said, window: &mut Window, cx: &mut Context<Self>) {
        let talk = self.talk(chat, window, cx);
        let fit = talk.attached.add(said.images);
        talk.attached.reply = said.reply.or(talk.attached.reply.take());
        let text = joined_words(&talk.typed(cx), &said.text);
        self.write_in_talk(chat, &text, window, cx);
        if !fit {
            self.tell_most(cx);
        }
    }

    /// What goes with the text of `chat`, over it in the box.
    pub(super) fn attached(&self, chat: &str, cx: &mut Context<Self>) -> Vec<AnyElement> {
        let Some(talk) = self.bots.talks.get(chat) else { return Vec::new() };
        let Attached { images, reply, .. } = &talk.attached;
        let mut over = Vec::new();
        if let Some(q) = reply {
            let own = chat.to_string();
            let drop = cx.listener(move |this, _: &ClickEvent, _, cx| {
                if let Some(talk) = this.bots.talks.get_mut(&own) {
                    talk.attached.reply = None;
                }
                cx.notify();
            });
            over.push(reply_row(q, drop).into_any_element());
        }
        if !images.is_empty() {
            let cards = images.iter().enumerate().map(|(i, key)| {
                let own = chat.to_string();
                let gone = key.clone();
                let remove = cx.listener(move |this, _: &ClickEvent, _, cx| {
                    if let Some(talk) = this.bots.talks.get_mut(&own) {
                        talk.attached.images.retain(|k| *k != gone);
                    }
                    cx.notify();
                });
                let card = image_card(self.bots.pictures.read(cx).source(key));
                let card = self.picture(&format!("box-{chat}"), images, i, card, cx);
                div().relative().flex_none().child(card).child(remove_button(SharedString::from(format!("talk-image-remove-{i}")), remove))
            });
            over.push(attachment_strip().pt(px(7.)).pb(px(6.)).px(px(6.)).children(cards).into_any_element());
        }
        over
    }
}

#[cfg(test)]
mod tests {
    use super::{Attached, MOST, joined_words};

    #[test]
    fn a_message_takes_each_image_once_and_no_more_than_it_has_room_for() {
        let mut a = Attached::default();
        let keys = |n: usize| (0..n).map(|i| format!("/{i}.png")).collect::<Vec<_>>();
        assert!(a.add(keys(3)) && a.add(keys(MOST)));
        assert_eq!(a.images.len(), MOST);
        assert!(a.add(keys(1)), "one it has needs no room");
        assert!(!a.add(vec!["/more.png".into()]));
        assert_eq!(a.images.len(), MOST);
    }

    #[test]
    fn a_message_taken_back_goes_under_what_is_typed() {
        assert_eq!(joined_words(" now ", "before"), "now\n\nbefore");
        assert_eq!(joined_words("", "before"), "before");
        assert_eq!(joined_words("now", ""), "now");
    }
}
