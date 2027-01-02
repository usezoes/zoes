use crate::git_ui::gh_accounts::Gh;
use crate::util::run_login;
use git::github::{self, Login};
use git::triage::{Found, SEARCHES, read, search_argv};

/// A machine `gh` runs on, and a folder there to run it in.
#[derive(Clone, Debug)]
pub(crate) struct Machine {
    pub(crate) name: String,
    pub(crate) dir: String,
    /// This Mac, whose `gh` missing is worth saying; a host may well do without.
    pub(crate) here: bool,
}

/// This Mac, then each host once, at the first of `projects` on it.
pub(super) fn machines(here: &str, projects: Vec<String>, name: impl Fn(&str) -> String) -> Vec<Machine> {
    let mut all = vec![Machine { name: here.into(), dir: "/".into(), here: true }];
    for dir in projects {
        let Some(host) = hosts::split(&dir).0 else { continue };
        if all.iter().all(|m| hosts::split(&m.dir).0 != Some(host)) {
            all.push(Machine { name: name(host), dir, here: false });
        }
    }
    all
}

/// An account and where to act as it: on the first machine that could just sign in to it, else the first that has it.
#[derive(Clone)]
pub(super) struct Account {
    pub(super) login: String,
    pub(super) gh: Gh,
    pub(super) dir: String,
    pub(super) machines: Vec<String>,
    /// The machine it acts on isn't connected, so only what was last read there shows.
    pub(super) away: bool,
}

/// A machine with no account to read, and why.
#[derive(Clone, Debug, PartialEq)]
pub(super) struct Absent {
    pub(super) machine: String,
    pub(super) installed: bool,
}

pub(super) struct Loaded {
    pub(super) accounts: Vec<Account>,
    pub(super) absent: Vec<Absent>,
    pub(super) found: Vec<(String, Result<Found, String>)>,
    /// The hosts whose `gh` didn't answer, most likely as they aren't connected.
    pub(super) silent: Vec<String>,
}

impl Loaded {
    /// Keeps each account of `before` that acts on a host which didn't answer now, as one that couldn't be read.
    pub(super) fn keep(&mut self, before: &[Account]) {
        for account in before.iter().filter(|a| hosts::split(&a.dir).0.is_some_and(|host| self.silent.iter().any(|s| s == host))) {
            if self.accounts.iter().all(|a| a.login != account.login) {
                self.found.push((account.login.clone(), Err("Its machine isn't connected.".into())));
                self.accounts.push(Account { away: true, ..account.clone() });
            }
        }
    }
}

/// What a machine's `gh` told: whether it is installed, and the accounts it keeps.
struct Told {
    machine: Machine,
    installed: bool,
    logins: Vec<Login>,
}

/// Each login once with every machine it's on, in the order the machines list them, and the machines with none. One `gh` couldn't sign in
/// to stays, as it may only have been offline; its search tells.
fn accounts(told: &[Told], gh: &Gh) -> (Vec<Account>, Vec<Absent>) {
    let mut logins: Vec<(&Machine, &Login)> = told.iter().flat_map(|t| t.logins.iter().map(|l| (&t.machine, l))).collect();
    logins.sort_by_key(|(_, login)| login.failed);
    let mut all: Vec<Account> = Vec::new();
    for (machine, Login { name, .. }) in logins {
        match all.iter_mut().find(|a| a.login == *name) {
            Some(known) => known.machines.push(machine.name.clone()),
            None => all.push(Account { login: name.clone(), gh: gh.acting(name), dir: machine.dir.clone(), machines: vec![machine.name.clone()], away: false }),
        }
    }
    let absent = told.iter().filter(|t| t.logins.is_empty() && (t.installed || t.machine.here));
    (all, absent.map(|t| Absent { machine: t.machine.name.clone(), installed: t.installed }).collect())
}

fn search(account: &Account, repos: &[String]) -> Result<Found, String> {
    if repos.is_empty() {
        return Ok(Found::default());
    }
    let answers: Vec<Result<String, String>> = std::thread::scope(|s| {
        let runs = SEARCHES.map(|q| s.spawn(move || account.gh.run(&search_argv(q, repos), &account.dir, "")));
        runs.into_iter().map(|r| r.join().unwrap_or_else(|_| Err("The search stopped.".into()))).collect()
    });
    let [involved, asked, closed] = answers.try_into().expect("one answer per search");
    read(&account.login, [&involved?, &asked?, &closed?]).ok_or_else(|| "GitHub's answer couldn't be read.".to_string())
}

