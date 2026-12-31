//! Settings listed and changed by key, for the `zoes` command and for agents.
use super::Section;
use super::catalog::{self, Apply, Config, Control, Setting};
use crate::desktop::Desktop;
use crate::themes::Custom;
use crate::util::untilde_in;
use agents::app_settings::{Kind, Op, Range, Request, Setting as Listed};
use gpui_kit::{App, Context, Window};
use store::Store;

/// What is installed here, which decides what some settings take.
pub(crate) struct Known<'a> {
    pub live: &'a agents::Agents,
    pub themes: &'a [Custom],
    pub fonts: &'a [String],
    /// The efforts of the model an agent starts with.
    pub efforts: &'a dyn Fn(&str) -> Vec<String>,
}

/// The values a row its section draws takes; `Scripted::set` may refuse more.
#[derive(Clone, Copy)]
pub(crate) enum Takes {
    Switch,
    Number(Range),
    /// One of these; empty while what it takes isn't known.
    OneOf(fn(&Known) -> Vec<String>),
    Text,
    /// Text the check passes. It reads the disk, so it never runs on the UI thread.
    Checked(fn(&str) -> Result<(), String>),
}

/// How a row its section draws is read and written by key.
#[derive(Clone, Copy)]
pub(crate) struct Scripted {
    pub get: fn(&Store) -> String,
    pub takes: Takes,
    pub set: fn(&mut Store, &str, &Known) -> Result<(), String>,
}

/// Stands for an unset model, effort, font or color.
pub(crate) const DEFAULT: &str = "default";

pub(crate) fn or_default(value: &str) -> String {
    if value.is_empty() { DEFAULT.into() } else { value.into() }
}

/// Refuses what a command line would read as a flag or as several words.
pub(crate) fn name(value: &str) -> Result<String, String> {
    match value {
        v if v.is_empty() || v.starts_with('-') || v.contains(|c: char| c.is_whitespace() || c.is_control()) => Err(format!("{v:?} isn't a name")),
        v => Ok(v.into()),
    }
}

pub(crate) fn name_or_default(value: &str) -> Result<String, String> {
    if value == DEFAULT { Ok(String::new()) } else { name(value) }
}

fn slug(label: &str) -> String {
    let words: String = label.chars().filter(|c| !matches!(c, '\'' | '\u{2019}')).map(|c| if c.is_alphanumeric() { c } else { ' ' }).collect();
    words.split_whitespace().map(str::to_lowercase).collect::<Vec<_>>().join("-")
}

fn on_off(on: bool) -> String {
    if on { "on" } else { "off" }.into()
}

fn on(value: &str) -> Option<bool> {
    match value.to_lowercase().as_str() {
        "on" | "true" => Some(true),
        "off" | "false" => Some(false),
        _ => None,
    }
}

fn names(setting: &Setting, options: &[&str]) -> Vec<String> {
    match setting.names {
        Some(names) => names.iter().map(|n| n.to_string()).collect(),
        None => options.iter().map(|o| slug(o)).collect(),
    }
}

fn all() -> impl Iterator<Item = (Section, &'static Setting)> {
    Section::every().flat_map(|s| s.rows().iter().map(move |r| (s, r)))
}

fn describe(section: Section, setting: &'static Setting, store: &Store, known: &Known) -> Option<Listed> {
    let defaults = catalog::defaults();
    let (kind, value, default, options, range) = match setting.control {
        Control::Switch { get, .. } => (Kind::Switch, on_off(get(store)), on_off(get(defaults)), Vec::new(), None),
        Control::Choice { options, get, .. } => {
            let names = names(setting, options);
            let (now, default) = (names[setting.chosen(store, known.live)].clone(), names[get(defaults)].clone());
            let listed = names.into_iter().enumerate().filter(|(i, _)| setting.lists(store, known.live, *i)).map(|(_, n)| n).collect();
            (Kind::Choice, now, default, listed, None)
        }
        Control::Stepper { min, max, step, unit, get, .. } => {
            (Kind::Number, get(store).to_string(), get(defaults).to_string(), Vec::new(), Some(Range { min, max, step, unit }))
        }
        Control::Text { get, .. } | Control::Path { get, .. } => (Kind::Text, get(store), get(defaults), Vec::new(), None),
        Control::Custom(_) => {
            let s = setting.scripted?;
            let (kind, options, range) = match s.takes {
                Takes::Switch => (Kind::Switch, Vec::new(), None),
                Takes::Number(range) => (Kind::Number, Vec::new(), Some(range)),
                Takes::OneOf(options) => match options(known) {
                    options if options.is_empty() => (Kind::Text, options, None),
                    options => (Kind::Choice, options, None),
                },
                Takes::Text | Takes::Checked(_) => (Kind::Text, Vec::new(), None),
            };
            (kind, (s.get)(store), (s.get)(defaults), options, range)
        }
    };
    let (key, group, label, hint, user_only) = (setting.id, setting.group, setting.label, setting.hint, setting.user_only);
    Some(Listed { key, section: section.id(), group, label, hint, kind, value, default, options, range, user_only })
}

