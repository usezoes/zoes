use serde::{Deserialize, Serialize};

#[derive(Serialize, Deserialize, Debug, PartialEq, Clone, Default)]
#[serde(default)]
pub struct Dictation {
    /// The languages asked for, by code, the one to get first first.
    pub langs: Vec<String>,
    /// The one always spoken; empty to tell it from the voice.
    pub speak: String,
    /// The first dictation said which language it was written in, so no later one does.
    pub met: bool,
}
