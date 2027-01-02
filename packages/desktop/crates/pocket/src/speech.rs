//! The languages dictation writes on this computer: getting their models, and which one is spoken.
use dictation::download::{Stopped, fetch, forget};
use dictation::packs::{self, File};
use dictation::shelf::{Gauge, Shelf};
use futures::channel::oneshot;
use gpui_kit::*;
use std::path::{Path, PathBuf};
use std::sync::LazyLock;
use std::time::Duration;
use store::prefs::Dictation;

pub(crate) struct Speech {
    shelf: Shelf,
    dir: PathBuf,
    /// The language always spoken; none to tell it from the voice.
    speak: Option<&'static str>,
    /// Removals of files under way. A download waits for them, as it may be of a file being removed.
    clearing: usize,
    met: bool,
}

/// What `desktop.json` keeps changed.
pub(crate) struct SpeechChanged;

impl EventEmitter<SpeechChanged> for Speech {}

/// Of `ready`, what a dictation is written in: the language always spoken, or any of them.
fn writes(ready: Vec<&'static str>, speak: Option<&'static str>) -> Vec<&'static str> {
    match speak {
        Some(lang) => ready.into_iter().filter(|l| *l == lang).collect(),
        None => ready,
    }
}

fn source() -> String {
    #[cfg(feature = "capture")]
    if let Ok(source) = std::env::var("DICTATION_SOURCE") {
        return source;
    }
    packs::SOURCE.into()
}

/// `bytes` in whole megabytes, for "39 MB".
pub(crate) fn megabytes(bytes: u64) -> u64 {
    (bytes + 500_000) / 1_000_000
}

/// `draw`n from how far a download is, moving by itself.
pub(crate) fn moving(id: &'static str, gauge: Gauge, draw: impl Fn(Div, &Gauge) -> Div + Clone + 'static) -> ui::OwnView {
    ui::own_view(SharedString::from(format!("{id}:{}", gauge.key)), move || {
        let (gauge, draw) = (gauge.clone(), draw.clone());
        div().with_animation(id, Animation::new(Duration::from_secs(1)).repeat_synced().with_max_fps(8.), move |d, _| draw(d, &gauge)).into_any_element()
    })
}

/// "14 of 39 MB".
pub(crate) fn counted(d: Div, gauge: &Gauge) -> Div {
    d.whitespace_nowrap().child(i18n::tf("{} of {} MB", &[&megabytes(gauge.got()).to_string(), &megabytes(gauge.total).to_string()]))
}

/// The language this computer's user most likely speaks, by the languages and region set in its system settings.
pub(crate) fn guess() -> &'static str {
    static GUESS: LazyLock<&'static str> = LazyLock::new(|| packs::guess(i18n::system_tags().iter().map(String::as_str)));
    *GUESS
}

impl Speech {
    pub(crate) fn new(kept: &Dictation, home: &Path, cx: &mut Context<Self>) -> Self {
        let dir = home.join("dictation");
        let langs: Vec<_> = kept.langs.iter().filter_map(|l| packs::known(l)).collect();
        let mut shelf = Shelf::default();
        if !langs.is_empty() {
            shelf.restore(langs, Shelf::on_disk(&dir));
        }
        let mut this = Self { speak: packs::known(&kept.speak).filter(|l| shelf.langs().contains(l)), shelf, dir, clearing: 0, met: kept.met };
        this.pump(cx);
        this
    }

    pub(crate) fn kept(&self) -> Dictation {
        Dictation { langs: self.shelf.langs().iter().map(|l| l.to_string()).collect(), speak: self.speak.unwrap_or_default().into(), met: self.met }
    }

    pub(crate) fn shelf(&self) -> &Shelf {
        &self.shelf
    }

    /// What `start` with `lang` would download.
    pub(crate) fn first_cost(&self, lang: &'static str) -> u64 {
        self.shelf.cost(&packs::with_english(lang))
    }

    pub(crate) fn dir(&self) -> &Path {
        &self.dir
    }

