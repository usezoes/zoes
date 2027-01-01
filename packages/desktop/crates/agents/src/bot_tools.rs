//! A bot's skills and the MCP servers only its sessions have.

use serde::{Deserialize, Serialize};

#[derive(Deserialize, Default, Clone, Debug, PartialEq)]
#[serde(default, rename_all = "camelCase")]
pub struct Skill {
    pub name: String,
    /// When to use it, in one line.
    pub when: String,
    pub text: String,
    /// Who wrote it, `user` or `bot`.
    pub by: String,
    /// Unix ms.
    pub at: i64,
}

#[derive(Deserialize, Default, Clone, Debug, PartialEq)]
#[serde(default, rename_all = "camelCase")]
pub struct SkillProposal {
    pub id: String,
    pub name: String,
    pub when: String,
    pub text: String,
    /// The text it takes the place of; empty for a new one.
    pub was: String,
    /// Where the bot has it from, in its words; empty when that is the user or its own work.
    pub source: String,
    /// Unix ms.
    pub at: i64,
}

/// A bot as another one asks the user to change it, from `was`. `purpose` is all it goes by.
#[derive(Deserialize, Default, Clone, Debug, PartialEq)]
#[serde(default, rename_all = "camelCase")]
pub struct BotDraft {
    pub bot_id: String,
    pub name: String,
    pub purpose: String,
    pub project: String,
    pub provider: String,
    pub model: String,
    pub effort: String,
    pub access: String,
    pub shape: String,
    pub color: String,
    pub was: Option<Box<BotDraft>>,
}

/// An MCP server only this bot's sessions have: at `url`, or started as `command`.
#[derive(Serialize, Deserialize, Default, Clone, Debug, PartialEq)]
#[serde(default, rename_all = "camelCase")]
pub struct Server {
    pub name: String,
    #[serde(skip_serializing_if = "String::is_empty")]
    pub url: String,
    #[serde(skip_serializing_if = "Vec::is_empty")]
    pub headers: Vec<ServerValue>,
    #[serde(skip_serializing_if = "String::is_empty")]
    pub command: String,
    #[serde(skip_serializing_if = "Vec::is_empty")]
    pub args: Vec<String>,
    #[serde(skip_serializing_if = "Vec::is_empty")]
    pub env: Vec<ServerValue>,
    /// Its tools that run unasked.
    #[serde(skip_serializing_if = "Vec::is_empty")]
    pub allowed: Vec<String>,
}

impl Server {
    /// Its web address, or the command it is started with as one would type it.
    pub fn place(&self) -> String {
        if !self.url.is_empty() {
            return self.url.clone();
        }
        std::iter::once(&self.command).chain(&self.args).map(|w| quoted(w)).collect::<Vec<_>>().join(" ")
    }
}

/// A header or a variable of a [`Server`]. pocketd never says the `value` of a secret one, and keeps the one it has when
/// that is sent back empty.
#[derive(Serialize, Deserialize, Default, Clone, PartialEq)]
#[serde(default)]
pub struct ServerValue {
    pub name: String,
    #[serde(skip_serializing_if = "String::is_empty")]
    pub value: String,
    #[serde(skip_serializing_if = "std::ops::Not::not")]
    pub secret: bool,
}

impl std::fmt::Debug for ServerValue {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        let value = if self.secret { "…" } else { &self.value };
        f.debug_struct("ServerValue").field("name", &self.name).field("value", &value).field("secret", &self.secret).finish()
    }
}

#[derive(Deserialize, Default, Clone, Debug, PartialEq)]
#[serde(default)]
pub struct ServerTool {
    pub name: String,
}

#[derive(Deserialize, Default, Clone, Debug, PartialEq)]
#[serde(default)]
pub struct Tools {
    pub skills: Vec<Skill>,
    pub proposals: Vec<SkillProposal>,
    pub servers: Vec<Server>,
    /// The bot's sessions that run with its servers as they were before.
    pub behind: Vec<String>,
    /// Those of them that start again once they are between turns.
    pub restarting: Vec<String>,
}

#[derive(Default, Clone, Debug, PartialEq)]
pub struct ServerDraft {
    pub name: String,
    /// `place` is a web address, else a command.
    pub web: bool,
    pub place: String,
    pub values: Vec<ServerValue>,
    pub allowed: Vec<String>,
}

impl Tools {
    pub fn skill(&self, name: &str) -> Option<&Skill> {
        self.skills.iter().find(|s| s.name == name)
    }

    pub fn server(&self, name: &str) -> Option<&Server> {
        self.servers.iter().find(|s| s.name == name)
    }
}

impl ServerDraft {
    pub fn server(self) -> Result<Server, &'static str> {
        let place = self.place.trim();
        let values: Vec<_> = self.values.into_iter().filter(|v| !v.name.is_empty() || !v.value.is_empty()).collect();
        let letter = |c: char| c.is_ascii_alphanumeric() || c == '_' || self.web && c == '-';
        if values.iter().any(|v| v.name.is_empty() || !v.name.chars().all(letter) || !self.web && v.name.starts_with(|c: char| c.is_ascii_digit())) {
            return Err(if self.web { "A header's name has letters, digits, - and _ only" } else { "A variable's name has letters, digits and _ only" });
        }
        let server = Server { name: self.name.trim().into(), allowed: self.allowed, ..Server::default() };
        if self.web {
            return Ok(Server { url: place.into(), headers: values, ..server });
        }
        let mut words = words(place).ok_or("A quote in the command isn't closed")?.into_iter();
        Ok(Server { command: words.next().unwrap_or_default(), args: words.collect(), env: values, ..server })
    }
}

