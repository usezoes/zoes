//! What the user writes, on its way to a bot or a group: kept until its pocketd says it has it, so that what is written
//! while its computer can't be reached goes once it can.

use super::Desktop;
use crate::chat::files::unreachable;
use crate::composer::image_copies;
use crate::util::now_ms;
use agents::bot_chat::{Said, Waiting};
use agents::bots::{Page, Verb, new_id};
use agents::groups::GroupVerb;
use gpui_kit::*;
use hosts::session::untag;
use std::collections::HashMap;
use store::bots::Held;

/// The message each chat has on its way, by the chat.
pub(super) type Going = HashMap<String, String>;

/// Why what is written to a bot or a group waits.
#[derive(Clone, Copy, Debug, PartialEq)]
pub(crate) enum Away {
    Offline,
    Paused,
    /// Its account is at its usage limit until then, in unix ms.
    Limited(i64),
}

/// Why bots nobody takes a message for are away: their computer isn't `online`, or every one is `paused`.
fn why_away(online: bool, paused: impl Iterator<Item = bool>) -> Option<Away> {
    if !online {
        return Some(Away::Offline);
    }
    let mut paused = paused.peekable();
    (paused.peek().is_some() && paused.all(|p| p)).then_some(Away::Paused)
}

/// Lets go of what was on its way to `host`, whose new link knows nothing of it.
fn relinked(going: &mut Going, host: Option<&str>) {
    going.retain(|chat, _| untag(chat).0 != host);
}

/// What waits for a chat, in the order it goes: what its pocketd has, then what is `held` here and not `shown` as sent.
fn in_line<'a>(there: impl Iterator<Item = &'a Waiting>, held: &[Held], chat: &str, shown: impl Fn(&str) -> bool) -> Vec<Waiting> {
    let mut line: Vec<Waiting> = there.cloned().collect();
    for h in held.iter().filter(|h| h.chat == chat && !shown(&h.id)) {
        if !line.iter().any(|w| w.id == h.id) {
            line.push(Waiting { id: h.id.clone(), chat_id: chat.into(), said: h.said.clone() });
        }
    }
    line
}

impl Desktop {
    /// Why nobody takes what is written in `chat` now, a bot, a thread or a group.
    pub(super) fn away(&self, chat: &str) -> Option<Away> {
        if let Some(g) = self.agents.bots.group(chat) {
            return why_away(self.group_online(g), g.bots().filter_map(|b| self.agents.bots.get(b)).map(|b| b.paused));
        }
        let Some((bot, _)) = self.talk_of(chat) else { return Some(Away::Offline) };
        let limited = self.agents.bots.thread(chat).map_or(bot.limited_until, |t| t.limited_until);
        why_away(self.bot_online(&bot), std::iter::once(bot.paused)).or((limited > 0).then_some(Away::Limited(limited)))
    }

    /// Asks for `page` of `chat`.
    pub(super) fn request_page(&self, chat: &str, page: Page) {
        if self.agents.bots.group(chat).is_some() {
            self.outbox.group(chat, GroupVerb::Chat(page));
        } else if let Some((bot, thread_id)) = self.talk_of(chat) {
            self.outbox.bot(&bot.id, Verb::Chat { thread_id, page });
        }
    }

    pub(super) fn waits_in(&self, chat: &str) -> Vec<Waiting> {
        let shown = |id: &str| self.agents.bots.chat(chat).is_some_and(|c| c.messages.iter().any(|m| m.id == id));
        in_line(self.agents.bots.waiting(chat), &self.store.bots.held, chat, shown)
    }

    /// Says `said` in `chat` as the message `id`; whether it shows there at once, rather than among what waits.
    pub(super) fn say(&mut self, chat: &str, id: String, said: Said, cx: &mut Context<Self>) -> bool {
        self.agents.bots.unshow(chat, &id);
        self.store.bots.take_held(&id);
        self.store.bots.held.push(Held { id, chat: chat.into(), said });
        self.save_soon(cx);
        self.flush_held(cx);
        cx.notify();
        self.away(chat).is_none()
    }

