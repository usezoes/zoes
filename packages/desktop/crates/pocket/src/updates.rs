use crate::actions::CheckForUpdates;
use crate::desktop::Desktop;
use futures::StreamExt;
use futures::channel::mpsc;
use gpui_kit::*;
use std::sync::mpsc::{Receiver, RecvTimeoutError};
use std::time::{Duration, Instant};
use store::Store;

#[cfg(target_os = "macos")]
mod dev;
#[cfg(not(target_os = "macos"))]
mod feed;
#[cfg(target_os = "macos")]
mod sparkle;

#[cfg(not(target_os = "macos"))]
use feed::Feed as Updater;

/// A version's release page, for "What's new".
pub fn release_url(version: &str) -> String {
    format!("https://github.com/mingo023/zoes/releases/tag/v{version}")
}

/// The folder of theme files to start a theme from: this release's, or main's in a dev build.
pub fn themes_url(version: &str) -> String {
    let at = if version == "dev" { "main".to_string() } else { format!("v{version}") };
    format!("https://github.com/mingo023/zoes/tree/{at}/packages/desktop/themes")
}

/// What the sidebar says about updates.
#[derive(Clone, Debug, PartialEq)]
pub enum Update {
    Idle,
    /// Downloaded and verified; installs at quit, or now on "Restart to update".
    Ready {
        version: String,
    },
    /// The app relaunched on `version`.
    WhatsNew {
        version: String,
    },
}

impl Update {
    pub fn ready(&mut self, version: String) {
        *self = Update::Ready { version };
    }

    #[cfg(target_os = "macos")]
    pub fn withdraw(&mut self) {
        if matches!(self, Update::Ready { .. }) {
            *self = Update::Idle;
        }
    }

    pub fn dismiss(&mut self) {
        if matches!(self, Update::WhatsNew { .. }) {
            *self = Update::Idle;
        }
    }
}

/// A release replacing an earlier install needs the service progress page even with What's new off.
pub(crate) fn after_install(version: &str, seen: Option<&str>, release: bool) -> bool {
    release && seen.is_some_and(|previous| previous != version)
}

#[cfg(target_os = "macos")]
fn notification(bundle_id: &str) -> String {
    format!("{bundle_id}.update.presented")
}

#[cfg(target_os = "macos")]
pub(crate) fn dismiss_legacy_overlay(window: &Window) {
    // Older releases started a separate window before quitting. Tell it about our first painted
    // frame so it leaves the update page visible instead of waiting for its 25-second timeout.
    // GPUI runs callbacks before drawing. Refresh once, then dismiss on the next frame.
    window.on_next_frame(|window, _| {
        window.refresh();
        window.on_next_frame(|_, _| {
            use objc2_foundation::{NSDistributedNotificationCenter, NSString};
            let name = NSString::from_str(&notification(channel::bundle_id()));
            let version = NSString::from_str(channel::version());
            // SAFETY: the distributed notification's object is a string.
            unsafe { NSDistributedNotificationCenter::defaultCenter().postNotificationName_object(&name, Some(&version)) }
        });
    });
}

/// What a launch on `version` has to say, recording it as seen. A first install has nothing new, nor does one told not to `announce`.
pub fn launch(version: &str, seen: &mut Option<String>, announce: bool) -> Update {
    match seen.replace(version.to_string()) {
        Some(was) if was != version && announce => Update::WhatsNew { version: version.into() },
        _ => Update::Idle,
    }
}

/// What the updater reports, read on the main thread.
pub enum Event {
    Ready(String),
    #[cfg(target_os = "macos")]
    Aborted,
    /// The ready update is no longer the one to install.
    #[cfg(target_os = "macos")]
    Withdrawn,
    /// What "Check now" found, when it isn't an update to install. Sparkle shows its own dialogs instead.
    Told(String),
    Failed(String),
}

/// Sparkle in a release build; in a Dev build CI made from main, main's newest build.
#[cfg(target_os = "macos")]
enum Updater {
    Sparkle(sparkle::Sparkle),
    Dev(dev::Dev),
}

#[cfg(target_os = "macos")]
impl Updater {
    fn start(tx: mpsc::UnboundedSender<Event>) -> Option<Self> {
        match channel::commit() {
            Some(commit) => dev::Dev::start(commit, tx).map(Self::Dev),
            None => sparkle::Sparkle::start(tx).map(Self::Sparkle),
        }
    }

    fn check(&self) {
        match self {
            Self::Sparkle(s) => s.check(),
            Self::Dev(d) => d.check(),
        }
    }

