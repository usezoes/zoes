//! Writes down a recording: as it is spoken, or all at once when it is already over.
use crate::packs::{DETECTOR, SPEECH, writing};
use crate::recording::{Next, Recording};
use std::path::Path;
use tinyasr::{DEFAULT_BEAM, Event, Models, Options, Session, Transcription, Word, lid};

pub const RATE: u32 = tinyasr::SAMPLE_RATE;

/// How much speech tells its language apart well enough to start writing in it.
const TELLS: usize = 2 * RATE as usize;

/// Recordings are written in steps this long, so the words show as they come.
const STEP: usize = RATE as usize / 5;

/// A backlog this long is written faster as a finished recording than by catching up with it live.
const BACKLOG: usize = 3 * RATE as usize;

#[derive(Clone, Debug, PartialEq)]
pub struct Written {
    pub lang: &'static str,
    pub text: String,
}

/// Writes `recording` with the models in `dir`, in whichever of `langs` it is spoken; the first until that can be told.
/// `heard` gets all the words so far whenever they change. Returns once the recording ends; `None` when it was discarded.
pub fn write(recording: &Recording, dir: &Path, langs: &[&'static str], mut heard: impl FnMut(&str)) -> Result<Option<Written>, String> {
    let mut detector = Detector::new(dir, langs)?;
    let mut lang = *langs.first().ok_or("no language to write in")?;
    if recording.ended() {
        lang = detector.tell(&recording.all()).unwrap_or(lang);
        return finished(recording, dir, lang);
    }
    let mut told = langs.len() < 2;
    loop {
        let models = load(dir, lang)?;
        match live(recording, &models, lang, |all| if told { None } else { detector.tell_early(all, &mut told) }, &mut heard)? {
            Live::Dropped => return Ok(None),
            Live::Other(spoken) => lang = spoken,
            Live::Done(text) => {
                // The whole recording says more than its first seconds did.
                let spoken = detector.tell(&recording.all()).unwrap_or(lang);
                return match text {
                    Some(text) if spoken == lang => Ok(Some(Written { lang, text })),
                    _ => finished(recording, dir, spoken),
                };
            }
        }
    }
}

enum Live {
    /// The text, or `None` when the recording ended with too much of it still to catch up with.
    Done(Option<String>),
    Other(&'static str),
    Dropped,
}

fn live(
    recording: &Recording,
    models: &Models,
    lang: &'static str,
    mut tell: impl FnMut(&[f32]) -> Option<&'static str>,
    heard: &mut impl FnMut(&str),
) -> Result<Live, String> {
    let mut session = Session::new(models, lang, Options::default())?;
    let (mut text, mut all) = (Text::default(), Vec::new());
    loop {
        match recording.next(all.len(), STEP) {
            Next::Dropped => return Ok(Live::Dropped),
            Next::Ended => {
                text.take(session.finish());
                return Ok(Live::Done(Some(text.settled)));
            }
            Next::More { step, left } => {
                if recording.ended() && left > BACKLOG {
                    return Ok(Live::Done(None));
                }
                all.extend_from_slice(&step);
                if let Some(spoken) = tell(&all).filter(|spoken| *spoken != lang) {
                    return Ok(Live::Other(spoken));
                }
                if text.take(session.push(&step)) {
                    heard(&text.shown());
                }
            }
        }
    }
}

fn finished(recording: &Recording, dir: &Path, lang: &'static str) -> Result<Option<Written>, String> {
    let models = load(dir, lang)?;
    let mut writing = Transcription::new(&models, lang, DEFAULT_BEAM)?;
    writing.push(&recording.all());
    writing.finish();
    let mut text = String::new();
    for words in writing {
        if recording.dropped() {
            return Ok(None);
        }
        append(&mut text, &words);
    }
    Ok(Some(Written { lang, text }))
}

fn load(dir: &Path, lang: &str) -> Result<Models, String> {
    let model = writing(lang).map(|p| dir.join(p.file.name)).find(|p| p.exists()).ok_or("the language isn't downloaded")?;
    let mut models = Models::load_file(model, dir.join(SPEECH.name))?;
    models.set_threads(threads());
    Ok(models)
}

/// The agents run on this machine too, so half of it stays theirs.
fn threads() -> usize {
    std::thread::available_parallelism().map_or(1, |n| (n.get() / 2).clamp(1, 4))
}

/// Tells which of several languages is spoken; with one, or without its model yet, it never says.
struct Detector {
    model: Option<lid::Model>,
    langs: Vec<&'static str>,
}

impl Detector {
    fn new(dir: &Path, langs: &[&'static str]) -> Result<Self, String> {
        let path = dir.join(DETECTOR.name);
        let model = if langs.len() > 1 && path.exists() {
            let mut model = lid::Model::from_file(path)?;
            model.set_vad(&std::fs::read(dir.join(SPEECH.name)).map_err(|e| e.to_string())?)?;
            model.set_threads(threads());
            Some(model)
        } else {
            None
        };
        Ok(Self { model, langs: langs.to_vec() })
    }

    fn tell(&self, audio: &[f32]) -> Option<&'static str> {
        let (spoken, _) = self.model.as_ref()?.detect(audio, &self.langs)?;
        same(&self.langs, &spoken)
    }

    /// `tell`, once there is enough speech to, setting `told`.
    fn tell_early(&mut self, audio: &[f32], told: &mut bool) -> Option<&'static str> {
        *told = audio.len() >= TELLS;
        if *told { self.tell(audio) } else { None }
    }
}

/// The one of `langs` that `spoken` means: the detector says "zh" where a pack says "zh-Hans".
fn same(langs: &[&'static str], spoken: &str) -> Option<&'static str> {
    let base = |lang: &str| lang.split(['-', '_']).next().unwrap_or_default().to_ascii_lowercase();
    langs.iter().copied().find(|l| *l == spoken).or_else(|| langs.iter().copied().find(|l| base(l) == base(spoken)))
}

/// The words of a live session: those settled, and the newest ones, which may still change.
#[derive(Default)]
struct Text {
    settled: String,
    open: Vec<Word>,
}

impl Text {
    /// Returns whether the words changed.
    fn take(&mut self, events: Vec<Event>) -> bool {
        let before = self.shown();
        for event in events {
            match event {
                Event::Commit(words) => {
                    append(&mut self.settled, &words);
                    self.open.clear();
                }
                Event::Replace(words) => {
                    self.settled.clear();
                    append(&mut self.settled, &words);
                    self.open.clear();
                }
                Event::Partial { open, tail } => self.open = [open, tail].concat(),
                Event::Eou { .. } => {}
            }
        }
        self.shown() != before
    }

    fn shown(&self) -> String {
        let mut text = self.settled.clone();
        append(&mut text, &self.open);
        text
    }
}

fn append(text: &mut String, words: &[Word]) {
    for word in words {
        if !word.join && !text.is_empty() {
            text.push(' ');
        }
        text.push_str(&word.text);
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn words(text: &str) -> Vec<Word> {
        text.split_whitespace().map(|w| Word { text: w.into(), start: 0., end: 0., join: false }).collect()
    }

    #[test]
    fn the_kurdish_that_is_heard_is_the_one_written() {
        assert_eq!(same(&["ku-Kurmanji", "ku-Sorani", "en"], "ku-Sorani"), Some("ku-Sorani"));
        assert_eq!(same(&["en", "zh-Hans"], "zh"), Some("zh-Hans"));
    }

    #[test]
    fn newer_words_replace_the_ones_not_settled_yet() {
        let mut text = Text::default();
        assert!(text.take(vec![Event::Partial { open: vec![], tail: words("fix the") }]));
        assert_eq!(text.shown(), "fix the");
        assert!(text.take(vec![Event::Partial { open: words("Fix the"), tail: words("bug") }]));
        assert_eq!(text.shown(), "Fix the bug");
        text.take(vec![Event::Commit(words("Fix the bug.")), Event::Partial { open: vec![], tail: words("then") }]);
        assert_eq!((text.shown().as_str(), text.settled.as_str()), ("Fix the bug. then", "Fix the bug."));
        assert!(!text.take(vec![Event::Eou { at: 1., p: 0.9 }]));
    }

    #[test]
    fn characters_that_join_are_written_without_spaces() {
        let mut text = String::new();
        append(&mut text, &["修", "复"].map(|w| Word { text: w.into(), start: 0., end: 0., join: true }));
        append(&mut text, &words("bug"));
        assert_eq!(text, "修复 bug");
    }

    #[test]
    fn a_spoken_language_is_matched_to_the_one_chosen_for_it() {
        assert_eq!(same(&["zh-Hant", "en"], "zh"), Some("zh-Hant"));
        assert_eq!(same(&["vi", "en"], "en"), Some("en"));
        assert_eq!(same(&["vi", "en"], "fr"), None);
    }

    #[test]
    fn a_language_that_is_not_downloaded_is_an_error() {
        let recording = Recording::default();
        recording.end();
        let dir = tempfile::tempdir().unwrap();
        assert_eq!(write(&recording, dir.path(), &["vi"], |_| {}), Err("the language isn't downloaded".into()));
    }
}