    pub(super) fn say_text(&mut self, chat: &str, text: &str, cx: &mut Context<Self>) {
        self.say(chat, new_id(), Said { text: text.into(), ..Said::default() }, cx);
    }

    /// Sends the first message held for each chat that can be reached; the next goes once its pocketd has that one.
    pub(crate) fn flush_held(&mut self, cx: &mut Context<Self>) {
        if self.store.bots.held.is_empty() || self.agents.observe_only() {
            return;
        }
        for Held { id, chat, said } in self.store.bots.held.clone() {
            if self.away(&chat).is_none() {
                self.show_sent(&chat, &id, &said);
            }
        }
        let next: Vec<Held> = self.store.bots.next_held().into_iter().cloned().collect();
        for h in next {
            if self.away(&h.chat) != Some(Away::Offline) && !self.is_making(&h.chat) && !self.bots.going.contains_key(&h.chat) {
                self.bots.going.insert(h.chat.clone(), h.id.clone());
                self.send_held(h, cx);
            }
        }
    }

    /// Shows the message `id` in `chat`, unless it is there.
    fn show_sent(&mut self, chat: &str, id: &str, said: &Said) {
        if self.agents.bots.chat(chat).is_some_and(|c| c.messages.iter().any(|m| m.id == id)) {
            return;
        }
        let thread = self.agents.bots.thread(chat).map(|t| t.id.clone()).unwrap_or_default();
        self.agents.bots.sending(chat, &thread, id, said, now_ms());
    }

    fn send_held(&mut self, h: Held, cx: &mut Context<Self>) {
        let Held { id, chat, mut said } = h;
        let copies = match untag(&chat).0 {
            Some(host) => image_copies(&mut said.images, host, &self.store.home().join("attachments")),
            None => Ok(None),
        };
        match copies {
            Err(_) => _ = self.bots.going.remove(&chat),
            Ok(None) => self.hand_over(&chat, id, said, cx),
            Ok(Some(copies)) => {
                let making = cx.background_spawn(async move { copies.make() });
                cx.spawn(async move |this, cx| {
                    let made = making.await;
                    this.update(cx, |this, cx| match made {
                        Ok(()) => this.hand_over(&chat, id, said, cx),
                        Err(e) if unreachable(e.kind()) => _ = this.bots.going.remove(&chat),
                        Err(e) => this.settle_held(&id, Some(&e.to_string()), cx),
                    })
                    .ok();
                })
                .detach();
            }
        }
    }

    fn hand_over(&mut self, chat: &str, message_id: String, said: Said, cx: &mut Context<Self>) {
        if !self.store.bots.held.iter().any(|h| h.id == message_id) {
            return self.settle_held(&message_id, None, cx);
        }
        let sent = if self.agents.bots.group(chat).is_some() {
            self.outbox.group(chat, GroupVerb::Send { message_id, said: said.into() })
        } else {
            let Some((bot, thread_id)) = self.talk_of(chat) else {
                self.bots.going.remove(chat);
                return;
            };
            self.outbox.bot(&bot.id, Verb::Send { thread_id, message_id, said: said.into() })
        };
        if !sent {
            self.bots.going.remove(chat);
        }
    }

    /// Lets go of the message `id`, which its pocketd has now, or `refused`.
    pub(super) fn settle_held(&mut self, id: &str, refused: Option<&str>, cx: &mut Context<Self>) {
        // One taken back on its way isn't held any more, but the next waited for it.
        self.bots.going.retain(|_, going| going != id);
        let Some(Held { chat, said, .. }) = self.store.bots.take_held(id) else { return self.flush_held(cx) };
        if let Some(reason) = refused {
            self.show_sent(&chat, id, &said);
            self.agents.bots.refuse(&chat, id, reason);
        }
        self.save_soon(cx);
        self.flush_held(cx);
        cx.notify();
    }