fn quoted(word: &str) -> String {
    let plain = |c: char| c.is_alphanumeric() || "-_./:=@%+,~".contains(c);
    if !word.is_empty() && word.chars().all(plain) { word.into() } else { format!("'{}'", word.replace('\'', r"'\''")) }
}

/// The words of a command typed as in a shell; `None` while a quote is open or nothing follows a backslash. Nothing in it
/// is expanded.
pub fn words(line: &str) -> Option<Vec<String>> {
    let (mut words, mut word, mut quote) = (vec![], None::<String>, None);
    let mut chars = line.chars().peekable();
    while let Some(c) = chars.next() {
        match (quote, c) {
            (Some(q), _) if c == q => quote = None,
            (None, '\'' | '"') => {
                quote = Some(c);
                word.get_or_insert_default();
            }
            (None, '\\') => word.get_or_insert_default().push(chars.next()?),
            (Some('"'), '\\') if matches!(chars.peek(), Some('"' | '\\')) => word.get_or_insert_default().extend(chars.next()),
            (None, _) if c.is_whitespace() => words.extend(word.take()),
            _ => word.get_or_insert_default().push(c),
        }
    }
    words.extend(word);
    quote.is_none().then_some(words)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn split(line: &str) -> Vec<String> {
        words(line).unwrap()
    }

    #[test]
    fn a_command_is_split_as_a_shell_would_without_expanding_anything() {
        assert_eq!(split("  npx  -y github-mcp "), ["npx", "-y", "github-mcp"]);
        assert_eq!(split(r#"/Apps/My\ Server "two words" 'it''s' a"b c"d"#), ["/Apps/My Server", "two words", "its", "ab cd"]);
        assert_eq!(split(r#"x "a\"b" "c\d" 'e\f' "" "#), ["x", r#"a"b"#, r"c\d", r"e\f", ""]);
        assert_eq!(split("echo $HOME ~ *"), ["echo", "$HOME", "~", "*"]);
        assert_eq!(split(" "), [""; 0]);
    }

    #[test]
    fn a_command_still_being_typed_has_no_words() {
        assert_eq!((words("npx 'a b"), words(r"npx \")), (None, None));
    }

    #[test]
    fn a_servers_command_reads_back_as_the_same_words() {
        let args = ["-y", "two words", "it's", "", r#"a"b\c"#, "$X", "đường dẫn"].map(String::from).to_vec();
        let server = Server { command: "/Apps/My Server".into(), args: args.clone(), ..Server::default() };
        let line = server.place();
        assert_eq!(split(&line)[0], server.command);
        assert_eq!(split(&line)[1..], args);
        assert!(line.starts_with("'/Apps/My Server' -y 'two words'"));
    }

    fn value(name: &str, value: &str) -> ServerValue {
        ServerValue { name: name.into(), value: value.into(), secret: true }
    }

    #[test]
    fn a_form_makes_the_server_of_its_kind_and_leaves_out_rows_with_nothing_in_them() {
        let draft = ServerDraft {
            name: " linear ".into(),
            web: true,
            place: " https://x.dev/mcp ".into(),
            values: vec![value("X-Team", "core"), value("", "")],
            ..ServerDraft::default()
        };
        let web = draft.clone().server().unwrap();
        assert_eq!(
            (web.name.as_str(), web.url.as_str(), web.command.as_str(), &web.headers[..]),
            ("linear", "https://x.dev/mcp", "", &[value("X-Team", "core")][..])
        );
        let run = ServerDraft { web: false, place: "npx -y 'a b'".into(), values: vec![value("TOKEN", "")], ..draft }.server().unwrap();
        assert_eq!((run.url.as_str(), run.command.as_str(), &run.args[..], run.env.len()), ("", "npx", &["-y".to_string(), "a b".into()][..], 1));
    }

    #[test]
    fn a_form_says_which_of_its_parts_no_server_can_have() {
        let draft =
            |web: bool, place: &str, name: &str| ServerDraft { web, place: place.into(), values: vec![value(name, "v")], ..ServerDraft::default() }.server();
        assert!(draft(true, "https://x.dev", "X-Team").is_ok());
        for name in ["", "X Team", "X:"] {
            assert_eq!(draft(true, "https://x.dev", name), Err("A header's name has letters, digits, - and _ only"));
        }
        for name in ["X-TEAM", "1X"] {
            assert_eq!(draft(false, "npx", name), Err("A variable's name has letters, digits and _ only"));
        }
        assert_eq!(draft(false, "npx 'a", "X"), Err("A quote in the command isn't closed"));
    }

    #[test]
    fn a_secret_is_left_out_of_what_is_printed_for_debugging() {
        let v = ServerValue { name: "Authorization".into(), value: "Bearer x9".into(), secret: true };
        assert!(!format!("{v:?}").contains("x9"));
    }
}