fn list(store: &Store, known: &Known) -> Vec<Listed> {
    all().filter_map(|(section, setting)| describe(section, setting, store, known)).collect()
}

fn wanted(req: &Request, store: &Store) -> Result<(Section, &'static Setting), String> {
    let key = req.key.as_str();
    let found = all().filter(|(_, r)| !matches!(r.control, Control::Custom(_)) || r.scripted.is_some()).find(|(_, r)| r.id == key);
    let Some((section, setting)) = found else { return Err(format!("No setting has the key {key:?}")) };
    if req.by_agent && setting.user_only {
        let change = if req.op == Op::Reset { format!("reset {key}") } else { format!("set {key} {:?}", req.value) };
        return Err(format!("Only the user can change {key}: in Settings, or with `zoes setting {change}` in a terminal outside Zoes"));
    }
    if let Some(off) = setting.off_in(store) {
        return Err(format!("{key} can't change now: {}", off.reason.trim_end_matches([' ', '\u{b7}'])));
    }
    Ok((section, setting))
}

fn number(key: &str, value: &str, Range { min, max, step, .. }: Range) -> Result<i32, String> {
    let steps = if step > 1 { format!(" in steps of {step}") } else { String::new() };
    value.parse().ok().filter(|n| (min..=max).contains(n) && (n - min) % step == 0).ok_or(format!("{key} is a number from {min} to {max}{steps}"))
}

fn full(path: &str) -> String {
    untilde_in(path, &crate::modals::form::home())
}

/// What the disk says against the value `req` sets.
fn check_on_disk(setting: &Setting, req: &Request) -> Result<(), String> {
    let (key, value) = (setting.id, req.value.as_str());
    if req.op == Op::Reset {
        return Ok(());
    }
    match (setting.control, setting.scripted) {
        (Control::Path { .. }, _) => {
            let path = std::path::PathBuf::from(full(value));
            if value.is_empty() || path.is_absolute() && path.is_dir() {
                Ok(())
            } else {
                Err(format!("{key} is the full path of a folder, and {value:?} isn't one"))
            }
        }
        (_, Some(Scripted { takes: Takes::Checked(check), .. })) => check(value).map_err(|why| format!("{key}: {why}")),
        _ => Ok(()),
    }
}

/// The setting `req` changes, and what pocketd must save of it.
fn plan(req: &Request, store: &Store, known: &Known) -> Result<(&'static Setting, Option<Config>), String> {
    let (_, setting) = wanted(req, store)?;
    let mut after = store.settings_view();
    change(setting, req, &mut after, known)?;
    Ok((setting, setting.mirrors.map(|config| config(&after))))
}