/// Asks every machine who is signed in, then GitHub what each of them has. Blocks on `gh`, so only off the UI thread.
pub(super) fn load(machines: Vec<Machine>, gh: &Gh, repos: &[String]) -> Loaded {
    let told: Vec<Told> = std::thread::scope(|s| {
        let runs: Vec<_> = machines
            .into_iter()
            .map(|machine| {
                s.spawn(move || {
                    let installed = run_login(github::VERSION, &machine.dir, "").is_ok();
                    let logins = github::logins(&run_login(github::AUTH, &machine.dir, ""));
                    Told { machine, installed, logins }
                })
            })
            .collect();
        runs.into_iter().filter_map(|r| r.join().ok()).collect()
    });
    let silent = told.iter().filter(|t| !t.installed).filter_map(|t| hosts::split(&t.machine.dir).0.map(str::to_string)).collect();
    let (accounts, absent) = accounts(&told, gh);
    let found = std::thread::scope(|s| {
        let runs: Vec<_> = accounts.iter().map(|a| (a.login.clone(), s.spawn(move || search(a, repos)))).collect();
        runs.into_iter().map(|(login, r)| (login, r.join().unwrap_or_else(|_| Err("The search stopped.".into())))).collect()
    });
    Loaded { accounts, absent, found, silent }
}

#[cfg(test)]
mod tests {
    use super::{Absent, Loaded, Machine, Told, accounts, machines};
    use crate::git_ui::gh_accounts::GhAccounts;
    use git::github::Login;

    fn machine(name: &str, dir: &str) -> Machine {
        Machine { name: name.into(), dir: dir.into(), here: dir == "/" }
    }

    fn told(name: &str, dir: &str, logins: &[&str]) -> Told {
        let logins = logins.iter().enumerate().map(|(i, l)| Login { name: l.to_string(), active: i == 0, failed: false }).collect();
        Told { machine: machine(name, dir), installed: true, logins }
    }

    #[test]
    fn each_host_is_asked_once_from_its_first_project() {
        let projects = ["/code/app", "//vps/a", "//vps/b", "//box/c"].map(String::from).to_vec();
        let got: Vec<_> = machines("This Mac", projects, str::to_uppercase).into_iter().map(|m| (m.name, m.dir, m.here)).collect();
        assert_eq!(got, [("This Mac", "/", true), ("VPS", "//vps/a", false), ("BOX", "//box/c", false)].map(|(n, d, h)| (n.to_string(), d.to_string(), h)));
    }

    #[test]
    fn an_account_on_two_machines_shows_once_and_acts_from_the_first() {
        let told = [told("This Mac", "/", &["me", "work"]), told("vps", "//vps/app", &["work", "bot"])];
        let (all, absent) = accounts(&told, &GhAccounts::default().gh(None));
        let got: Vec<_> = all.iter().map(|a| (a.login.as_str(), a.dir.as_str(), a.machines.join(","))).collect();
        assert_eq!(got, [("me", "/", "This Mac".into()), ("work", "/", "This Mac,vps".into()), ("bot", "//vps/app", "vps".to_string())]);
        assert!(absent.is_empty());
        assert_eq!(all[1].gh.account(), Some("work"));
    }

    #[test]
    fn a_machine_signed_out_is_named_and_a_host_without_gh_isnt() {
        let missing = |name: &str, dir: &str| Told { installed: false, ..told(name, dir, &[]) };
        let told = [missing("This Mac", "/"), told("vps", "//vps/a", &[]), missing("box", "//box/a")];
        let absent = |m: &str, installed| Absent { machine: m.into(), installed };
        assert_eq!(accounts(&told, &GhAccounts::default().gh(None)).1, [absent("This Mac", false), absent("vps", true)]);
    }

    #[test]
    fn an_account_gh_cant_sign_in_to_stays_and_acts_from_a_machine_where_it_can() {
        let failed = |mut told: Told, name: &str| {
            told.logins.iter_mut().filter(|l| l.name == name).for_each(|l| l.failed = true);
            told
        };
        let told =
            [failed(told("This Mac", "/", &["work", "me"]), "work"), told("vps", "//vps/app", &["work"]), failed(told("box", "//box/a", &["bot"]), "bot")];
        let (all, absent) = accounts(&told, &GhAccounts::default().gh(None));
        let got: Vec<_> = all.iter().map(|a| (a.login.as_str(), a.dir.as_str(), a.machines.join(","))).collect();
        assert_eq!(got, [("me", "/", "This Mac".into()), ("work", "//vps/app", "vps,This Mac".into()), ("bot", "//box/a", "box".to_string())]);
        assert!(absent.is_empty());
    }

    #[test]
    fn an_account_on_a_host_that_left_stays_until_the_host_is_asked_or_removed() {
        let read = |told: &[Told]| accounts(told, &GhAccounts::default().gh(None)).0;
        let before = read(&[told("This Mac", "/", &["me"]), told("vps", "//vps/app", &["bot", "me"]), told("box", "//box/a", &["old"])]);
        let kept = |now: &[Told]| {
            let mut loaded = Loaded { accounts: read(now), absent: vec![], found: vec![], silent: vec!["vps".into()] };
            loaded.keep(&before);
            let unread = loaded.found.iter().filter(|(_, f)| f.is_err()).count();
            (loaded.accounts.into_iter().map(|a| (a.login, a.away)).collect::<Vec<_>>(), unread)
        };
        assert_eq!(kept(&[told("This Mac", "/", &["me"])]), (vec![("me".into(), false), ("bot".into(), true)], 1));
        assert_eq!(kept(&[told("This Mac", "/", &["bot"])]), (vec![("bot".into(), false)], 0));
    }
}