    pub(crate) fn speak(&self) -> Option<&'static str> {
        self.speak
    }

    /// The languages a dictation can be written in now; none while the one it needs is still to come.
    pub(crate) fn writes(&self) -> Vec<&'static str> {
        writes(self.shelf.usable(), self.speak)
    }

    /// The language a dictation waits for, while it can't be written.
    pub(crate) fn awaited(&self) -> Option<&'static str> {
        self.writes().is_empty().then(|| self.speak.or_else(|| self.shelf.coming())).flatten()
    }

    /// Whether the first dictation is yet to say which language it was written in.
    pub(crate) fn unmet(&self) -> bool {
        !self.met
    }

    pub(crate) fn meet(&mut self, cx: &mut Context<Self>) {
        self.met = true;
        self.changed(cx);
    }

    /// Gets `lang` first, then English.
    pub(crate) fn start(&mut self, lang: &'static str, cx: &mut Context<Self>) {
        for (i, lang) in packs::with_english(lang).into_iter().enumerate() {
            self.shelf.want(lang, i == 0);
        }
        self.changed(cx);
    }

    pub(crate) fn add(&mut self, lang: &'static str, first: bool, cx: &mut Context<Self>) {
        self.shelf.want(lang, first);
        self.changed(cx);
    }

    pub(crate) fn resume(&mut self, cx: &mut Context<Self>) {
        self.shelf.resume();
        self.changed(cx);
    }

    pub(crate) fn set_speak(&mut self, lang: Option<&'static str>, cx: &mut Context<Self>) {
        self.speak = lang.filter(|l| self.shelf.langs().contains(l));
        self.changed(cx);
    }

    /// Gives up every download under way or waiting.
    pub(crate) fn cancel(&mut self, cx: &mut Context<Self>) {
        let files = self.shelf.cancel();
        self.dropped(files, cx);
    }

    pub(crate) fn remove(&mut self, lang: &str, cx: &mut Context<Self>) {
        let files = self.shelf.remove(lang);
        self.dropped(files, cx);
    }

    fn dropped(&mut self, files: Vec<&'static File>, cx: &mut Context<Self>) {
        self.speak = self.speak.filter(|l| self.shelf.langs().contains(l));
        let dir = self.dir.clone();
        self.clearing += 1;
        cx.spawn(async move |this, cx| {
            cx.background_executor().spawn(async move { files.into_iter().for_each(|file| forget(&dir, file)) }).await;
            _ = this.update(cx, |this, cx| {
                this.clearing -= 1;
                this.pump(cx);
                cx.notify();
            });
        })
        .detach();
        self.changed(cx);
    }

    fn changed(&mut self, cx: &mut Context<Self>) {
        self.pump(cx);
        cx.emit(SpeechChanged);
        cx.notify();
    }

    fn pump(&mut self, cx: &mut Context<Self>) {
        if self.clearing > 0 {
            return;
        }
        let Some((file, progress)) = self.shelf.start_next() else { return };
        let dir = self.dir.clone();
        let (tx, got) = oneshot::channel();
        // A thread of its own, as a download can take minutes.
        std::thread::spawn({
            let dir = dir.clone();
            move || _ = tx.send(fetch(&source(), file, &dir, &progress))
        });
        cx.spawn(async move |this, cx| {
            let Ok(mut got) = got.await else { return };
            if this.read_with(cx, |this, _| !this.shelf.needs(file)).unwrap_or(false) {
                // Before the next download, which may be of this same file.
                cx.background_executor().spawn(async move { forget(&dir, file) }).await;
                got = Err(Stopped::Cancelled);
            }
            _ = this.update(cx, |this, cx| {
                this.shelf.finished(got);
                this.pump(cx);
                cx.notify();
            });
        })
        .detach();
    }
}

#[cfg(test)]
mod tests {
    use super::{megabytes, writes};

    #[test]
    fn a_language_always_spoken_is_waited_for_rather_than_written_in_another() {
        assert_eq!(writes(vec!["vi", "en"], None), ["vi", "en"]);
        assert_eq!(writes(vec!["vi", "en"], Some("en")), ["en"]);
        assert!(writes(vec!["vi", "en"], Some("fr")).is_empty());
    }

    #[test]
    fn sizes_read_in_whole_megabytes() {
        assert_eq!([0, 499_999, 38_731_000, 74_800_000].map(megabytes), [0, 0, 39, 75]);
    }
}
