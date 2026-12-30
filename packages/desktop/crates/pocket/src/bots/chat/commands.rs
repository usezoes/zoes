//! The `/` commands of the box under a chat with a bot or a group of them.

use super::{Desktop, Talk};
use crate::chat::composer::suggest::{Prompt, Suggest};
use agents::bots::{Verb, new_id};
use chat::{BotCommand, Room, Typed};
use gpui_kit::component::input::{Enter, Escape, IndentInline, MoveDown, MoveUp, TextareaState};
use gpui_kit::*;

/// What the user asked for with `text` in the box of `chat`, not answered yet: the thread `of`, or that the bot `of`
/// remembers something.
pub(in crate::bots) struct Asked {
    of: String,
    chat: String,
    text: String,
}

impl Desktop {
    /// What can be asked for in `chat`; `None` once it is gone.
    pub(crate) fn talk_room(&self, chat: &str) -> Option<Room<'_>> {
        let bots = &self.agents.bots;
        if bots.group(chat).is_some() {
            return Some(Room::Group);
        }
        let bot = bots.get(bots.thread(chat).map_or(chat, |t| &t.bot_id))?;
        let provider = self.chat_session(chat).map_or(&bot.provider, |s| &s.provider);
        Some(Room::Bot { provider, paused: bot.paused })
    }

    fn talk_at(&self, input: EntityId) -> Option<(&String, &Talk)> {
        self.bots.talks.iter().find(|(_, t)| t.input.entity_id() == input)
    }

    /// The chat `input` is the box of.
    pub(crate) fn talk_name(&self, input: EntityId) -> Option<&String> {
        self.talk_at(input).map(|(chat, _)| chat)
    }

    pub(crate) fn talk_box(&self, input: EntityId) -> Option<(&Entity<TextareaState>, &Suggest)> {
        self.talk_at(input).map(|(_, t)| (&t.input, &t.suggest))
    }

    pub(crate) fn talk_suggest(&mut self, input: EntityId) -> Option<&mut Suggest> {
        self.bots.talks.values_mut().find(|t| t.input.entity_id() == input).map(|t| &mut t.suggest)
    }

    /// The list of commands over the box of `chat`, whose keys go to it while it shows.
    pub(super) fn talk_commands(&mut self, chat: &str, pill: Div, cx: &mut Context<Self>) -> Div {
        let Some(p) = self.bots.talks.get(chat).map(|t| Prompt::Bot(t.input.entity_id())) else { return pill };
        let list = self.suggest_list(p, cx);
        let on = |act: fn(&mut Self, Prompt, &mut Window, &mut Context<Self>) -> bool| {
            move |this: &mut Self, window: &mut Window, cx: &mut Context<Self>| {
                if act(this, p, window, cx) {
                    cx.stop_propagation();
                    cx.notify();
                }
            }
        };
        let up = on(|this, p, _, cx| this.suggest_walk(p, false, cx));
        let down = on(|this, p, _, cx| this.suggest_walk(p, true, cx));
        let pick = on(|this, p, window, cx| this.suggest_pick_chosen(p, window, cx));
        let shut = on(|this, p, _, cx| this.suggest_dismiss(p, cx));
        div()
            .relative()
            .capture_action(cx.listener(move |this, _: &MoveUp, window, cx| up(this, window, cx)))
            .capture_action(cx.listener(move |this, _: &MoveDown, window, cx| down(this, window, cx)))
            .capture_action(cx.listener(move |this, _: &IndentInline, window, cx| pick(this, window, cx)))
            .capture_action(cx.listener(move |this, e: &Enter, window, cx| {
                if !e.secondary && !e.shift {
                    pick(this, window, cx);
                }
            }))
            .capture_action(cx.listener(move |this, _: &Escape, window, cx| shut(this, window, cx)))
            .child(pill)
            .children(list)
    }

    /// Takes what the session `agent` lists for the chats it is of.
    pub(crate) fn talk_commands_listed(&mut self, agent: &str, commands: &[agents::Command], cx: &mut Context<Self>) {
        let of = |chat: &String| self.chat_session(chat).is_some_and(|s| s.id == agent);
        let chats: Vec<String> = self.bots.talks.keys().filter(|chat| of(chat)).cloned().collect();
        for chat in chats {
            if let Some(talk) = self.bots.talks.get_mut(&chat) {
                talk.suggest.listed(agent.into(), commands.to_vec());
                let input = talk.input.entity_id();
                self.suggest(Prompt::Bot(input), cx);
            }
        }
    }

    /// Handles `text` when it is a command that `chat` doesn't pass on; false when it is to be said.
    pub(super) fn run_typed(&mut self, chat: &str, text: &str, window: &mut Window, cx: &mut Context<Self>) -> bool {
        match self.talk_room(chat).map_or(Typed::Say, |room| room.typed(text)) {
            Typed::Say => return false,
            Typed::Run(command, words) if command.takes_words() && words.is_empty() => {}
            Typed::Run(command, words) => self.run_bot_command(chat, command, words, text, window, cx),
            Typed::Elsewhere(name) => self.fail(i18n::tf("{} doesn't work in a bot's chat", &[&format!("/{name}")]), cx),
        }
        true
    }

    /// Runs `command` with `words`, which `text` is in the box of `chat`: it stays there when nothing came of it.
    pub(crate) fn run_bot_command(&mut self, chat: &str, command: BotCommand, words: &str, text: &str, window: &mut Window, cx: &mut Context<Self>) {
        self.write_in_talk(chat, "", window, cx);
        let bot = self.talk_of(chat).map(|(bot, _)| bot);
        let ran = match (command, bot) {
            (BotCommand::Stop, _) => {
                self.stop_talk(chat, cx);
                true
            }
            (BotCommand::Find, _) => {
                self.open_find(window, cx);
                true
            }
            (_, None) => false,
            (BotCommand::Thread, Some(bot)) => {
                let id = new_id();
                let sent = self.ask_bot(&bot.id, Verb::ThreadStart { thread_id: id.clone(), title: words.into() }, cx);
                if sent {
                    let thread = hosts::session::untag(&bot.id).0.map_or(id.clone(), |h| hosts::session::tag(h, &id));
                    self.bots.asked.push(Asked { of: thread, chat: chat.into(), text: text.into() });
                }
                sent
            }
            (BotCommand::Compact, Some(_)) => {
                let session = self.chat_session(chat).map(|s| s.id.clone());
                session.iter().for_each(|s| self.outbox.compact(s));
                session.is_some()
            }
            (BotCommand::Pause | BotCommand::Resume, Some(bot)) => {
                if bot.paused == (command == BotCommand::Resume) {
                    self.pause_bot(&bot.id, cx);
                }
                true
            }
            (BotCommand::Remember, Some(bot)) => {
                let sent = self.ask_bot(&bot.id, Verb::Remember { line_id: String::new(), text: words.into() }, cx);
                if sent {
                    self.bots.asked.push(Asked { of: bot.id, chat: chat.into(), text: text.into() });
                }
                sent
            }
        };
        if !ran {
            self.write_in_talk(chat, text, window, cx);
        }
    }

    /// Opens the thread the user just asked for, once its pocketd lists it.
    pub(in crate::bots) fn open_asked_thread(&mut self, window: &mut Window, cx: &mut Context<Self>) {
        if let Some(i) = self.bots.asked.iter().position(|a| self.agents.bots.thread(&a.of).is_some()) {
            let asked = self.bots.asked.remove(i);
            self.open_thread(&asked.of, window, cx);
        }
    }

    fn take_asked(&mut self, of: &str) -> Option<Asked> {
        let i = self.bots.asked.iter().position(|a| a.of == of)?;
        Some(self.bots.asked.remove(i))
    }

    pub(in crate::bots) fn bot_remembered(&mut self, bot: &str, cx: &mut Context<Self>) {
        if self.take_asked(bot).is_some()
            && let Some(name) = self.agents.bots.get(bot).map(|b| b.name.clone())
        {
            self.tell(i18n::tf("{} will remember that", &[&name]), cx);
        }
    }

    /// Puts back what asked for `of`, which was refused, unless something else is written there by now.
    pub(in crate::bots) fn give_back_asked(&mut self, of: &str, window: &mut Window, cx: &mut Context<Self>) {
        let Some(asked) = self.take_asked(of) else { return };
        let talk = self.talk(&asked.chat, window, cx);
        if talk.typed(cx).trim().is_empty() {
            let input = talk.input.clone();
            input.update(cx, |s, cx| s.set_value(asked.text, window, cx));
        }
    }
}
