use agents::bot_chat::Said;
use serde::{Deserialize, Serialize};
use std::collections::{BTreeMap, BTreeSet};

/// A folder from when this desktop kept them, which pocketd does now.
#[derive(Serialize, Deserialize, Clone, Debug, PartialEq)]
pub struct Former {
    pub id: u32,
    pub name: String,
    pub color: u32,
    #[serde(default)]
    pub folded: bool,
}

/// How this desktop lists its bots, by their keys, which can be on several computers.
#[derive(Serialize, Deserialize, Clone, Debug, PartialEq, Default)]
#[serde(default)]
pub struct Bots {
    /// The folders no pocketd has taken over yet, and the one each of their bots is in.
    folders: Vec<Former>,
    members: BTreeMap<String, u32>,
    /// The folders folded shut, by name.
    pub shut: BTreeSet<String>,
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
    /// The folders that a pocketd is still to take over, each with its bots that are `on` it. One it `has` by now, with each
    /// of them `filed` there, is forgotten here, and one with no bots goes to the pocketd that is `here`.
    pub fn hand_over(&mut self, here: bool, on: impl Fn(&str) -> bool, has: impl Fn(&str) -> bool, filed: impl Fn(&str) -> bool) -> Vec<(Former, Vec<String>)> {
        let mut out = Vec::new();
        for f in self.folders.clone() {
            let in_it: Vec<String> = self.members.iter().filter(|(_, at)| **at == f.id).map(|(bot, _)| bot.clone()).collect();
            let theirs: Vec<String> = in_it.iter().filter(|bot| on(bot)).cloned().collect();
            if theirs.is_empty() && !(here && in_it.is_empty()) {
                continue;
            }
            if f.folded {
                self.shut.insert(f.name.clone());
            }
            let has = has(&f.name);
            let left: Vec<String> = theirs.iter().filter(|bot| !has || !filed(bot)).cloned().collect();
            if !has || !left.is_empty() {
                out.push((f, left));
                continue;
            }
            self.members.retain(|bot, _| !theirs.contains(bot));
            if theirs.len() == in_it.len() {
                self.folders.retain(|x| x.id != f.id);
            }
        }
        out
    }

    pub fn toggle_folder(&mut self, name: &str) {
        if !self.shut.remove(name) {
            self.shut.insert(name.into());
        }
    }

    /// Lists `bot` right before `before`. `listed` is every bot as listed now.
    pub fn put_before(&mut self, bot: &str, before: &str, listed: &[String]) {
        if bot == before {
            return;
        }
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
    use super::{Bots, Held, Said};

    fn listed() -> Vec<String> {
        ["a", "b", "devbox/c"].map(String::from).to_vec()
    }

    #[test]
    fn a_dragged_bot_takes_the_place_of_the_one_it_lands_on() {
        let mut b = Bots::default();
        b.put_before("devbox/c", "a", &listed());
        assert_eq!(b.sorted(listed(), |x| x), ["devbox/c", "a", "b"]);
        b.put_before("a", "a", &listed());
        assert_eq!(b.sorted(listed(), |x| x), ["devbox/c", "a", "b"]);
    }

    #[test]
    fn folders_kept_here_go_to_the_pocketds_of_their_bots_and_are_forgotten_once_those_have_them() {
        let was = r#"{"folders": [{"id": 1, "name": "Product", "color": 997652223, "folded": true}, {"id": 2, "name": "Ops", "color": 1, "folded": false}],
            "members": {"a": 1, "b": 1, "devbox/c": 1}, "order": ["b"]}"#;
        let mut b: Bots = serde_json::from_str(was).unwrap();
        let (here, devbox) = (|bot: &str| !bot.contains('/'), |bot: &str| bot.starts_with("devbox/"));
        let named = |out: Vec<(super::Former, Vec<String>)>| out.into_iter().map(|(f, bots)| (f.name, bots)).collect::<Vec<_>>();
        let both = [("Product".to_string(), vec!["a".to_string(), "b".into()]), ("Ops".into(), vec![])];
        assert_eq!(named(b.hand_over(true, here, |_| false, |_| false)), both);
        assert_eq!(named(b.hand_over(true, here, |_| false, |_| false)), both, "nothing is lost while the pocketd hasn't said it has them");
        assert_eq!(named(b.hand_over(true, here, |_| true, |_| true)), []);
        assert_eq!(named(b.hand_over(false, devbox, |_| false, |_| false)), [("Product".to_string(), vec!["devbox/c".to_string()])]);
        assert_eq!(named(b.hand_over(false, devbox, |_| true, |_| true)), []);
        assert_eq!((b.folders.len(), b.members.len(), b.shut.contains("Product"), b.order.len()), (0, 0, true, 1));
    }

    #[test]
    fn a_folder_another_desktop_handed_over_first_still_gets_the_bots_kept_here() {
        let was = r#"{"folders": [{"id": 1, "name": "Work", "color": 1, "folded": false}], "members": {"a": 1, "b": 1}}"#;
        let mut b: Bots = serde_json::from_str(was).unwrap();
        let left = b.hand_over(true, |_| true, |_| true, |bot| bot == "a");
        assert_eq!(left.into_iter().map(|(_, bots)| bots).collect::<Vec<_>>(), [["b"]]);
        assert!(b.hand_over(true, |_| true, |_| true, |_| true).is_empty() && b.members.is_empty());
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
    fn a_deleted_bot_leaves_nothing() {
        let mut b = Bots { at: Some("a".into()), ..Default::default() };
        b.put_before("a", "b", &listed());
        b.forget("a");
        assert_eq!((b.at, b.order), (None, vec!["b".to_string(), "devbox/c".into()]));
    }
}
