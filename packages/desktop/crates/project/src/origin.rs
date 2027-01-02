//! Whether two git origin URLs name one repository.

/// `origin` as git clones it with the GitHub login each sandbox gets: GitHub's SSH forms become HTTPS, any other
/// URL stays as it is.
pub fn https_url(origin: &str) -> String {
    let origin = origin.trim();
    match origin
        .strip_prefix("git@github.com:")
        .or_else(|| origin.strip_prefix("ssh://git@github.com/"))
        .or_else(|| origin.strip_prefix("ssh://git@github.com:22/"))
        .or_else(|| origin.strip_prefix("ssh://git@ssh.github.com:443/"))
    {
        Some(path) => format!("https://github.com/{}.git", path.trim_end_matches('/').trim_end_matches(".git")),
        None => origin.to_string(),
    }
}

/// The origin URL without what differs between two clones of one repository: a trailing `.git` or `/`, and GitHub's
/// SSH form against its HTTPS one, which is how a sandbox clones what this Mac cloned over SSH.
pub fn same_origin(a: &str, b: &str) -> bool {
    let norm = |u: &str| https_url(u).trim_end_matches('/').trim_end_matches(".git").to_lowercase();
    norm(a) == norm(b)
}

pub fn github_repo(origin: &str) -> Option<String> {
    let url = https_url(&origin.to_ascii_lowercase());
    let path = if let Some(remote) = url.strip_prefix("https://") {
        let (authority, path) = remote.split_once('/')?;
        if !matches!(authority.rsplit('@').next()?, "github.com" | "github.com:443") {
            return None;
        }
        path
    } else {
        let (account, path) = url.strip_prefix("git@github.com-")?.split_once(':')?;
        if account.is_empty() || !account.bytes().all(|c| c.is_ascii_alphanumeric() || matches!(c, b'-' | b'_')) {
            return None;
        }
        path
    };
    let repo = path.trim_end_matches('/').trim_end_matches(".git");
    let (owner, name) = repo.split_once('/')?;
    let valid = |s: &str| !s.is_empty() && s.bytes().all(|b| b.is_ascii_alphanumeric() || matches!(b, b'-' | b'_' | b'.'));
    (valid(owner) && valid(name)).then(|| repo.to_string())
}

#[cfg(test)]
mod tests {
    use super::{github_repo, https_url, same_origin};

    #[test]
    fn github_ssh_origins_become_https_and_others_stay() {
        assert_eq!(https_url("git@github.com:me/app.git"), "https://github.com/me/app.git");
        assert_eq!(https_url("git@github.com:me/app"), "https://github.com/me/app.git");
        assert_eq!(https_url("ssh://git@github.com/me/app"), "https://github.com/me/app.git");
        assert_eq!(https_url("ssh://git@github.com/me/app.git/"), "https://github.com/me/app.git");
        assert_eq!(https_url("https://github.com/me/app"), "https://github.com/me/app");
        assert_eq!(https_url("/srv/origin.git"), "/srv/origin.git");
    }

    #[test]
    fn origins_match_without_a_trailing_git_or_slash() {
        assert!(same_origin("git@github.com:me/app.git", "git@github.com:me/app"));
        assert!(same_origin("https://github.com/Me/App/", "https://github.com/me/app.git"));
        assert!(!same_origin("git@github.com:me/app", "git@github.com:me/api"));
    }

    #[test]
    fn github_ssh_and_https_origins_of_one_repo_match_and_other_hosts_stay_apart() {
        assert!(same_origin("git@github.com:me/app.git", "https://github.com/me/app"));
        assert!(same_origin("ssh://git@github.com/me/app/", "https://github.com/ME/app.git"));
        assert!(!same_origin("git@gitlab.com:me/app", "https://gitlab.com/me/app"));
        assert!(!same_origin("/srv/a.git", "/srv/b.git"));
    }

    #[test]
    fn github_projects_use_the_full_owner_and_repo_across_clone_formats() {
        for origin in [
            "git@github.com:Acme/App.git",
            "git@github.com-me:acme/App.git",
            "ssh://git@github.com/acme/App.git/",
            "ssh://git@ssh.github.com:443/acme/app.git",
            "ssh://git@github.com:22/acme/app.git",
            "https://me@github.com/acme/app.git",
            "https://github.com:443/Acme/App.git",
            "https://github.com/acme/app",
        ] {
            assert_eq!(github_repo(origin).as_deref(), Some("acme/app"));
        }
        for origin in [
            "https://gitlab.com/acme/app",
            "https://github.com@elsewhere.example/acme/app",
            "https://github.com.example/acme/app",
            "ssh://git@github.com:2222/acme/app.git",
            "git@other.github.com:acme/app",
            "git@github.com-bad.example:acme/app",
            "/repos/acme/app",
            "https://github.com/acme/app repo:other",
            "",
        ] {
            assert_eq!(github_repo(origin), None);
        }
    }
}
