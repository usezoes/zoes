//! The languages dictation has or is getting here, and which model file to get next.
use crate::download::{Progress, Stopped};
use crate::packs::{File, files, writing};
use std::collections::BTreeSet;
use std::path::Path;
use std::sync::Arc;

#[derive(Default)]
pub struct Shelf {
    /// The spoken one first.
    langs: Vec<&'static str>,
    /// The model files that are whole on disk, by name.
    have: BTreeSet<&'static str>,
    now: Option<(&'static File, Arc<Progress>)>,
    stopped: Option<String>,
}

#[derive(Clone, Copy, Debug, PartialEq)]
pub enum State {
    /// Not asked for.
    Missing,
    /// Behind another language.
    Waiting,
    Getting,
    /// Its download, or the one it waits for, stopped.
    Stopped,
    Ready,
}

/// How far one language's download is, which moves by itself.
#[derive(Clone, Debug)]
pub struct Gauge {
    /// Names what it counts: another gauge with the same key reads the same.
    pub key: String,
    pub total: u64,
    had: u64,
    now: Option<Arc<Progress>>,
}

impl Gauge {
    pub fn got(&self) -> u64 {
        (self.had + self.now.as_ref().map_or(0, |p| p.got())).min(self.total)
    }

    pub fn part(&self) -> f32 {
        if self.total == 0 { 1. } else { self.got() as f32 / self.total as f32 }
    }
}

fn bytes<'a>(files: impl IntoIterator<Item = &'a &'static File>) -> u64 {
    files.into_iter().map(|f| f.bytes).sum()
}