fn change(setting: &'static Setting, req: &Request, store: &mut Store, known: &Known) -> Result<(), String> {
    if req.op == Op::Reset {
        setting.reset_to_default(store);
        return Ok(());
    }
    let (key, value) = (setting.id, req.value.as_str());
    let one_of = |options: &[String]| format!("{key} is one of {}", options.join(", "));
    match setting.control {
        Control::Switch { set, .. } => set(store, on(value).ok_or(format!("{key} is on or off"))?),
        Control::Choice { options, set, .. } => {
            let names = names(setting, options);
            let listed = |i: &usize| setting.lists(store, known.live, *i);
            let picked = (0..names.len()).filter(listed).find(|i| names[*i] == value || slug(options[*i]) == slug(value));
            let Some(i) = picked else { return Err(one_of(&(0..names.len()).filter(listed).map(|i| names[i].clone()).collect::<Vec<_>>())) };
            set(store, i)
        }
        Control::Stepper { min, max, step, unit, set, .. } => set(store, number(key, value, Range { min, max, step, unit })?),
        Control::Text { set, .. } => set(store, value.into()),
        Control::Path { set, .. } => set(store, full(value)),
        Control::Custom(_) => {
            let Some(s) = setting.scripted else { return Err(format!("{key} changes only in Settings")) };
            let value = match s.takes {
                Takes::Switch => on_off(on(value).ok_or(format!("{key} is on or off"))?),
                Takes::Number(range) => number(key, value, range)?.to_string(),
                Takes::OneOf(options) => {
                    let options = options(known);
                    match options.iter().find(|o| o.eq_ignore_ascii_case(value)) {
                        Some(option) => option.clone(),
                        None if options.is_empty() => value.into(),
                        None => return Err(one_of(&options)),
                    }
                }
                Takes::Text | Takes::Checked(_) => value.into(),
            };
            (s.set)(store, &value, known).map_err(|why| format!("{key}: {why}"))?
        }
    }
    Ok(())
}

impl Desktop {
    pub(crate) fn on_setting_request(&mut self, req: Request, window: &mut Window, cx: &mut Context<Self>) {
        if req.op == Op::List {
            let listed = self.with_known(cx, |d, known| list(&d.store, known));
            return self.outbox.local.setting_result(&req.id, Ok(listed));
        }
        let (setting, config) = match self.with_known(cx, |d, known| plan(&req, &d.store, known)) {
            Ok(plan) => plan,
            Err(why) => return self.outbox.local.setting_result(&req.id, Err(why)),
        };
        if let Some(config) = config.filter(|_| !self.capturing) {
            return self.change_kept(setting, config, req, window, cx);
        }
        cx.spawn_in(window, async move |this, cx| {
            let asked = req.clone();
            let checked = cx.background_executor().spawn(async move { check_on_disk(setting, &asked) }).await;
            this.update_in(cx, |d, window, cx| {
                let changed = checked.and_then(|()| d.change_setting(&req, setting.effect, window, cx));
                d.outbox.local.setting_result(&req.id, changed);
            })
            .ok();
        })
        .detach();
    }

    /// Changes a row pocketd keeps too, and puts it back when pocketd refuses.
    fn change_kept(&mut self, setting: &'static Setting, config: Config, req: Request, window: &mut Window, cx: &mut Context<Self>) {
        let before = self.store.settings_view();
        let changed = match self.change_setting(&req, None, window, cx) {
            Ok(changed) => changed,
            Err(why) => return self.outbox.local.setting_result(&req.id, Err(why)),
        };
        let saved = self.save_config(config.clone(), cx);
        cx.spawn_in(window, async move |this, cx| {
            let saved = saved.await;
            this.update_in(cx, |d, window, cx| {
                if saved.is_ok() {
                    if let Some(effect) = setting.effect {
                        effect(d, cx);
                    }
                } else {
                    // A newer change has its own request; putting `before` back would undo it.
                    if setting.mirrors.is_some_and(|now| now(&d.store) == config) {
                        setting.restore(&mut d.store, &before);
                        if let Ok((section, _)) = wanted(&req, &d.store) {
                            d.show_moved(section, window, cx);
                        }
                    }
                    d.load_host(cx);
                }
                d.outbox.local.setting_result(&req.id, saved.map(|()| changed));
            })
            .ok();
        })
        .detach();
    }

    fn change_setting(&mut self, req: &Request, effect: Option<Apply>, window: &mut Window, cx: &mut Context<Self>) -> Result<Vec<Listed>, String> {
        let (section, setting) = wanted(req, &self.store)?;
        let view = self.store.settings_view();
        let mut store = std::mem::replace(&mut self.store, view);
        let changed = self.with_known(cx, |_, known| change(setting, req, &mut store, known));
        self.store = store;
        changed?;
        if let Some(effect) = effect {
            effect(self, cx);
        }
        self.show_moved(section, window, cx);
        Ok(self.with_known(cx, |d, known| describe(section, setting, &d.store, known)).into_iter().collect())
    }

