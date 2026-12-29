use agents::bot_chat::Said;
use serde::{Deserialize, Serialize};
use std::collections::BTreeMap;

pub const COLORS: [u32; 6] = [0x3b76f6ff, 0xe5484dff, 0x30a46cff, 0xf5a524ff, 0x8e6cefff, 0x8b8d98ff];

/// A named box of bots on the Bots page's list.
#[derive(Serialize, Deserialize, Clone, Debug, PartialEq)]
pub struct Folder {
    pub id: u32,
    pub name: String,
    /// One of `COLORS`.
    pub color: u32,
    #[serde(default)]
    pub folded: bool,
}

/// How this desktop lists its bots, by their keys, which can be on several computers.
#[derive(Serialize, Deserialize, Clone, Debug, PartialEq, Default)]
#[serde(default)]
pub struct Bots {
    pub folders: Vec<Folder>,
    /// Each foldered bot's folder.
    pub members: BTreeMap<String, u32>,
    /// The bots in dragged order; one not in it goes last.
    pub order: Vec<String>,
    /// The bot last on screen.
    pub at: Option<String>,
    /// The panel beside a bot's chat is closed.
    pub side_shut: bool,
    /// What was written that no pocketd said it has yet, in the order written.
    pub held: Vec<Held>,
}

/// A message of the user's that no pocketd said it has yet.
#[derive(Serialize, Deserialize, Clone, Debug, PartialEq)]
pub struct Held {
    pub id: String,
    /// The bot whose main chat it is for, or the thread or the group.
    pub chat: String,
    #[serde(flatten)]
    pub said: Said,
}

impl Bots {
    /// Changes folder `id`'s name and color, or adds it; a blank name does neither.
    pub fn save_folder(&mut self, id: Option<u32>, name: &str, color: u32) {
        let name = name.trim();
        if name.is_empty() {
            return;
        }
        match id.and_then(|id| self.folders.iter_mut().find(|f| f.id == id)) {
            Some(f) => (f.name, f.color) = (name.into(), color),
            None => {
                let id = self.folders.iter().map(|f| f.id + 1).max().unwrap_or(1);
                self.folders.push(Folder { id, name: name.into(), color, folded: false });
            }
        }
    }

    /// Takes the folder off the list; its bots stay, in no folder.
    pub fn delete_folder(&mut self, id: u32) {
        self.folders.retain(|f| f.id != id);
        self.members.retain(|_, f| *f != id);
    }

    pub fn toggle_folder(&mut self, id: u32) {
        if let Some(f) = self.folders.iter_mut().find(|f| f.id == id) {
            f.folded = !f.folded;
        }
    }

    /// The folder `bot` is in, while there is one.
    pub fn folder_of(&self, bot: &str) -> Option<u32> {
        self.members.get(bot).copied().filter(|id| self.folders.iter().any(|f| f.id == *id))
    }

    /// Puts `bot` in `folder`, or in none.
    pub fn put(&mut self, bot: &str, folder: Option<u32>) {
        match folder {
            Some(id) => _ = self.members.insert(bot.into(), id),
            None => _ = self.members.remove(bot),
        }
    }

    /// Puts `bot` right before `before`, in that one's folder. `listed` is every bot as listed now.
    pub fn put_before(&mut self, bot: &str, before: &str, listed: &[String]) {
        if bot == before {
            return;
        }
        self.put(bot, self.folder_of(before));
        self.order = listed.iter().filter(|b| *b != bot).cloned().collect();
        let at = self.order.iter().position(|b| b == before).unwrap_or(self.order.len());
        self.order.insert(at, bot.into());
    }

    /// `bots` in the dragged order, those never dragged last and as given.
    pub fn sorted<T>(&self, mut bots: Vec<T>, key: impl Fn(&T) -> &str) -> Vec<T> {
        bots.sort_by_key(|b| self.order.iter().position(|o| o == key(b)).unwrap_or(usize::MAX));
        bots
    }

    /// The first message held for each chat: a later one goes once that is with its pocketd.
    pub fn next_held(&self) -> Vec<&Held> {
        let first = |(i, h): (usize, &'_ Held)| self.held[..i].iter().all(|x| x.chat != h.chat);
        self.held.iter().enumerate().filter(|x| first(*x)).map(|(_, h)| h).collect()
    }

    pub fn take_held(&mut self, id: &str) -> Option<Held> {
        let at = self.held.iter().position(|h| h.id == id)?;
        Some(self.held.remove(at))
    }

    /// Forgets a deleted bot.
    pub fn forget(&mut self, bot: &str) {
        self.held.retain(|h| h.chat != bot);
        self.members.remove(bot);
        self.order.retain(|b| b != bot);
        self.at.take_if(|at| at == bot);
    }
}

#[cfg(test)]
mod tests {
    use super::{Bots, COLORS, Held, Said};

    fn listed() -> Vec<String> {
        ["a", "b", "devbox/c"].map(String::from).to_vec()
    }

    #[test]
    fn a_dragged_bot_takes_the_place_and_the_folder_of_the_one_it_lands_on() {
        let mut b = Bots::default();
        b.save_folder(None, " Product ", COLORS[0]);
        b.put("a", Some(1));
        b.put_before("devbox/c", "a", &listed());
        assert_eq!(b.sorted(listed(), |x| x), ["devbox/c", "a", "b"]);
        assert_eq!((b.folders[0].name.as_str(), b.folder_of("devbox/c"), b.folder_of("b")), ("Product", Some(1), None));
        b.put_before("a", "a", &listed());
        assert_eq!(b.sorted(listed(), |x| x), ["devbox/c", "a", "b"]);
    }

    #[test]
    fn a_bot_never_dragged_lists_after_those_that_were() {
        let b = Bots { order: vec!["b".into()], ..Default::default() };
        assert_eq!(b.sorted(listed(), |x| x), ["b", "a", "devbox/c"]);
    }

    #[test]
    fn messages_held_for_a_chat_go_one_after_the_other_and_with_a_deleted_bot() {
        let held = [("m1", "a"), ("m2", "a"), ("m3", "b")].map(|(id, chat)| Held { id: id.into(), chat: chat.into(), said: Said::default() }).to_vec();
        let mut b = Bots { held, ..Default::default() };
        let next = |b: &Bots| b.next_held().into_iter().map(|h| h.id.clone()).collect::<Vec<_>>();
        assert_eq!(next(&b), ["m1", "m3"]);
        assert!(b.take_held("m1").is_some() && b.take_held("m1").is_none());
        assert_eq!(next(&b), ["m2", "m3"]);
        b.forget("a");
        assert_eq!(next(&b), ["m3"]);
    }

    #[test]
    fn deleting_a_folder_keeps_its_bots_and_a_deleted_bot_leaves_nothing() {
        let mut b = Bots { at: Some("a".into()), ..Default::default() };
        b.save_folder(None, "Ops", COLORS[1]);
        b.save_folder(Some(1), "Ops 2", COLORS[2]);
        b.save_folder(None, "  ", COLORS[1]);
        assert_eq!(b.folders.iter().map(|f| (f.name.as_str(), f.color)).collect::<Vec<_>>(), [("Ops 2", COLORS[2])]);
        b.put_before("a", "b", &listed());
        b.put("a", Some(1));
        b.delete_folder(1);
        assert_eq!((b.folder_of("a"), b.order.len()), (None, 3));
        b.forget("a");
        assert_eq!((b.at, b.order), (None, vec!["b".to_string(), "devbox/c".into()]));
    }
}