impl Shelf {
    /// The files whole in `dir`.
    pub fn on_disk(dir: &Path) -> BTreeSet<&'static str> {
        files(&crate::packs::LANGS.map(|(lang, _)| lang), &BTreeSet::new()).into_iter().map(|f| f.name).filter(|name| dir.join(name).exists()).collect()
    }

    pub fn restore(&mut self, langs: Vec<&'static str>, have: BTreeSet<&'static str>) {
        (self.langs, self.have) = (langs, have);
    }

    pub fn langs(&self) -> &[&'static str] {
        &self.langs
    }

    fn needed(&self) -> Vec<&'static File> {
        files(&self.langs, &self.have)
    }

    fn missing(&self) -> Vec<&'static File> {
        self.needed().into_iter().filter(|f| !self.have.contains(f.name)).collect()
    }

    /// Whether a language here uses `file` or will.
    pub fn needs(&self, file: &File) -> bool {
        self.needed().iter().any(|f| f.name == file.name)
    }

    pub fn ready(&self, lang: &str) -> bool {
        self.have.contains(crate::packs::SPEECH.name) && writing(lang).any(|p| self.have.contains(p.file.name))
    }

    /// The languages a recording can be written in now.
    pub fn usable(&self) -> Vec<&'static str> {
        self.langs.iter().copied().filter(|l| self.ready(l)).collect()
    }

    /// The first language still to come.
    pub fn coming(&self) -> Option<&'static str> {
        self.langs.iter().copied().find(|l| !self.ready(l))
    }

    /// What downloading `langs` would add to what is here or on its way.
    pub fn cost(&self, langs: &[&str]) -> u64 {
        let coming = self.missing();
        bytes(files(langs, &self.have).iter().filter(|f| !self.have.contains(f.name) && !coming.contains(f)))
    }

    /// The file to get now, if one is due; `finished` ends it.
    pub fn start_next(&mut self) -> Option<(&'static File, Arc<Progress>)> {
        if self.now.is_some() || self.stopped.is_some() {
            return None;
        }
        self.now = self.missing().first().map(|f| (*f, Arc::default()));
        self.now.clone()
    }

    pub fn finished(&mut self, got: Result<(), Stopped>) {
        let Some((file, _)) = self.now.take() else { return };
        match got {
            Ok(()) => _ = self.have.insert(file.name),
            Err(Stopped::Cancelled) => {}
            Err(Stopped::Lost(why) | Stopped::Failed(why)) => self.stopped = Some(why),
        }
    }

    /// Gets `lang`, before every other when it is `first`, and starts again after a stop.
    pub fn want(&mut self, lang: &'static str, first: bool) {
        self.stopped = None;
        if first {
            self.langs.retain(|l| *l != lang);
            self.langs.insert(0, lang);
            // The download under way goes on, later, unless it is the one due.
            let next = self.missing().first().map(|f| f.name);
            if let Some((_, progress)) = self.now.as_ref().filter(|(file, _)| Some(file.name) != next) {
                progress.cancel();
            }
        } else if !self.langs.contains(&lang) {
            self.langs.push(lang);
        }
    }

    pub fn resume(&mut self) {
        self.stopped = None;
    }

    pub fn stopped(&self) -> Option<&str> {
        self.stopped.as_deref()
    }

    /// Gives up `lang`; returns the files, whole or begun, that no other language here needs.
    pub fn remove(&mut self, lang: &str) -> Vec<&'static File> {
        self.keep(self.langs.iter().copied().filter(|l| *l != lang).collect())
    }

    /// Gives up every language not here yet.
    pub fn cancel(&mut self) -> Vec<&'static File> {
        self.keep(self.usable())
    }

    fn keep(&mut self, langs: Vec<&'static str>) -> Vec<&'static File> {
        let before = std::mem::replace(&mut self.langs, langs);
        let now = self.now.as_ref().map(|(file, _)| file.name);
        // Every pack of a language given up, as any of them may be the one here.
        let packs = before.iter().flat_map(|l| writing(l)).map(|p| &p.file);
        let mut unneeded: Vec<&'static File> = files(&before, &self.have).into_iter().chain(packs).filter(|f| !self.needs(f)).collect();
        unneeded.sort_by_key(|f| f.name);
        unneeded.dedup_by_key(|f| f.name);
        if let Some((_, progress)) = self.now.as_ref().filter(|(file, _)| !self.needs(file)) {
            progress.cancel();
        }
        if self.missing().is_empty() {
            self.stopped = None;
        }
        self.have.retain(|name| !unneeded.iter().any(|f| f.name == *name));
        // The one under way is still being written.
        unneeded.retain(|f| Some(f.name) != now);
        unneeded
    }

    pub fn state(&self, lang: &str) -> State {
        let Some(at) = self.langs.iter().position(|l| *l == lang) else { return State::Missing };
        match () {
            // One that can be written may still lack what tells it from the others.
            _ if self.ready(lang) && (self.stopped.is_none() || self.added(at).iter().all(|f| self.have.contains(f.name))) => State::Ready,
            _ if self.stopped.is_some() => State::Stopped,
            _ if self.langs[..at].iter().any(|l| !self.ready(l)) => State::Waiting,
            _ => State::Getting,
        }
    }

    /// The files the language at `at` adds to those before it.
    fn added(&self, at: usize) -> Vec<&'static File> {
        let before = files(&self.langs[..at], &self.have);
        files(&self.langs[..self.langs.len().min(at + 1)], &self.have).into_iter().filter(|f| !before.contains(f)).collect()
    }

    /// How far `lang` is, over the files it adds to the languages before it.
    pub fn gauge(&self, lang: &str) -> Gauge {
        let at = self.langs.iter().position(|l| *l == lang).unwrap_or(self.langs.len());
        let own = self.added(at);
        let had = bytes(own.iter().filter(|f| self.have.contains(f.name)));
        let now = self.now.as_ref().filter(|(file, _)| own.contains(file));
        let total = bytes(&own);
        Gauge { key: format!("{lang}:{total}:{had}:{:p}", now.map_or(std::ptr::null(), |(_, p)| Arc::as_ptr(p))), total, had, now: now.map(|(_, p)| p.clone()) }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    /// Gets the next file whole, and returns its name.
    fn land(shelf: &mut Shelf) -> Option<&'static str> {
        let (file, _) = shelf.start_next()?;
        shelf.finished(Ok(()));
        Some(file.name)
    }

    fn names(files: Vec<&'static File>) -> Vec<&'static str> {
        files.into_iter().map(|f| f.name).collect()
    }

    fn vietnamese() -> Shelf {
        let mut shelf = Shelf::default();
        shelf.want("vi", false);
        shelf.want("en", false);
        shelf
    }

    #[test]
    fn the_spoken_language_can_be_written_while_english_still_comes() {
        let mut shelf = vietnamese();
        assert_eq!(land(&mut shelf), Some("silero_vad.onnx"));
        assert_eq!((shelf.usable(), shelf.state("vi"), shelf.state("en")), (vec![], State::Getting, State::Waiting));
        assert_eq!(land(&mut shelf), Some("vi.tzf"));
        assert_eq!((shelf.usable(), shelf.coming(), shelf.state("en")), (vec!["vi"], Some("en"), State::Getting));
        assert_eq!([land(&mut shelf), land(&mut shelf), land(&mut shelf)], [Some("tinylid.bin"), Some("en-es-it-pt.tzf"), None]);
        assert_eq!((shelf.usable(), shelf.coming()), (vec!["vi", "en"], None));
    }

    #[test]
    fn one_file_is_fetched_at_a_time() {
        let mut shelf = vietnamese();
        assert!(shelf.start_next().is_some());
        assert!(shelf.start_next().is_none());
    }

    #[test]
    fn a_lost_connection_waits_to_be_resumed() {
        let mut shelf = vietnamese();
        land(&mut shelf);
        shelf.start_next();
        shelf.finished(Err(Stopped::Lost("offline".into())));
        assert_eq!((shelf.stopped(), shelf.state("vi"), shelf.state("en")), (Some("offline"), State::Stopped, State::Stopped));
        assert!(shelf.start_next().is_none());
        shelf.resume();
        assert_eq!(land(&mut shelf), Some("vi.tzf"));
    }

    #[test]
    fn languages_that_share_a_pack_still_say_the_detector_stopped_coming() {
        let mut shelf = Shelf::default();
        shelf.want("ru", false);
        shelf.want("en", false);
        assert_eq!([land(&mut shelf), land(&mut shelf)], [Some("silero_vad.onnx"), Some("en-ru-uk.tzf")]);
        shelf.start_next();
        assert_eq!(shelf.state("en"), State::Ready);
        shelf.finished(Err(Stopped::Lost("offline".into())));
        assert_eq!((shelf.state("ru"), shelf.state("en")), (State::Ready, State::Stopped));
        assert_eq!(shelf.usable(), ["ru", "en"]);
    }

    #[test]
    fn a_gauge_is_drawn_anew_when_removing_another_language_changes_its_total() {
        let mut shelf = Shelf::default();
        shelf.want("es", false);
        shelf.want("it", false);
        shelf.want("en", false);
        shelf.start_next();
        let before = shelf.gauge("it");
        shelf.remove("es");
        let after = shelf.gauge("it");
        assert_ne!(before.total, after.total);
        assert_ne!(before.key, after.key);
    }

    #[test]
    fn cancelling_keeps_the_languages_already_here() {
        let mut shelf = vietnamese();
        land(&mut shelf);
        land(&mut shelf);
        let (file, progress) = shelf.start_next().unwrap();
        let dropped = names(shelf.cancel());
        assert!(!dropped.contains(&file.name) && !shelf.needs(file), "it is thrown away once its download ends");
        assert!(dropped.contains(&"en-es-it-pt.tzf") && !dropped.contains(&"vi.tzf"));
        assert_eq!((shelf.langs(), shelf.usable()), (&["vi"][..], vec!["vi"]));
        shelf.finished(Err(Stopped::Cancelled));
        assert!(shelf.start_next().is_none());
        drop(progress);
    }

    #[test]
    fn cancelling_the_first_download_leaves_nothing() {
        let mut shelf = vietnamese();
        land(&mut shelf);
        shelf.start_next();
        assert!(names(shelf.cancel()).contains(&"silero_vad.onnx"));
        assert!(shelf.langs().is_empty());
        shelf.finished(Err(Stopped::Cancelled));
        assert_eq!((shelf.usable(), shelf.cost(&["vi"])), (vec![], 38_730_929));
    }

    #[test]
    fn removing_a_language_frees_only_the_files_no_other_needs() {
        let mut shelf = vietnamese();
        shelf.want("es", false);
        while land(&mut shelf).is_some() {}
        let mut frees = |lang| {
            let had = shelf.have.clone();
            names(shelf.remove(lang)).into_iter().filter(|name| had.contains(name)).collect::<Vec<_>>()
        };
        assert_eq!(frees("en"), Vec::<&str>::new(), "Spanish is in the same pack");
        assert_eq!(frees("es"), ["en-es-it-pt.tzf", "tinylid.bin"]);
        assert_eq!(frees("vi"), ["silero_vad.onnx", "vi.tzf"]);
    }

    #[test]
    fn a_language_another_pack_here_writes_is_not_downloaded_again() {
        let mut shelf = Shelf::default();
        shelf.want("ru", false);
        shelf.want("en", false);
        while land(&mut shelf).is_some() {}
        shelf.remove("ru");
        assert!(shelf.ready("en"));
        assert_eq!(land(&mut shelf), None);
        assert!(shelf.ready("en"));
        shelf.want("es", false);
        let pack = writing("es").next().unwrap().file.bytes;
        assert!(shelf.gauge("es").total >= pack, "Spanish brings its own pack");
        assert!(shelf.cost(&["es"]) == 0 && !shelf.ready("es"));
    }

    #[test]
    fn a_download_given_up_after_it_stopped_leaves_nothing_behind() {
        let mut shelf = vietnamese();
        land(&mut shelf);
        shelf.start_next();
        shelf.finished(Err(Stopped::Lost("offline".into())));
        let dropped = names(shelf.cancel());
        assert!(["silero_vad.onnx", "vi.tzf"].iter().all(|name| dropped.contains(name)), "vi.tzf had begun");
        assert_eq!(shelf.stopped(), None);
    }

    #[test]
    fn a_language_wanted_first_goes_before_the_one_under_way_which_then_goes_on() {
        let mut shelf = vietnamese();
        land(&mut shelf);
        land(&mut shelf);
        land(&mut shelf);
        let (file, _) = shelf.start_next().unwrap();
        assert_eq!(file.name, "en-es-it-pt.tzf");
        shelf.want("fr", true);
        assert!(shelf.needs(file), "English is still wanted, so what came of it stays");
        shelf.finished(Err(Stopped::Cancelled));
        assert_eq!([land(&mut shelf), land(&mut shelf)], [Some("fr-de.tzf"), Some("en-es-it-pt.tzf")]);
        assert_eq!(shelf.langs(), ["fr", "vi", "en"]);
    }

    #[test]
    fn a_gauge_counts_the_files_its_language_adds() {
        let mut shelf = vietnamese();
        land(&mut shelf);
        let (gauge, english) = (shelf.gauge("vi"), shelf.gauge("en"));
        assert_eq!((gauge.got(), gauge.total), (1_936_861, 38_730_929));
        assert_eq!((english.got(), english.total), (0, 36_079_837));
        assert_eq!(shelf.cost(&["vi", "en"]), 0, "already on its way");
        assert_eq!(Shelf::default().cost(&["vi", "en"]), gauge.total + english.total);
    }
}