    fn with_known<T>(&self, cx: &App, with: impl FnOnce(&Self, &Known) -> T) -> T {
        let settings = self.settings.read(cx);
        let efforts = |provider: &str| self.launch_efforts(provider, "");
        with(self, &Known { live: &self.agents, themes: &self.themes.custom, fonts: &settings.fonts, efforts: &efforts })
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::collections::BTreeSet;

    fn with_known<T>(with: impl FnOnce(&Known) -> T) -> T {
        let fonts = ["Inter", "Geist Mono", "JetBrains Mono"].map(String::from);
        with(&Known {
            live: &agents::Agents::default(),
            themes: &[],
            fonts: &fonts,
            efforts: &|p| if p == "claude" { vec!["low".into(), "max".into()] } else { Vec::new() },
        })
    }

    fn request(op: Op, key: &str, value: &str) -> Request {
        Request { id: "r".into(), op, key: key.into(), value: value.into(), by_agent: false }
    }

    fn apply(store: &mut Store, req: &Request) -> Result<String, String> {
        with_known(|known| {
            let (section, setting) = wanted(req, store)?;
            check_on_disk(setting, req)?;
            change(setting, req, store, known)?;
            Ok(describe(section, setting, store, known).unwrap().value)
        })
    }

    fn set(store: &mut Store, key: &str, value: &str) -> Result<String, String> {
        apply(store, &request(Op::Set, key, value))
    }

    #[test]
    fn each_listed_key_names_one_setting() {
        let listed = with_known(|known| list(&Store::default(), known));
        let keys: BTreeSet<_> = listed.iter().map(|s| s.key).collect();
        assert_eq!(keys.len(), listed.len());
        assert!(!keys.contains("star") && !keys.contains("preview"), "a row with no value isn't a setting");
    }

    #[test]
    fn every_listed_value_can_be_set_again_and_every_option_sticks() {
        let mut store = Store::default();
        for s in with_known(|known| list(&store, known)) {
            // A login's home folders may be missing where tests run, and the opacity row is off in a light theme.
            if ["worktree-folder", "clone-folder", "glass"].contains(&s.key) {
                continue;
            }
            assert_eq!(set(&mut store, s.key, &s.value), Ok(s.value.clone()), "{}", s.key);
            for option in &s.options {
                assert_eq!(set(&mut store, s.key, option).as_ref(), Ok(option), "{}", s.key);
            }
            assert_eq!(apply(&mut store, &request(Op::Reset, s.key, "")).as_ref(), Ok(&s.default), "{}", s.key);
        }
    }

    #[test]
    fn a_value_out_of_reach_is_refused_and_changes_nothing() {
        let mut store = Store::default();
        for (key, value, why) in [
            ("scrollback", "999", "scrollback is a number from 1000 to 100000 in steps of 1000"),
            ("scrollback", "1500", "scrollback is a number from 1000 to 100000 in steps of 1000"),
            ("tab-width", "wide", "tab-width is a number from 1 to 8"),
            ("sounds", "loud", "sounds is on or off"),
            ("autosave", "hourly", "autosave is one of off, after-1-second, when-focus-changes"),
            ("default-agent", "hermes", "default-agent is one of claude, codex"),
            ("claude-model", "--dangerous", "claude-model: \"--dangerous\" isn't a name"),
            ("code-font", "Comic Sans", "code-font: \"Comic Sans\" isn't an installed font this takes"),
            ("accent", "blue", "accent: \"blue\" isn't a color like #3E8EF7"),
            ("chat-sleep", "1441", "chat-sleep is a number from 0 to 1440"),
            ("phone-port", "80", "phone-port is a number from 1024 to 65535"),
            ("claude-enabled", "maybe", "claude-enabled is on or off"),
            ("claude-effort", "high", "claude-effort is one of default, low, max"),
            ("clone-folder", "code", "clone-folder is the full path of a folder, and \"code\" isn't one"),
            ("shortcuts", "x", "No setting has the key \"shortcuts\""),
            ("scrolback", "2000", "No setting has the key \"scrolback\""),
        ] {
            assert_eq!(set(&mut store, key, value), Err(why.into()), "{key}");
        }
        assert!(set(&mut store, "shell-path", "/no/such/shell").unwrap_err().starts_with("shell-path: /no/such/shell isn't a program"));
        assert!(store.settings_unchanged(&Store::default()));
    }

    #[test]
    fn a_value_reads_as_its_row_shows_it_or_as_its_name() {
        let mut store = Store::default();
        for value in ["After 1 second", "after-1-second"] {
            assert_eq!(set(&mut store, "autosave", value), Ok("after-1-second".into()));
        }
        assert_eq!(set(&mut store, "default-agent", "Codex"), Ok("codex".into()));
        assert_eq!(set(&mut store, "code-font", "jetbrains mono"), Ok("JetBrains Mono".into()));
        assert_eq!(set(&mut store, "claude-model", "opus"), Ok("opus".into()));
        assert_eq!(set(&mut store, "claude-model", "default"), Ok("default".into()));
        assert_eq!(set(&mut store, "claude-resume-args", "--resume"), Ok("--resume".into()));
        assert_eq!(set(&mut store, "remote", "default"), Ok("default".into()));
        let usual = apply(&mut store, &request(Op::Reset, "clone-folder", ""));
        assert_eq!(set(&mut store, "clone-folder", ""), usual);
    }

    #[test]
    fn pocketd_saves_what_it_keeps_before_the_row_moves() {
        let store = Store::default();
        let sent = |key, value| with_known(|known| plan(&request(Op::Set, key, value), &store, known).map(|(_, config)| config));
        assert_eq!(sent("resume-agents", "off"), Ok(Some(("restore.resumeAgents".into(), "false".into()))));
        assert_eq!(sent("claude-command", "/opt/claude"), Ok(Some(("claude.command".into(), "/opt/claude".into()))));
        assert_eq!(sent("scrollback", "20000"), Ok(None));
        assert!(store.settings_unchanged(&Store::default()));
    }

    #[test]
    fn the_last_agent_on_stays_on() {
        let mut store = Store::default();
        assert_eq!(set(&mut store, "codex-enabled", "off"), Ok("off".into()));
        assert!(set(&mut store, "claude-enabled", "off").is_err());
    }

    #[test]
    fn only_the_user_decides_what_agents_may_do_what_runs_and_what_leaves_the_machine() {
        let kept: Vec<_> = all().filter(|(section, r)| r.user_only && !matches!(section, Section::Provider(i) if *i > 0)).map(|(_, r)| r.id).collect();
        assert_eq!(
            kept,
            [
                "crash-reports",
                "usage-statistics",
                "default-agent",
                "permission-mode",
                "plan-mode",
                "suggest-next",
                "automation-agent",
                "automation-access",
                "reachable-from",
                "phone-port",
                "confirm-paste",
                "shell",
                "shell-path",
                "shell-args",
                "search-engine",
                "custom-search",
                "remote",
                "ai",
                "ai-agent",
                "ai-prompt",
                "claude-enabled",
                "claude-command",
                "claude-prompt-args",
                "claude-resume-args",
                "claude-fork-args",
            ]
        );
    }

    #[test]
    fn an_agent_changes_a_setting_unless_only_the_user_may() {
        let ask = |op, key, value| apply(&mut Store::default(), &Request { by_agent: true, ..request(op, key, value) });
        assert_eq!(ask(Op::Set, "scrollback", "20000"), Ok("20000".into()));
        let refused = |change| format!("Only the user can change permission-mode: in Settings, or with `zoes setting {change}` in a terminal outside Zoes");
        assert_eq!(ask(Op::Set, "permission-mode", "full"), Err(refused("set permission-mode \"full\"")));
        assert_eq!(ask(Op::Reset, "permission-mode", ""), Err(refused("reset permission-mode")));
        assert_eq!(set(&mut Store::default(), "permission-mode", "full"), Ok("full".into()));
    }
}
