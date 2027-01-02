use crate::{Kind, Slash, for_provider, menu, slash};

/// A command the desktop runs itself in a bot's chat.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum BotCommand {
    /// Starts a thread on what follows it.
    Thread,
    Stop,
    Compact,
    Pause,
    Resume,
    Find,
    /// Has the bot remember what follows it.
    Remember,
}

/// Each with its name, what goes after it and what it does.
const OWN: [(BotCommand, &str, &str, &str); 7] = [
    (BotCommand::Thread, "thread", "<title>", "Start a new thread"),
    (BotCommand::Stop, "stop", "", "Stop what it is doing"),
    (BotCommand::Compact, "compact", "", "Make room by summing up the chat so far"),
    (BotCommand::Pause, "pause", "", "Pause the bot"),
    (BotCommand::Resume, "resume", "", "Resume the bot"),
    (BotCommand::Find, "find", "", "Search this chat"),
    (BotCommand::Remember, "remember", "<text>", "Add a line to its memory"),
];

impl BotCommand {
    /// Whether it does nothing without words after it.
    pub fn takes_words(self) -> bool {
        matches!(self, Self::Thread | Self::Remember)
    }

    /// Whether picking it in the menu runs it. `/compact` can't be undone, so it waits for a second press.
    pub fn runs_when_picked(self) -> bool {
        !self.takes_words() && self != Self::Compact
    }
}

/// The chat of a bot, or of a group of them, that a command is written in.
#[derive(Clone, Copy, Debug, PartialEq)]
pub enum Room<'a> {
    /// A main chat or a thread, whose agent `provider` runs.
    Bot {
        provider: &'a str,
        paused: bool,
    },
    Group,
}

/// What a message that starts with a `/` does.
#[derive(Clone, Copy, Debug, PartialEq)]
pub enum Typed<'a> {
    Say,
    Run(BotCommand, &'a str),
    /// A command, by its name, that only runs elsewhere.
    Elsewhere(&'a str),
}

impl Room<'_> {
    fn has(self, command: BotCommand) -> bool {
        match self {
            Room::Group => matches!(command, BotCommand::Stop | BotCommand::Find),
            Room::Bot { paused, .. } => command != if paused { BotCommand::Pause } else { BotCommand::Resume },
        }
    }

    /// The commands whose name holds `query`, those it starts first: its own, then those the agent `listed` that are
    /// sent to it.
    pub fn menu(self, listed: &[agents::Command], query: &str) -> Vec<Slash> {
        let query = query.to_lowercase();
        let own = OWN.iter().filter(|(command, name, ..)| self.has(*command) && name.contains(&query));
        let mut rows: Vec<Slash> = own
            .map(|(command, name, hint, does)| Slash {
                name: (*name).into(),
                hint: (*hint).into(),
                description: (*does).into(),
                kind: Kind::Bot(*command),
                scope: String::new(),
                path: String::new(),
            })
            .collect();
        if let Room::Bot { provider, .. } = self {
            let sent = menu(for_provider(provider), listed, &query).into_iter().filter(|r| r.kind == Kind::Send);
            rows.extend(sent.filter(|r| OWN.iter().all(|(_, name, ..)| r.name != *name)));
        }
        rows.sort_by_key(|r| !r.name.to_lowercase().starts_with(&query));
        rows
    }

    /// What sending `text` does.
    pub fn typed(self, text: &str) -> Typed<'_> {
        let Some((name, words)) = slash(text) else { return Typed::Say };
        let own = OWN.iter().find(|(_, own, ..)| *own == name).map(|(command, ..)| *command);
        match (own, self) {
            (Some(BotCommand::Compact), Room::Bot { provider, .. }) if for_provider(provider).command(name, words) == Kind::Send => Typed::Say,
            // Pausing a paused bot changes nothing, and is no message to it either.
            (Some(command), Room::Bot { .. }) => Typed::Run(command, words),
            (Some(command), Room::Group) if self.has(command) => Typed::Run(command, words),
            (_, Room::Group) => Typed::Say,
            (None, Room::Bot { provider, .. }) if for_provider(provider).command(name, words) == Kind::Send => Typed::Say,
            (None, Room::Bot { .. }) => Typed::Elsewhere(name),
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    const CLAUDE: Room = Room::Bot { provider: "claude", paused: false };

    fn names(room: Room, listed: &[&str], query: &str) -> Vec<String> {
        let listed: Vec<agents::Command> = listed.iter().map(|n| agents::Command { name: (*n).into(), ..Default::default() }).collect();
        room.menu(&listed, query).into_iter().map(|r| r.name).collect()
    }

    #[test]
    fn a_bots_menu_has_its_own_commands_and_then_the_skills_its_agent_lists() {
        let listed = ["clear", "review", "compact", "find", "model"];
        assert_eq!(names(CLAUDE, &listed, ""), ["thread", "stop", "compact", "pause", "find", "remember", "goal", "review"]);
        let paused = Room::Bot { provider: "claude", paused: true };
        assert_eq!(names(paused, &[], "re"), ["resume", "remember", "thread"]);
        assert_eq!(names(CLAUDE, &["Threads-api"], "TH"), ["thread", "Threads-api"]);
    }

    #[test]
    fn a_groups_menu_has_only_what_a_group_can_do() {
        assert_eq!(names(Room::Group, &["review"], ""), ["stop", "find"]);
        assert_eq!(Room::Group.typed("/stop"), Typed::Run(BotCommand::Stop, ""));
        assert_eq!(Room::Group.typed("/pause"), Typed::Say);
        assert_eq!(Room::Group.typed("/clear"), Typed::Say);
    }

    #[test]
    fn a_command_typed_out_runs_with_its_words_and_a_skill_is_said() {
        assert_eq!(CLAUDE.typed("/thread  Fix the login "), Typed::Run(BotCommand::Thread, "Fix the login"));
        assert_eq!(CLAUDE.typed("/resume"), Typed::Run(BotCommand::Resume, ""));
        assert_eq!(CLAUDE.typed("/review 12"), Typed::Say);
        assert_eq!(CLAUDE.typed("/etc/hosts is wrong"), Typed::Say);
        assert_eq!(CLAUDE.typed("please /stop"), Typed::Say);
        assert_eq!(CLAUDE.typed("/clear"), Typed::Elsewhere("clear"));
        assert_eq!(CLAUDE.typed("/model opus"), Typed::Elsewhere("model"));
    }

    #[test]
    fn claude_is_told_what_to_keep_as_it_compacts_and_codex_only_compacts() {
        assert_eq!(CLAUDE.typed("/compact"), Typed::Run(BotCommand::Compact, ""));
        assert_eq!(CLAUDE.typed("/compact keep the plan"), Typed::Say);
        let codex = Room::Bot { provider: "codex", paused: false };
        assert_eq!(codex.typed("/compact keep the plan"), Typed::Run(BotCommand::Compact, "keep the plan"));
    }
}