    fn configure(&self, automatic: bool, interval_secs: f64) {
        match self {
            Self::Sparkle(s) => s.configure(automatic, interval_secs),
            Self::Dev(d) => d.configure(automatic, interval_secs),
        }
    }

    /// Sparkle installs at quit by itself.
    fn at_exit(&self, automatic: bool) {
        if let Self::Dev(d) = self {
            d.at_exit(automatic);
        }
    }
}

enum Command {
    Check,
    Every(Duration),
}

/// The first look waits out the launch's own work.
const FIRST_CHECK: Duration = Duration::from_secs(60);

/// `look` hears whether it was asked for.
fn poll(rx: Receiver<Command>, mut look: impl FnMut(bool)) {
    let mut every = Duration::from_secs(6 * 3600);
    let mut last = None::<Instant>;
    let mut next = Instant::now() + FIRST_CHECK;
    loop {
        let asked = match rx.recv_timeout(next.saturating_duration_since(Instant::now())) {
            Ok(Command::Check) => true,
            Ok(Command::Every(d)) => {
                every = d;
                next = last.map_or(next, |l| l + every);
                continue;
            }
            Err(RecvTimeoutError::Timeout) => false,
            Err(RecvTimeoutError::Disconnected) => return,
        };
        look(asked);
        last = Some(Instant::now());
        next = Instant::now() + every;
    }
}

/// Sparkle usually quits the app as soon as the installer starts.
#[cfg(target_os = "macos")]
const QUIT_WITHIN: Duration = Duration::from_secs(6);

/// The sidebar's update state, and the updater when this build carries one: Sparkle on macOS, the release feed elsewhere.
pub struct Updates {
    pub update: Update,
    updater: Option<Updater>,
    #[cfg(target_os = "macos")]
    installing: Option<Task<()>>,
}

impl Updates {
    /// Starts the updater in a release build, and in a Dev build CI made from main; other dev builds have none, unless built against a feed to prove updates with.
    pub fn new(store: &mut Store, cx: &mut Context<Desktop>) -> Self {
        let mut updates = Self {
            update: Update::Idle,
            updater: None,
            #[cfg(target_os = "macos")]
            installing: None,
        };
        if !channel::updates_itself() && !updater::proof_feed() {
            return updates;
        }
        let before = store.seen_version.clone();
        updates.update = launch(channel::version(), &mut store.seen_version, store.general.whats_new);
        if store.seen_version != before
            && let Some((path, raw)) = store.encode()
        {
            cx.background_executor().spawn(async move { store::write(&path, &raw).ok() }).detach();
        }
        let (tx, mut rx) = mpsc::unbounded();
        updates.updater = Updater::start(tx);
        updates.follow(&store.general);
        #[cfg(not(windows))]
        cx.on_app_quit(|d, _| {
            if let Some(updater) = &d.updates.updater {
                updater.at_exit(d.store.general.auto_install);
            }
            async {}
        })
        .detach();
        cx.spawn(async move |this, cx| {
            while let Some(event) = rx.next().await {
                if this.update(cx, |d, cx| d.on_update(event, cx)).is_err() {
                    break;
                }
            }
        })
        .detach();
        updates
    }

    pub fn available(&self) -> bool {
        self.updater.is_some()
    }

    /// Hands the updater the update settings; Sparkle keeps them in its own defaults.
    pub fn follow(&self, general: &store::prefs::General) {
        if let Some(u) = &self.updater {
            u.configure(general.auto_install, f64::from(general.check_hours) * 3600.);
        }
    }

    /// Sparkle's own "Check for Updates…" dialogs, or a toast with what the feed holds.
    pub fn check(&self) {
        if let Some(u) = &self.updater {
            u.check();
        }
    }

    #[cfg(not(target_os = "macos"))]
    fn restart(&mut self, cx: &mut Context<Desktop>) -> Result<(), String> {
        self.updater.as_ref().map_or(Ok(()), |feed| feed.install(cx))
    }

    #[cfg(target_os = "macos")]
    fn restart(&mut self, cx: &mut Context<Desktop>) {
        if self.installing.is_some() {
            return;
        }
        let install = match &self.updater {
            Some(Updater::Sparkle(s)) => s.installer(),
            Some(Updater::Dev(d)) => return d.install(cx),
            None => None,
        };
        let Some(install) = install else { return };
        // Sparkle terminates the app inside the call, and AppKit's terminate re-enters GPUI, so it can't run inside this update.
        self.installing = Some(cx.spawn(async move |this, cx| {
            install();
            cx.background_executor().timer(QUIT_WITHIN).await;
            let _ = this.update(cx, |d, _| d.updates.installing = None);
        }));
    }
}

