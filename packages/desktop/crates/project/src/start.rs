#[derive(Clone, Copy, Debug, PartialEq)]
pub enum Reach {
    Online,
    Connecting,
    Offline,
}

#[derive(Clone, Debug, PartialEq)]
pub enum Blocker {
    Unreachable(Reach),
    Elsewhere,
    /// The machine's pocketd finds no CLI for the picked agent.
    NotInstalled,
    Agent,
    Capability(String),
}

pub fn checkout<'a>(checkouts: &'a [String], machine: Option<&str>) -> Option<&'a str> {
    checkouts.iter().find(|p| hosts::split(p).0 == machine).map(String::as_str)
}

/// `installed` is pocketd's word on the picked agent's CLI, none until it has said.
pub fn blocker(has_project: bool, reach: Reach, installed: Option<bool>, signed_in: bool) -> Option<Blocker> {
    if reach != Reach::Online {
        Some(Blocker::Unreachable(reach))
    } else if !has_project {
        Some(Blocker::Elsewhere)
    } else if installed == Some(false) {
        Some(Blocker::NotInstalled)
    } else {
        (!signed_in).then_some(Blocker::Agent)
    }
}

pub fn unreachable_notice(name: &str) -> String {
    format!("{name} is offline. Its agents keep running there.")
}

pub fn safe_origin(origin: &str) -> bool {
    let Some((scheme, rest)) = origin.split_once("://") else { return true };
    let authority = rest.split_once('/').map_or(rest, |(authority, _)| authority);
    let Some((user, _)) = authority.rsplit_once('@') else { return true };
    scheme.eq_ignore_ascii_case("ssh") && !user.contains(':')
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn offline_blocks_before_a_missing_project_and_a_missing_account() {
        assert_eq!(blocker(false, Reach::Offline, Some(false), false), Some(Blocker::Unreachable(Reach::Offline)));
        assert_eq!(blocker(false, Reach::Connecting, Some(false), false), Some(Blocker::Unreachable(Reach::Connecting)));
        assert_eq!(blocker(false, Reach::Online, Some(false), false), Some(Blocker::Elsewhere));
    }

    #[test]
    fn an_account_is_needed_only_after_the_machine_has_the_project() {
        assert_eq!(blocker(true, Reach::Online, Some(true), false), Some(Blocker::Agent));
        assert_eq!(blocker(true, Reach::Online, Some(true), true), None);
    }

    #[test]
    fn a_missing_cli_blocks_before_sign_in_even_with_an_account_left_behind() {
        assert_eq!(blocker(true, Reach::Online, Some(false), false), Some(Blocker::NotInstalled));
        assert_eq!(blocker(true, Reach::Online, Some(false), true), Some(Blocker::NotInstalled));
    }

    #[test]
    fn a_machine_that_has_not_said_what_it_has_is_not_called_not_installed() {
        assert_eq!(blocker(true, Reach::Online, None, false), Some(Blocker::Agent));
        assert_eq!(blocker(true, Reach::Online, None, true), None);
    }

    #[test]
    fn the_offline_note_keeps_the_agents_on_their_machine() {
        assert_eq!(unreachable_notice("vps"), "vps is offline. Its agents keep running there.");
    }

    #[test]
    fn a_checkout_is_picked_by_machine_without_falling_back_to_another_project() {
        let checkouts = ["/me/app", "//vps/renamed"].map(String::from);
        assert_eq!(checkout(&checkouts, Some("vps")), Some("//vps/renamed"));
        assert_eq!(checkout(&checkouts, Some("other")), None);
        assert_eq!(checkout(&checkouts, None), Some("/me/app"));
    }
    #[test]
    fn setup_never_sends_a_password_or_token_inside_a_git_url() {
        assert!(!safe_origin("https://user:token@github.com/me/app.git"));
        assert!(!safe_origin("http://token@github.com/me/app.git"));
        assert!(!safe_origin("ssh://git:secret@github.com/me/app.git"));
        assert!(safe_origin("https://github.com/me/app.git"));
        assert!(safe_origin("git@github.com:me/app.git"));
        assert!(safe_origin("ssh://git@github.com/me/app.git"));
    }
}
