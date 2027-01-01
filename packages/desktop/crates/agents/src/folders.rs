//! The folders each pocketd keeps its bots and groups in. Those of one name are one folder to the user, whichever
//! computers they are on.

use crate::bots::{Bots, Hold};
use crate::ids::{BOT, NEXT};
use crate::outbox::Outbox;
use serde::{Deserialize, Serialize};
use serde_json::json;
use std::sync::atomic::Ordering;

#[derive(Deserialize, Default, Clone, Debug, PartialEq)]
#[serde(default)]
pub struct Folder {
    pub name: String,
    /// By name, such as `blue`.
    pub color: String,
    /// An emoji; empty for a folder in its color.
    pub icon: String,
    /// The bots and groups in it.
    pub members: Vec<String>,
}

impl Folder {
    /// As pocketd compares names.
    pub fn is(&self, name: &str) -> bool {
        self.name.to_lowercase() == name.to_lowercase()
    }

    /// Has a pocketd that lacks the folder make it.
    pub fn made(&self) -> FolderVerb {
        FolderVerb::Set { was: String::new(), name: self.name.clone(), color: self.color.clone(), icon: self.icon.clone() }
    }
}

#[derive(Serialize, Clone, Debug, PartialEq)]
#[serde(tag = "type")]
pub enum FolderVerb {
    /// Changes the folder `was`, or for "" makes one.
    #[serde(rename = "bots.folder.set")]
    Set {
        #[serde(skip_serializing_if = "String::is_empty")]
        was: String,
        name: String,
        color: String,
        icon: String,
    },
    #[serde(rename = "bots.folder.delete")]
    Delete { name: String },
    /// Moves `members` into the folder `name`, or for "" out of theirs.
    #[serde(rename = "bots.folder.put")]
    Put {
        #[serde(skip_serializing_if = "String::is_empty")]
        name: String,
        members: Vec<String>,
    },
}

impl Outbox {
    pub fn folder(&self, verb: &FolderVerb) {
        let mut m = json!(verb);
        m["id"] = format!("{BOT}{}", NEXT.fetch_add(1, Ordering::Relaxed)).into();
        let _ = self.0.send(m);
    }
}

impl Bots {
    /// Every folder once, as the first pocketd that has it keeps it, with what all of them have in it.
    pub fn folders(&self) -> Vec<Folder> {
        let mut out: Vec<Folder> = Vec::new();
        for f in self.0.values().flat_map(|h| &h.folders) {
            match out.iter_mut().find(|o| o.is(&f.name)) {
                Some(o) => o.members.extend(f.members.iter().cloned()),
                None => out.push(f.clone()),
            }
        }
        out
    }

    pub fn folder_of(&self, member: &str) -> Option<&Folder> {
        self.0.values().flat_map(|h| &h.folders).find(|f| f.members.iter().any(|m| m == member))
    }

    /// Whether `source`'s pocketd has the folder `name`.
    pub fn has_folder(&self, source: &str, name: &str) -> bool {
        self.0.get(source).is_some_and(|h| h.has_folder(name))
    }

    /// The pocketds that have the folder `name`.
    pub fn folder_sources(&self, name: &str) -> Vec<String> {
        self.0.iter().filter(|(_, h)| h.has_folder(name)).map(|(s, _)| s.clone()).collect()
    }

    /// What moves `member`, of `source`, into the folder `name`, or for "" out of its own. Its pocketd may have yet to make that.
    pub fn filing(&self, source: &str, member: &str, name: &str) -> Vec<FolderVerb> {
        let lacks = self.folders().into_iter().find(|f| f.is(name)).filter(|_| !self.has_folder(source, name));
        let put = FolderVerb::Put { name: name.into(), members: vec![member.into()] };
        lacks.map(|f| f.made()).into_iter().chain([put]).collect()
    }
}

impl Hold {
    fn has_folder(&self, name: &str) -> bool {
        self.folders.iter().any(|f| f.is(name))
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::bots::BotEvent;
    use crate::{Agents, Event};

    fn folder(name: &str, color: &str, members: &[&str]) -> Folder {
        Folder { name: name.into(), color: color.into(), members: members.iter().map(|m| m.to_string()).collect(), ..Folder::default() }
    }

    fn two_computers() -> Agents {
        let mut a = Agents::default();
        let folders = |source: &str, folders| Event::Bot(BotEvent::Folders { source: source.into(), folders });
        a.apply_from(None, folders("", vec![folder("Ops", "red", &["b1", "g1"]), folder("Docs", "blue", &[])]));
        a.apply_from(Some("devbox"), folders("devbox", vec![folder("ops", "gray", &["devbox/b1"])]));
        a
    }

    #[test]
    fn folders_of_one_name_on_several_computers_are_one() {
        let bots = two_computers().bots;
        assert_eq!(bots.folders(), [folder("Ops", "red", &["b1", "g1", "devbox/b1"]), folder("Docs", "blue", &[])]);
        assert_eq!(bots.folder_of("devbox/b1").map(|f| f.name.as_str()), Some("ops"));
        assert_eq!(bots.folder_of("b2"), None);
        assert_eq!((bots.folder_sources("OPS"), bots.folder_sources("Docs")), (vec![String::new(), "devbox".into()], vec![String::new()]));
    }

    #[test]
    fn a_bot_moves_into_a_folder_its_computer_has_yet_to_make() {
        let bots = two_computers().bots;
        let put = |name: &str| FolderVerb::Put { name: name.into(), members: vec!["devbox/b1".into()] };
        assert_eq!(bots.filing("devbox", "devbox/b1", "Docs"), [folder("Docs", "blue", &[]).made(), put("Docs")]);
        assert_eq!(bots.filing("devbox", "devbox/b1", "Ops"), [put("Ops")]);
        assert_eq!(bots.filing("devbox", "devbox/b1", ""), [put("")]);
    }
}