impl Desktop {
    fn on_update(&mut self, event: Event, cx: &mut Context<Self>) {
        match event {
            Event::Ready(version) => self.updates.update.ready(version),
            #[cfg(target_os = "macos")]
            Event::Aborted => self.updates.installing = None,
            #[cfg(target_os = "macos")]
            Event::Withdrawn => self.updates.update.withdraw(),
            Event::Told(text) => self.tell(text, cx),
            Event::Failed(text) => self.fail(text, cx),
        }
        cx.notify();
    }

    pub(crate) fn check_for_updates(&mut self, _: &CheckForUpdates, _: &mut Window, _: &mut Context<Self>) {
        self.updates.check();
    }

    #[cfg(target_os = "macos")]
    pub(crate) fn restart_to_update(&mut self, cx: &mut Context<Self>) {
        self.updates.restart(cx);
    }

    /// Asks first about unsaved edits, and on Windows about the terminals that close as its setup restarts pocketd.
    #[cfg(not(target_os = "macos"))]
    pub(crate) fn restart_to_update(&mut self, cx: &mut Context<Self>) {
        let unsaved = self.preview.read(cx).drafts.len();
        if cfg!(windows) || unsaved > 0 {
            self.ask(crate::desktop::chrome::Confirm::RestartToUpdate(unsaved), cx);
            cx.notify();
        } else {
            self.install_update(cx);
        }
    }

    #[cfg(not(target_os = "macos"))]
    pub(crate) fn install_update(&mut self, cx: &mut Context<Self>) {
        if let Err(e) = self.updates.restart(cx) {
            self.fail(format!("Couldn't install the update: {e}"), cx);
            cx.notify();
        }
    }

    pub(crate) fn dismiss_whats_new(&mut self, cx: &mut Context<Self>) {
        self.updates.update.dismiss();
        cx.notify();
    }
}

#[cfg(test)]
mod tests {
    #[cfg(target_os = "macos")]
    #[test]
    fn the_new_version_announces_itself_under_the_app_s_bundle_id() {
        assert_eq!(super::notification("org.example.zoes"), "org.example.zoes.update.presented");
    }

    use super::{Update, after_install, launch, themes_url};

    #[test]
    fn only_a_release_replacing_an_existing_version_opens_on_the_update_page() {
        assert!(after_install("0.2.0", Some("0.1.0"), true));
        assert!(!after_install("0.2.0", None, true));
        assert!(!after_install("0.2.0", Some("0.2.0"), true));
        assert!(!after_install("dev", Some("0.1.0"), false));
    }

    #[test]
    fn the_starter_themes_are_the_installed_release_s_or_main_s_in_a_dev_build() {
        assert_eq!(themes_url("0.1.46"), "https://github.com/mingo023/zoes/tree/v0.1.46/packages/desktop/themes");
        assert_eq!(themes_url("dev"), "https://github.com/mingo023/zoes/tree/main/packages/desktop/themes");
    }

    fn whats_new(v: &str) -> Update {
        Update::WhatsNew { version: v.into() }
    }

    #[test]
    fn a_first_launch_has_nothing_new() {
        let mut seen = None;
        assert_eq!(launch("0.1.0", &mut seen, true), Update::Idle);
        assert_eq!(seen.as_deref(), Some("0.1.0"));
    }

    #[test]
    fn a_relaunch_on_a_new_version_says_whats_new_once() {
        let mut seen = Some("0.1.0".to_string());
        assert_eq!(launch("0.2.0", &mut seen, true), whats_new("0.2.0"));
        assert_eq!(launch("0.2.0", &mut seen, true), Update::Idle);
    }

    #[test]
    fn with_whats_new_off_a_new_version_is_recorded_but_not_announced() {
        let mut seen = Some("0.1.0".to_string());
        assert_eq!(launch("0.2.0", &mut seen, false), Update::Idle);
        assert_eq!(seen.as_deref(), Some("0.2.0"));
    }

    #[test]
    fn a_ready_update_replaces_whats_new() {
        let mut u = whats_new("0.2.0");
        u.ready("0.3.0".into());
        assert_eq!(u, Update::Ready { version: "0.3.0".into() });
    }

    #[test]
    fn dismissing_clears_whats_new_but_not_a_ready_update() {
        let mut u = whats_new("0.2.0");
        u.dismiss();
        assert_eq!(u, Update::Idle);
        let mut u = Update::Ready { version: "0.3.0".into() };
        u.dismiss();
        assert_eq!(u, Update::Ready { version: "0.3.0".into() });
    }
}