    /// Drops what is held for chats that are gone, and sends the rest.
    pub(super) fn chats_listed(&mut self, cx: &mut Context<Self>) {
        let (bots, making) = (&self.agents.bots, &self.bots.making);
        let gone = |chat: &str| bots.is_gone(untag(chat).0.unwrap_or_default(), chat) && !making.iter().any(|m| m.is_of(chat));
        self.store.bots.held.retain(|h| !gone(&h.chat));
        self.flush_held(cx);
    }

    pub(crate) fn bots_relinked(&mut self, host: Option<&str>) {
        relinked(&mut self.bots.going, host);
        self.tools_relinked(host);
    }

    /// Takes the message `id` back from what waits in `chat`; `None` when it can't be any more.
    pub(super) fn take_waiting(&mut self, chat: &str, id: &str, cx: &mut Context<Self>) -> Option<Said> {
        let going = self.bots.going.values().any(|going| going == id);
        let held = self.store.bots.take_held(id).map(|h| h.said);
        self.save_soon(cx);
        if held.is_some() && !going {
            return held;
        }
        let message_id = id.to_string();
        let asked = match self.agents.bots.group(chat) {
            Some(_) => self.ask_group(chat, GroupVerb::Unsend { message_id }, cx),
            None => self.talk_of(chat).is_some_and(|(bot, _)| self.ask_bot(&bot.id, Verb::Unsend { message_id }, cx)),
        };
        if asked { held.or(self.agents.bots.unwait(id).map(|w| w.said)) } else { held }
    }

    /// Has the bot of `chat`, or every bot of the group it is, take up what waits.
    pub(super) fn resume_chat(&mut self, chat: &str, cx: &mut Context<Self>) {
        let bots: Vec<String> = match self.agents.bots.group(chat) {
            Some(g) => g.bots().map(String::from).collect(),
            None => self.talk_of(chat).map(|(bot, _)| bot.id).into_iter().collect(),
        };
        for bot in bots {
            if self.agents.bots.get(&bot).is_some_and(|b| b.paused) {
                self.pause_bot(&bot, cx);
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::{Away, Going, Held, Said, Waiting, in_line, relinked, why_away};

    fn held(id: &str, chat: &str) -> Held {
        Held { id: id.into(), chat: chat.into(), said: Said::default() }
    }

    #[test]
    fn a_group_is_paused_only_when_every_bot_is_and_offline_whatever_they_are() {
        let away = |online: bool, paused: &[bool]| why_away(online, paused.iter().copied());
        assert_eq!(away(true, &[true, false]), None);
        assert_eq!(away(true, &[true, true]), Some(Away::Paused));
        assert_eq!(away(true, &[]), None);
        assert_eq!(away(false, &[true]), Some(Away::Offline));
    }

    #[test]
    fn what_pocketd_has_goes_before_what_is_held_here_and_nothing_waits_twice() {
        let there = [Waiting { id: "m1".into(), chat_id: "b".into(), said: Said::default() }];
        let here = [held("m1", "b"), held("m2", "other"), held("m3", "b"), held("m4", "b")];
        let line = in_line(there.iter(), &here, "b", |id| id == "m4");
        assert_eq!(line.iter().map(|w| w.id.as_str()).collect::<Vec<_>>(), ["m1", "m3"]);
    }

    #[test]
    fn a_new_link_lets_go_of_what_was_on_its_way_to_that_computer_alone() {
        let mut going = Going::from([("b".into(), "m1".into()), ("devbox/b".into(), "m2".into())]);
        relinked(&mut going, Some("devbox"));
        assert_eq!(going.keys().collect::<Vec<_>>(), ["b"]);
        relinked(&mut going, None);
        assert!(going.is_empty());
    }
}
