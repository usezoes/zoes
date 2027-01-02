use super::machine::Choice;
use agents::Permission;
use std::collections::HashMap;
use store::prefs::Automations as Defaults;

pub(crate) struct Project {
    pub(crate) name: String,
    pub(crate) mark: ui::Mark,
}

#[derive(Default)]
pub(crate) struct Side {
    pub(crate) labels: HashMap<String, String>,
    pub(crate) projects: HashMap<String, Project>,
    /// Each project once, by its id, however many machines hold a checkout of it.
    pub(crate) folders: Vec<String>,
    /// The id of the project the editor's folder is a checkout of.
    pub(crate) project: String,
    pub(crate) machine: Option<Choice>,
    /// Why the editor's agent can't start on another machine: it isn't signed in there.
    pub(crate) signed_out: Option<String>,
    /// Filled while the machine menu is open.
    pub(crate) machines: Vec<Choice>,
    /// Host names by id.
    pub(crate) hosts: HashMap<String, String>,
    /// Session titles by id, for the sessions automations post into.
    pub(crate) titles: HashMap<String, String>,
    pub(crate) asks: HashMap<String, Permission>,
    pub(crate) defaults: Defaults,
    pub(crate) folder: String,
    /// How wide the rail and sidebar left of the page are.
    pub(crate) beside: f32,
}
