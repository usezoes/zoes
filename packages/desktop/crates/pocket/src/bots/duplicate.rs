//! The sheet for a copy of a bot.

use super::Desktop;
use super::create::Draft;
use super::dialog::{Dialog, NAME_MAX};
use super::face::Looks;
use agents::bots::Bot;
use gpui_kit::*;

#[derive(Clone, Debug, PartialEq)]
pub(super) struct CopyOf {
    pub(super) bot: String,
    /// Whether its memory comes along.
    pub(super) memory: bool,
}

/// The first of `name 2`, `name 3` and so on that none of `taken` has, with `name` cut to leave the number room.
fn next_name(name: &str, taken: &[&str]) -> String {
    let base = name.trim_end_matches(|c: char| c.is_ascii_digit());
    let base = if base.ends_with(' ') && base.len() < name.len() { base.trim_end() } else { name };
    let numbered = |n: usize| {
        let number = format!(" {n}");
        base.chars().take(NAME_MAX - number.len()).chain(number.chars()).collect::<String>()
    };
    (2..).map(numbered).find(|n| !taken.contains(&n.as_str())).unwrap_or_default()
}

impl Draft {
    /// A copy of `bot`, when these are the names taken.
    fn copy_of(bot: &Bot, taken: &[&str]) -> Self {
        let looks = Looks::of(bot);
        let color = looks.colors().map(|(one, _)| one).skip_while(|one| *one != looks).nth(1).or_else(|| looks.colors().next().map(|(one, _)| one));
        let copy = Some(CopyOf { bot: bot.id.clone(), memory: false });
        let host = hosts::session::untag(&bot.id).0.map(str::to_string);
        Self { host, name: next_name(&bot.name, taken), copy, looks: color.unwrap_or(looks), ..Self::after(0) }
    }
}

impl Desktop {
    pub(super) fn duplicate_bot(&mut self, bot: &str, window: &mut Window, cx: &mut Context<Self>) {
        let taken: Vec<&str> = self.agents.bots.iter().map(|b| b.name.as_str()).collect();
        let Some(draft) = self.agents.bots.get(bot).map(|b| Draft::copy_of(b, &taken)) else { return };
        self.open_bot_dialog(Dialog::New(draft), window, cx);
    }
}

#[cfg(test)]
mod tests {
    use super::{Bot, CopyOf, Draft, Looks, NAME_MAX, next_name};

    #[test]
    fn a_copy_takes_the_next_free_name_and_another_colour_and_leaves_the_memory() {
        assert_eq!(next_name("Scout", &["Scout"]), "Scout 2");
        assert_eq!(next_name("Scout 2", &["Scout", "Scout 2", "Scout 3"]), "Scout 4");
        assert_eq!(next_name("R2D2", &["R2D2"]), "R2D2 2");
        let long = "é".repeat(NAME_MAX);
        let second = next_name(&long, &[&long]);
        assert_eq!(second, format!("{} 2", "é".repeat(NAME_MAX - 2)));
        assert!(next_name(&long, &[&long, &second]).ends_with(" 3"));
        for color in Looks::nth(0).colors().map(|(one, _)| one.color()) {
            let bot = Bot { id: "devbox/b1".into(), name: "Scout".into(), color: color.into(), ..Bot::default() };
            let copy = Draft::copy_of(&bot, &["Scout"]);
            assert_ne!(copy.looks.color(), color);
            assert_eq!((copy.host.as_deref(), copy.name.as_str()), (Some("devbox"), "Scout 2"));
            assert_eq!(copy.copy, Some(CopyOf { bot: bot.id, memory: false }));
        }
    }
}
