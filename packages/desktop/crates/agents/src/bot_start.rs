//! What a new bot starts from: a template, a folder of plain files, or another bot.

use serde::{Deserialize, Serialize};

/// A bot Zoes offers to start from. Its words are English.
#[derive(Deserialize, Default, Clone, Debug, PartialEq)]
#[serde(default)]
pub struct Template {
    pub id: String,
    pub name: String,
    pub line: String,
    pub soul: String,
    /// Those it starts with, switched off.
    pub automations: Vec<TemplateAutomation>,
}

#[derive(Deserialize, Default, Clone, Debug, PartialEq)]
#[serde(default)]
pub struct TemplateAutomation {
    pub name: String,
}

/// Why something in a folder is left out.
#[derive(Deserialize, Default, Clone, Copy, Debug, PartialEq)]
#[serde(rename_all = "lowercase")]
pub enum Why {
    /// It is a link, which isn't followed.
    Link,
    Big,
    /// It looks like a key or a password.
    Key,
    /// The rest of a soul that is too long.
    Long,
    /// It is no part of a bot that Zoes reads.
    #[default]
    #[serde(other)]
    Unread,
}

/// A file or, with a `line`, a line of one that isn't taken from a folder.
#[derive(Deserialize, Default, Clone, Debug, PartialEq)]
#[serde(default)]
pub struct LeftOut {
    pub name: String,
    pub line: usize,
    pub why: Why,
}

/// What a bot made from a folder would have.
#[derive(Deserialize, Default, Clone, Debug, PartialEq)]
#[serde(default, rename_all = "camelCase")]
pub struct FolderBot {
    pub soul: String,
    pub lines: usize,
    pub notes: usize,
    /// How many of its lines go to a note, as the memory has no room for them.
    pub moved: usize,
    pub left_out: Vec<LeftOut>,
    /// How many more were left out than `left_out` names.
    pub unnamed: usize,
    /// What `bots.create` gives back, so that the bot is only made of what the user saw.
    pub digest: String,
}

/// What `bots.duplicate` asks for.
#[derive(Serialize, Default, Clone, Debug, PartialEq)]
#[serde(rename_all = "camelCase")]
pub struct Duplicate {
    pub from: String,
    pub name: String,
    pub shape: String,
    pub color: String,
    /// Whether it remembers what `from` does.
    #[serde(skip_serializing_if = "std::ops::Not::not")]
    pub memory: bool,
    #[serde(skip_serializing_if = "String::is_empty")]
    pub greet_in: String,
}
