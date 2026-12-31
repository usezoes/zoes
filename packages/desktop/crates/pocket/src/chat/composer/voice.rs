//! Dictating to a chat: pocketd records on this machine, and `dictation` writes down what it hears here, wherever the
//! chat's project is.
mod mic;
mod notes;

pub(crate) use mic::control;
pub(crate) use notes::{card, folds, hint, hinted};

use super::{ChatBoxEvent, ComposerState};
use crate::desktop::Desktop;
use crate::speech::{Speech, guess};
use dictation::recording::Recording;
use dictation::write::Written;
use futures::StreamExt as _;
use futures::channel::mpsc::{UnboundedReceiver, unbounded};
use gpui_kit::component::input::TextareaState;
use gpui_kit::*;
use i18n::t;
use serde_json::json;
use std::ops::Range;
use std::path::PathBuf;
use std::sync::Arc;
use std::time::{Duration, Instant};

const START_WITHIN: Duration = Duration::from_secs(30);
const END_WITHIN: Duration = Duration::from_secs(30);
const HEAR_EVERY: Duration = Duration::from_millis(200);
/// pocketd drops a recording nobody asks about for this long.
const HEAR_WITHIN: Duration = Duration::from_secs(10);
/// A mic left on stops here and keeps its words.
const LONGEST: Duration = Duration::from_secs(600);
/// How long the mic shows that its first language came.
const CAME_FOR: Duration = Duration::from_millis(1600);

#[derive(Clone, PartialEq)]
pub(crate) enum Target {
    /// A chat's input, by agent.
    Chat(String),
    Prompt(Entity<TextareaState>),
}

enum Phase<T> {
    Idle,
    /// Nothing can write yet: the mic asks to download `lang`.
    Asking {
        target: T,
        lang: &'static str,
    },
    Starting {
        target: T,
        cancelled: bool,
    },
    Listening {
        target: T,
        since: Instant,
    },
    /// `recorded` once pocketd gave the last of the sound, and only the writing is left.
    Finishing {
        target: T,
        elapsed: Duration,
        insert: bool,
        recorded: bool,
    },
}

/// Dictation on this machine, which pocketd lets one chat use at a time.
pub(crate) struct Voice<T> {
    phase: Phase<T>,
    /// Whose words couldn't be written, and how long the recording each keeps for another try is.
    failed: Vec<(T, Duration)>,
    /// The words heard so far, put in the input of the dictation that listens.
    shown: Option<(T, Shown)>,
}

impl<T> Default for Voice<T> {
    fn default() -> Self {
        Self { phase: Phase::Idle, failed: Vec::new(), shown: None }
    }
}

/// Words a dictation put in its input before it ended, and where, so newer words replace them.
#[derive(Clone, Debug, PartialEq)]
struct Shown {
    at: usize,
    text: String,
    /// How much of the input came after them.
    after: usize,
    /// What the words were written over, which a dictation that ends without any puts back.
    under: String,
}

impl Shown {
    /// Where the words are in `value`, counted from its start or, once an edit before them moved them, from its end.
    fn place(&self, value: &str) -> Option<Range<usize>> {
        let len = self.text.len();
        let moved = value.len().checked_sub(self.after + len);
        [Some(self.at), moved].into_iter().flatten().map(|at| at..at + len).find(|at| value.get(at.clone()) == Some(self.text.as_str()))
    }

    /// `place`, else the last of the same words, once edits on both sides moved them.
    fn find(&self, value: &str) -> Option<Range<usize>> {
        if let Some(at) = self.place(value) {
            return Some(at);
        }
        value.rfind(&self.text).map(|i| i..i + self.text.len())
    }
}

/// The edit that writes `said` into `value` over the words `shown` before, or at `selection` when there are none, and
/// what it then shows. An empty `said` puts back what they were written over. None when `value` already shows it, or
/// there is nothing to take out.
fn written(value: &str, selection: Range<usize>, shown: Option<&Shown>, said: &str) -> Option<(Range<usize>, Shown)> {
    let found = shown.and_then(|s| s.find(value));
    if found.is_none() && said.trim().is_empty() {
        return None;
    }
    let range = found.clone().unwrap_or(selection);
    let under = match (shown, &found) {
        (Some(s), Some(_)) => s.under.clone(),
        _ => value[range.clone()].to_string(),
    };
    let text = if said.trim().is_empty() { under.clone() } else { spaced(&value[..range.start], &value[range.end..], said) };
    let same = found.is_some() && shown.is_some_and(|s| (s.at, &s.text) == (range.start, &text));
    let now = Shown { at: range.start, after: value.len() - range.end, text, under };
    (!same).then_some((range, now))
}

#[derive(Debug, PartialEq)]
enum Order {
    Nothing,
    Stop,
    Cancel,
    /// pocketd is done recording: only the sound is left to drop.
    Drop,
}

#[derive(Debug, PartialEq)]
enum Started {
    Listening,
    Failed(String),
    /// The press that cancelled came before pocketd began recording, so it is told to stop.
    Cancel,
    Nothing,
}

#[derive(Debug, PartialEq)]
enum Recorded {
    Write,
    Failed(String),
    Nothing,
}

#[derive(Debug, PartialEq)]
enum Done<T> {
    Insert {
        target: T,
        text: String,
    },
    /// Nothing was said.
    Silent,
    /// The recording is kept.
    Failed {
        target: T,
    },
    Nothing,
}

#[derive(Clone, Copy, Debug, PartialEq)]
enum Clock {
    Running(Instant),
    Stopped(Duration),
}

#[derive(Clone, Copy, Debug, PartialEq)]
struct Pill {
    clock: Clock,
    lively: bool,
}

#[derive(Debug, PartialEq)]
enum Show {
    Hidden,
    Mic,
    Ask(&'static str),
    Pill(Pill),
}

impl<T: Clone + PartialEq> Voice<T> {
    pub(crate) fn owns(&self, target: &T) -> bool {
        match &self.phase {
            Phase::Starting { target: of, .. } | Phase::Listening { target: of, .. } | Phase::Finishing { target: of, .. } => of == target,
            Phase::Idle | Phase::Asking { .. } => false,
        }
    }

    fn show(&self, target: &T) -> Show {
        // The card over the box stands until it's answered; a mic there would lose the recording.
        if self.failed(target).is_some() {
            return Show::Hidden;
        }
        match &self.phase {
            Phase::Idle => Show::Mic,
            Phase::Asking { target: of, lang } if of == target => Show::Ask(lang),
            Phase::Asking { .. } => Show::Mic,
            _ if !self.owns(target) => Show::Hidden,
            Phase::Starting { .. } => Show::Pill(Pill { clock: Clock::Stopped(Duration::ZERO), lively: false }),
            Phase::Listening { since, .. } => Show::Pill(Pill { clock: Clock::Running(*since), lively: true }),
            Phase::Finishing { elapsed, .. } => Show::Pill(Pill { clock: Clock::Stopped(*elapsed), lively: false }),
        }
    }

    /// Whether `target`'s input has nothing to do with a dictation.
    pub(super) fn quiet(&self, target: &T) -> bool {
        !self.owns(target) && self.failed(target).is_none() && !matches!(&self.phase, Phase::Asking { target: of, .. } if of == target)
    }

    fn free(&self) -> bool {
        matches!(self.phase, Phase::Idle | Phase::Asking { .. })
    }

    fn ask(&mut self, target: T, lang: &'static str) {
        if self.free() {
            self.phase = Phase::Asking { target, lang };
        }
    }

    /// Folds the mic that asks, unless it is another chat's; returns whether it did.
    fn fold(&mut self, target: &T) -> bool {
        let asking = matches!(&self.phase, Phase::Asking { target: of, .. } if of == target);
        if asking {
            self.phase = Phase::Idle;
        }
        asking
    }

    fn begin(&mut self, target: T) -> bool {
        let free = self.free();
        if free {
            self.phase = Phase::Starting { target, cancelled: false };
            self.shown = None;
        }
        free
    }

    fn started(&mut self, reply: Result<(), String>, now: Instant) -> Started {
        let Phase::Starting { target, cancelled } = &self.phase else { return Started::Nothing };
        let (target, cancelled) = (target.clone(), *cancelled);
        match (reply, cancelled) {
            (Ok(()), false) => {
                self.phase = Phase::Listening { target, since: now };
                Started::Listening
            }
            (Ok(()), true) => {
                self.phase = Phase::Finishing { target, elapsed: Duration::ZERO, insert: false, recorded: false };
                Started::Cancel
            }
            (Err(error), false) => {
                self.phase = Phase::Idle;
                Started::Failed(error)
            }
            (Err(_), true) => {
                self.phase = Phase::Idle;
                Started::Nothing
            }
        }
    }

    fn listening(&self) -> Option<(&T, Instant)> {
        match &self.phase {
            Phase::Listening { target, since } => Some((target, *since)),
            _ => None,
        }
    }

    /// The input its words go in as they are heard, until it's cancelled.
    fn hearing(&self) -> Option<&T> {
        match &self.phase {
            Phase::Listening { target, .. } | Phase::Finishing { target, insert: true, .. } => Some(target),
            _ => None,
        }
    }

    fn stop(&mut self, now: Instant) -> Order {
        self.leave(now, true)
    }

    fn cancel(&mut self, now: Instant) -> Order {
        self.leave(now, false)
    }

    fn leave(&mut self, now: Instant, insert: bool) -> Order {
        match &mut self.phase {
            // Nothing records yet; the start's reply finds the press and ends the recording that began.
            Phase::Starting { cancelled, .. } => {
                *cancelled = true;
                Order::Nothing
            }
            Phase::Listening { target, since } => {
                self.phase = Phase::Finishing { target: target.clone(), elapsed: now.duration_since(*since), insert, recorded: false };
                if insert { Order::Stop } else { Order::Cancel }
            }
            Phase::Finishing { recorded: true, .. } if !insert => {
                self.phase = Phase::Idle;
                Order::Drop
            }
            Phase::Finishing { insert: kept, .. } => {
                *kept &= insert;
                Order::Nothing
            }
            Phase::Idle | Phase::Asking { .. } => Order::Nothing,
        }
    }

    /// pocketd gave the last of the sound, or says why there is none.
    fn recorded(&mut self, reply: Result<(), String>) -> Recorded {
        let Phase::Finishing { insert, recorded, .. } = &mut self.phase else { return Recorded::Nothing };
        match reply {
            Ok(()) if *insert => {
                *recorded = true;
                Recorded::Write
            }
            Ok(()) => {
                self.phase = Phase::Idle;
                Recorded::Nothing
            }
            Err(error) => {
                self.phase = Phase::Idle;
                Recorded::Failed(error)
            }
        }
    }

    /// The words of a recording that is over; before that there is nothing to finish.
    fn wrote(&mut self, words: Result<String, String>) -> Done<T> {
        let Phase::Finishing { target, elapsed, recorded: true, .. } = &self.phase else { return Done::Nothing };
        let (target, elapsed) = (target.clone(), *elapsed);
        self.phase = Phase::Idle;
        match words {
            Err(_) => {
                self.failed.push((target.clone(), elapsed));
                Done::Failed { target }
            }
            Ok(text) if text.trim().is_empty() => Done::Silent,
            Ok(text) => Done::Insert { target, text },
        }
    }

    fn failed(&self, target: &T) -> Option<Duration> {
        self.failed.iter().find(|(of, _)| of == target).map(|(_, elapsed)| *elapsed)
    }

    /// Takes up `target`'s kept recording again; false while another dictation is on.
    fn retry(&mut self, target: &T) -> bool {
        let free = self.free();
        if free && let Some(at) = self.failed.iter().position(|(of, _)| of == target) {
            let (target, elapsed) = self.failed.remove(at);
            self.phase = Phase::Finishing { target, elapsed, insert: true, recorded: true };
            self.shown = None;
        }
        free
    }
}

/// `text` as typed between `before` and `after`, spaced from the words beside it.
pub(super) fn spaced(before: &str, after: &str, text: &str) -> String {
    let text = text.trim();
    let lead = if before.ends_with(|c: char| !c.is_whitespace()) { " " } else { "" };
    let trail = if after.starts_with(char::is_alphanumeric) { " " } else { "" };
    format!("{lead}{text}{trail}")
}

fn clock_label(at: Duration) -> String {
    let s = at.as_secs();
    format!("{}:{:02}", s / 60, s % 60)
}

/// What is recorded and written down for the dictation that is on, and what else the mic shows.
pub(crate) struct Mic {
    pub(crate) speech: Entity<Speech>,
    take: Option<Take>,
    /// The recordings of the dictations that failed.
    kept: Vec<(Target, Take)>,
    said: Option<Said>,
    /// Whether the menu of languages is open.
    choosing: bool,
    /// Whether a dictation could be written the last time anything about that changed.
    writes: bool,
    /// A language just came, so the mic can be used.
    came: bool,
}

struct Take {
    recording: Arc<Recording>,
    /// Held by each op that takes sound from pocketd, so the parts are added in the order they were spoken.
    turn: Arc<futures::lock::Mutex<()>>,
    writing: bool,
    wrote: Option<Result<Option<Written>, String>>,
}

/// The first dictation, kept so it can be written again in the language it was really spoken in.
struct Said {
    target: Target,
    lang: &'static str,
    recording: Arc<Recording>,
    again: Option<Again>,
}

struct Again {
    lang: &'static str,
    /// What is being written, once it is.
    writing: Option<Arc<Recording>>,
    /// The language dictations were set to before, put back when it isn't written in `lang` after all.
    before: Option<&'static str>,
    /// What this set it to; another by then is the user's own later choice, and stays.
    set: Option<&'static str>,
    /// Whether `lang` wasn't asked for until now.
    added: bool,
}

impl Drop for Again {
    fn drop(&mut self) {
        if let Some(copy) = &self.writing {
            copy.discard();
        }
    }
}

enum Heard {
    Words(String),
    Done(Result<Option<Written>, String>),
}

/// Writes `recording` down on a thread of its own, as that takes as long as the dictation does.
fn read(recording: Arc<Recording>, dir: PathBuf, langs: Vec<&'static str>) -> UnboundedReceiver<Heard> {
    let (tx, rx) = unbounded();
    std::thread::spawn(move || {
        let wrote = dictation::write::write(&recording, &dir, &langs, |words| _ = tx.unbounded_send(Heard::Words(words.into())));
        _ = tx.unbounded_send(Heard::Done(wrote));
    });
    rx
}

impl Mic {
    pub(super) fn new(speech: Entity<Speech>, cx: &App) -> Self {
        let writes = !speech.read(cx).writes().is_empty();
        Self { speech, take: None, kept: Vec::new(), said: None, choosing: false, writes, came: false }
    }

    fn drop_take(&mut self) {
        if let Some(take) = self.take.take() {
            take.recording.discard();
        }
    }

    /// Whether nothing here can write the recording and nothing that could is coming.
    fn stranded(&self, cx: &App) -> bool {
        let speech = self.speech.read(cx);
        speech.writes().is_empty() && speech.awaited().is_none() && self.take.as_ref().is_some_and(|t| !t.writing && t.wrote.is_none())
    }
}

impl Desktop {
    /// Ends the dictation into the New session prompt, keeping its words or not; returns whether there was one, so the key is taken.
    pub(crate) fn leave_prompt_dictation(&mut self, keep: bool, window: &mut Window, cx: &mut Context<Self>) -> bool {
        let target = Target::Prompt(self.new_form.read(cx).prompt.clone());
        self.chats.composer.update(cx, |c, cx| c.leave_dictation(&target, keep, window, cx))
    }
}

impl ComposerState {
    /// Dictates to `target`, or asks to download what that takes when nothing here can write.
    fn press_mic(&mut self, target: Target, window: &mut Window, cx: &mut Context<Self>) {
        self.focus_target(&target, window, cx);
        let speech = self.mic.speech.read(cx);
        if speech.writes().is_empty() && speech.awaited().is_none() {
            self.voice.ask(target, guess());
            self.mic.choosing = false;
            return cx.notify();
        }
        if speech.shelf().stopped().is_some() {
            self.mic.speech.update(cx, |s, cx| s.resume(cx));
        }
        self.dictate(target, window, cx);
    }

    /// Enter and Esc end a dictation from the input it goes in.
    fn focus_target(&mut self, target: &Target, window: &mut Window, cx: &mut Context<Self>) {
        match target {
            Target::Prompt(prompt) => prompt.update(cx, |s, cx| s.focus(window, cx)),
            Target::Chat(agent) => {
                self.take_input(agent, window, cx);
                self.input.update(cx, |s, cx| s.focus(window, cx));
            }
        }
    }

    /// Records right away and gets `lang` meanwhile.
    fn start_talking(&mut self, target: Target, lang: &'static str, window: &mut Window, cx: &mut Context<Self>) {
        self.focus_target(&target, window, cx);
        self.mic.speech.update(cx, |s, cx| s.start(lang, cx));
        self.dictate(target, window, cx);
    }

    fn dictate(&mut self, target: Target, window: &mut Window, cx: &mut Context<Self>) {
        if !self.voice.begin(target) {
            return;
        }
        self.mic.drop_take();
        (self.mic.said, self.mic.choosing, self.mic.came) = (None, false, false);
        self.mic.take = Some(Take { recording: Arc::default(), turn: Arc::default(), writing: false, wrote: None });
        cx.notify();
        let reply = ask(json!({ "op": "mic.start" }), START_WITHIN, cx);
        cx.spawn_in(window, async move |this, cx| {
            let reply = reply.await.map(|_| ());
            _ = this.update_in(cx, |this, window, cx| {
                match this.voice.started(reply, Instant::now()) {
                    Started::Listening => {
                        this.hear(window, cx);
                        this.write_take(window, cx);
                    }
                    Started::Nothing => this.mic.drop_take(),
                    Started::Failed(error) => {
                        this.mic.drop_take();
                        cx.emit(ChatBoxEvent::Failed(error));
                    }
                    Started::Cancel => {
                        this.mic.drop_take();
                        this.end("mic.cancel", window, cx);
                    }
                }
                cx.notify();
            });
        })
        .detach();
    }

    fn hear(&mut self, window: &mut Window, cx: &mut Context<Self>) {
        let (Some((_, since)), Some(take)) = (self.voice.listening(), &self.mic.take) else { return };
        let (recording, turn) = (take.recording.clone(), take.turn.clone());
        cx.spawn_in(window, async move |this, cx| {
            loop {
                cx.background_executor().timer(HEAR_EVERY).await;
                let _turn = turn.lock().await;
                let asked = this.update(cx, |this, cx| {
                    let on = this.voice.listening().is_some_and(|(_, at)| at == since);
                    on.then(|| ask(json!({ "op": "mic.heard" }), HEAR_WITHIN, cx))
                });
                let Ok(Some(reply)) = asked else { return };
                let heard = reply.await;
                match &heard {
                    Ok(m) => recording.push(&m.bytes()),
                    Err(_) => {
                        // pocketd may still be recording, and no other dictation can begin until this one is `recorded`.
                        let lost = this.update(cx, |this, cx| {
                            let on = this.voice.listening().is_some_and(|(_, at)| at == since);
                            on.then(|| {
                                this.voice.stop(Instant::now());
                                cx.notify();
                                ask(json!({ "op": "mic.cancel" }), HEAR_WITHIN, cx)
                            })
                        });
                        let Ok(Some(cancelled)) = lost else { return };
                        _ = cancelled.await;
                    }
                }
                _ = this.update_in(cx, |this, window, cx| {
                    if let Err(error) = heard {
                        return this.recorded(Err(error), window, cx);
                    }
                    let Some(target) = this.voice.listening().filter(|(_, at)| *at == since).map(|(t, _)| t.clone()) else { return };
                    if since.elapsed() >= LONGEST {
                        this.stop_dictation(&target, window, cx);
                    }
                });
            }
        })
        .detach();
    }

    /// Stops `target`'s dictation and keeps its words; returns whether there was one, so its Enter is taken.
    pub(crate) fn stop_dictation(&mut self, target: &Target, window: &mut Window, cx: &mut Context<Self>) -> bool {
        self.leave_dictation(target, true, window, cx)
    }

    /// Cancels `target`'s dictation; returns whether there was one, so its Esc is taken.
    pub(super) fn cancel_dictation(&mut self, target: &Target, window: &mut Window, cx: &mut Context<Self>) -> bool {
        self.leave_dictation(target, false, window, cx)
    }

    fn leave_dictation(&mut self, target: &Target, keep: bool, window: &mut Window, cx: &mut Context<Self>) -> bool {
        if !keep && self.voice.fold(target) {
            cx.notify();
            return true;
        }
        if !self.voice.owns(target) {
            return false;
        }
        let now = Instant::now();
        match if keep { self.voice.stop(now) } else { self.voice.cancel(now) } {
            Order::Nothing => {}
            Order::Stop => self.end("mic.stop", window, cx),
            Order::Cancel => {
                // First, so it waits for the sound still being asked for, which would else be the next dictation's.
                self.end("mic.cancel", window, cx);
                self.forget_take(window, cx);
            }
            Order::Drop => self.forget_take(window, cx),
        }
        cx.notify();
        true
    }

    /// Lets the recording go and takes its words back out of the input.
    fn forget_take(&mut self, window: &mut Window, cx: &mut Context<Self>) {
        self.mic.drop_take();
        self.erase(window, cx);
    }

    fn erase(&mut self, window: &mut Window, cx: &mut Context<Self>) {
        if let Some(target) = self.voice.shown.as_ref().map(|(target, _)| target.clone()) {
            self.write_dictated(&target, "", window, cx);
        }
        self.voice.shown = None;
    }

    fn end(&mut self, op: &'static str, window: &mut Window, cx: &mut Context<Self>) {
        let take = self.mic.take.as_ref().map(|t| (t.recording.clone(), t.turn.clone()));
        cx.spawn_in(window, async move |this, cx| {
            let _turn = match &take {
                Some((_, turn)) => Some(turn.lock().await),
                None => None,
            };
            let Ok(reply) = this.update(cx, |_, cx| ask(json!({ "op": op }), END_WITHIN, cx)) else { return };
            let reply = reply.await.map(|m| {
                if let Some((recording, _)) = &take {
                    recording.push(&m.bytes());
                }
            });
            _ = this.update_in(cx, |this, window, cx| this.recorded(reply, window, cx));
        })
        .detach();
    }

    fn recorded(&mut self, reply: Result<(), String>, window: &mut Window, cx: &mut Context<Self>) {
        let reply = match reply {
            // What was heard before pocketd was lost still gets written.
            Err(error) if self.mic.take.as_ref().is_some_and(|t| !t.recording.silent()) => {
                cx.emit(ChatBoxEvent::Failed(error));
                Ok(())
            }
            reply => reply,
        };
        match self.voice.recorded(reply) {
            Recorded::Write => {
                if let Some(take) = &self.mic.take {
                    take.recording.end();
                }
                self.write_take(window, cx);
                self.settle(window, cx);
                self.keep_stranded(window, cx);
            }
            Recorded::Failed(error) => {
                self.forget_take(window, cx);
                cx.emit(ChatBoxEvent::Failed(error));
            }
            Recorded::Nothing => self.forget_take(window, cx),
        }
        cx.notify();
    }

    /// Writes the recording down once a language is here for it, from its start, into the input as the words come.
    fn write_take(&mut self, window: &mut Window, cx: &mut Context<Self>) {
        let (langs, dir) = self.mic.speech.read_with(cx, |s, _| (s.writes(), s.dir().to_path_buf()));
        let Some(take) = self.mic.take.as_mut().filter(|t| !t.writing && t.wrote.is_none()) else { return };
        if langs.is_empty() || self.voice.hearing().is_none() {
            return;
        }
        take.writing = true;
        let recording = take.recording.clone();
        let mut words = read(recording.clone(), dir, langs);
        cx.spawn_in(window, async move |this, cx| {
            while let Some(heard) = words.next().await {
                let on = this.update_in(cx, |this, window, cx| {
                    let Some(take) = this.mic.take.as_mut().filter(|t| Arc::ptr_eq(&t.recording, &recording)) else { return false };
                    match heard {
                        Heard::Words(text) => {
                            if let Some(target) = this.voice.hearing().cloned() {
                                this.write_dictated(&target, &text, window, cx);
                            }
                        }
                        Heard::Done(wrote) => {
                            (take.writing, take.wrote) = (false, Some(wrote));
                            this.settle(window, cx);
                        }
                    }
                    true
                });
                if !matches!(on, Ok(true)) {
                    return;
                }
            }
        })
        .detach();
    }

    /// Ends the dictation once its recording is over and written down.
    fn settle(&mut self, window: &mut Window, cx: &mut Context<Self>) {
        let Some(wrote) = self.mic.take.as_ref().and_then(|t| t.wrote.clone()) else { return };
        let lang = wrote.as_ref().ok().and_then(|w| w.as_ref()).map(|w| w.lang);
        match self.voice.wrote(wrote.map(|w| w.map(|w| w.text).unwrap_or_default())) {
            Done::Nothing => return,
            Done::Insert { target, text } => {
                self.write_dictated(&target, &text, window, cx);
                let take = self.mic.take.take();
                match (take, lang) {
                    (Some(take), Some(lang)) if self.mic.speech.read(cx).unmet() => {
                        self.mic.said = Some(Said { target, lang, recording: take.recording, again: None });
                        self.mic.speech.update(cx, |s, cx| s.meet(cx));
                    }
                    _ => self.voice.shown = None,
                }
            }
            Done::Silent => {
                self.forget_take(window, cx);
                cx.emit(ChatBoxEvent::Failed(t("No speech was heard").into()));
            }
            Done::Failed { target } => self.keep_take(target, window, cx),
        }
        cx.notify();
    }

    /// Fails a dictation that waits for a language given up in Settings.
    fn keep_stranded(&mut self, window: &mut Window, cx: &mut Context<Self>) {
        if self.mic.stranded(cx)
            && let Done::Failed { target } = self.voice.wrote(Err("no language to write in".into()))
        {
            self.keep_take(target, window, cx);
        }
    }

    fn keep_take(&mut self, target: Target, window: &mut Window, cx: &mut Context<Self>) {
        self.mic.kept.extend(self.mic.take.take().map(|take| (target, take)));
        self.erase(window, cx);
    }

    fn retry_take(&mut self, target: &Target, window: &mut Window, cx: &mut Context<Self>) {
        if !self.voice.retry(target) {
            return cx.emit(ChatBoxEvent::Failed(t("Another chat is being dictated to").into()));
        }
        self.mic.said = None;
        let kept = self.mic.kept.iter().position(|(of, _)| of == target).map(|at| self.mic.kept.remove(at).1);
        self.mic.take = kept.map(|kept| Take { wrote: None, ..kept });
        if self.mic.stranded(cx) {
            self.mic.speech.update(cx, |s, cx| s.start(guess(), cx));
        }
        self.write_take(window, cx);
        cx.notify();
    }

    /// Lets go of the recording kept for `target`.
    pub(super) fn drop_kept(&mut self, target: &Target, cx: &mut Context<Self>) {
        self.voice.failed.retain(|(of, _)| of != target);
        self.mic.kept.retain(|(of, _)| of != target);
        cx.notify();
    }

    /// The first dictation was spoken in `lang`: writes it again, and the later ones, in that.
    fn spoke(&mut self, lang: &'static str, window: &mut Window, cx: &mut Context<Self>) {
        self.mic.choosing = false;
        cx.notify();
        let Some(said) = self.mic.said.as_mut().filter(|s| s.lang != lang) else { return };
        let speech = self.mic.speech.read(cx);
        // With its model here, telling the languages apart missed it.
        let set = speech.writes().contains(&lang).then_some(lang);
        said.again = Some(Again { lang, writing: None, before: speech.speak(), set, added: !speech.shelf().langs().contains(&lang) });
        self.mic.speech.update(cx, |s, cx| {
            s.set_speak(set, cx);
            if set.is_none() {
                s.add(lang, true, cx);
            }
        });
        self.write_again(window, cx);
    }

    fn write_again(&mut self, window: &mut Window, cx: &mut Context<Self>) {
        let speech = self.mic.speech.read(cx);
        let Some(said) = &mut self.mic.said else { return };
        let Some(again) = said.again.as_mut().filter(|a| a.writing.is_none() && speech.shelf().ready(a.lang)) else { return };
        let (lang, copy) = (again.lang, Arc::new(said.recording.copy()));
        again.writing = Some(copy.clone());
        let mut words = read(copy.clone(), speech.dir().to_path_buf(), vec![lang]);
        cx.spawn_in(window, async move |this, cx| {
            let wrote = loop {
                match words.next().await {
                    Some(Heard::Words(_)) => {}
                    Some(Heard::Done(wrote)) => break wrote,
                    None => return,
                }
            };
            _ = this.update_in(cx, |this, window, cx| {
                let still = |s: &&mut Said| s.again.as_ref().and_then(|a| a.writing.as_ref()).is_some_and(|w| Arc::ptr_eq(w, &copy));
                let Some(said) = this.mic.said.as_mut().filter(still) else { return };
                let again = said.again.take();
                let target = said.target.clone();
                match wrote {
                    Ok(Some(words)) if !words.text.trim().is_empty() => {
                        said.lang = lang;
                        if this.still_said(&target, cx) {
                            this.write_dictated(&target, &words.text, window, cx);
                        }
                    }
                    _ => {
                        this.give_up(again, cx);
                        cx.emit(ChatBoxEvent::Failed(t("Couldn\u{2019}t write that down").into()));
                    }
                }
                cx.notify();
            });
        })
        .detach();
    }

    fn keep_as_written(&mut self, cx: &mut Context<Self>) {
        let again = self.mic.said.as_mut().and_then(|s| s.again.take());
        self.give_up(again, cx);
        cx.notify();
    }

    fn give_up(&mut self, again: Option<Again>, cx: &mut Context<Self>) {
        let Some(again) = again else { return };
        self.mic.speech.update(cx, |s, cx| {
            let speak = s.speak();
            if again.added && !s.shelf().ready(again.lang) && speak != Some(again.lang) {
                s.remove(again.lang, cx);
            }
            if speak == again.set {
                s.set_speak(again.before, cx);
            }
        });
    }

    /// Whether the first dictation's words are still in `target` as they were written.
    fn still_said(&self, target: &Target, cx: &App) -> bool {
        let value = match target {
            Target::Prompt(prompt) => prompt.read(cx).value().to_string(),
            Target::Chat(agent) => self.draft_of(agent, cx).0,
        };
        self.voice.shown.as_ref().is_some_and(|(of, shown)| of == target && shown.place(&value).is_some())
    }

    /// A language came, went or stopped coming.
    fn speech_changed(&mut self, window: &mut Window, cx: &mut Context<Self>) {
        let writes = !self.mic.speech.read(cx).writes().is_empty();
        if writes && !self.mic.writes && self.voice.free() {
            if matches!(self.voice.phase, Phase::Asking { .. }) {
                self.voice.phase = Phase::Idle;
            }
            self.mic.came = true;
            cx.spawn(async move |this, cx| {
                cx.background_executor().timer(CAME_FOR).await;
                _ = this.update(cx, |this, cx| {
                    this.mic.came = false;
                    cx.notify();
                });
            })
            .detach();
        }
        self.mic.writes = writes;
        self.write_take(window, cx);
        self.keep_stranded(window, cx);
        let again = self.mic.said.as_ref().and_then(|s| s.again.as_ref());
        if again.is_some_and(|a| a.writing.is_none() && !self.mic.speech.read(cx).shelf().langs().contains(&a.lang)) {
            self.keep_as_written(cx);
        }
        self.write_again(window, cx);
        cx.notify();
    }

    /// Puts `text` in the input it was said for, over the words heard before it or at the cursor, or at the end of its
    /// chat's draft when another chat holds the input. An empty `text` takes the heard words out.
    fn write_dictated(&mut self, target: &Target, text: &str, window: &mut Window, cx: &mut Context<Self>) {
        let shown = self.voice.shown.take().filter(|(of, _)| of == target).map(|(_, s)| s);
        let input = match target {
            Target::Prompt(prompt) => prompt.clone(),
            Target::Chat(agent) if self.holds(agent) => self.input.clone(),
            Target::Chat(agent) => {
                let (draft, _) = self.drafts.parked_mut(agent);
                let end = draft.len()..draft.len();
                let edit = written(draft, end, shown.as_ref(), text);
                self.voice.shown = keep(
                    target,
                    shown,
                    edit.map(|(range, now)| {
                        draft.replace_range(range, &now.text);
                        now
                    }),
                );
                return;
            }
        };
        let (value, selection) = (input.read(cx).value(), input.read(cx).selected_range());
        let edit = written(&value, selection, shown.as_ref(), text);
        self.voice.shown = keep(
            target,
            shown,
            edit.map(|(range, now)| {
                input.update(cx, |s, cx| {
                    let (kept, reversed) = (outside(s.selected_range(), &range, now.text.len()), s.is_selection_reversed());
                    s.set_selected_range(range, cx);
                    s.replace_text_in_range(None, &now.text, window, cx);
                    if let Some(selection) = kept {
                        s.set_selected_range_with_direction(selection, reversed, cx);
                    }
                });
                now
            }),
        );
    }
}

/// The user's selection once `range` is rewritten `len` bytes long, when it lies apart from `range`; None when it
/// touches it, where the cursor follows the words.
fn outside(selection: Range<usize>, range: &Range<usize>, len: usize) -> Option<Range<usize>> {
    if selection.end < range.start {
        return Some(selection);
    }
    let moved = |i: usize| i - range.len() + len;
    (selection.start > range.end).then(|| moved(selection.start)..moved(selection.end))
}

/// What a dictation shows after a write: the words just written, else what it showed before.
fn keep(target: &Target, before: Option<Shown>, written: Option<Shown>) -> Option<(Target, Shown)> {
    written.or(before).map(|s| (target.clone(), s))
}

/// An op of this machine's pocketd, answered off the UI thread: the mic is always local, wherever the chat's project is.
fn ask(request: serde_json::Value, within: Duration, cx: &mut Context<ComposerState>) -> Task<Result<daemon::Msg, String>> {
    cx.background_executor().spawn(async move { daemon::request_to(&daemon::Endpoint::own(), &request, within) })
}

/// Keeps what the composer dictates, and what `desktop.json` remembers of it, in step with the languages here.
pub(super) fn watch(composer: &Entity<ComposerState>, window: &mut Window, cx: &mut Context<Desktop>) -> [Subscription; 2] {
    let speech = composer.read(cx).mic.speech.clone();
    [
        cx.observe_in(&speech, window, |d, _, window, cx| d.chats.composer.update(cx, |c, cx| c.speech_changed(window, cx))),
        cx.subscribe(&speech, |d, speech, _: &crate::speech::SpeechChanged, cx| {
            d.store.dictation = speech.read(cx).kept();
            d.save_soon(cx);
        }),
    ]
}

#[cfg(test)]
mod tests {
    use super::{Clock, Done, Order, Pill, Recorded, Show, Shown, Started, Voice, clock_label, outside, spaced, written};
    use std::time::{Duration, Instant};

    fn listening(now: Instant) -> Voice<&'static str> {
        let mut voice = Voice::<&str>::default();
        assert!(voice.begin("a"));
        assert_eq!(voice.started(Ok(()), now), Started::Listening);
        voice
    }

    #[test]
    fn a_mic_that_asks_first_folds_on_escape_and_never_takes_enter() {
        let mut voice = Voice::<&str>::default();
        voice.ask("a", "vi");
        assert_eq!((voice.show(&"a"), voice.show(&"b")), (Show::Ask("vi"), Show::Mic));
        assert!(!voice.owns(&"a"), "Enter still sends");
        assert!(!voice.fold(&"b"));
        assert!(voice.fold(&"a"));
        assert_eq!(voice.show(&"a"), Show::Mic);
    }

    #[test]
    fn words_written_before_the_recording_is_over_wait_for_it() {
        let t0 = Instant::now();
        let mut voice = listening(t0);
        assert_eq!(voice.wrote(Err("no model".into())), Done::Nothing);
        assert_eq!(voice.show(&"a"), Show::Pill(Pill { clock: Clock::Running(t0), lively: true }));
    }

    #[test]
    fn a_recording_that_could_not_be_written_is_kept_until_it_is_tried_again_or_let_go() {
        let t0 = Instant::now();
        let failed = || {
            let mut voice = listening(t0);
            voice.stop(t0 + Duration::from_secs(5));
            voice.recorded(Ok(()));
            assert_eq!(voice.wrote(Err("no model".into())), Done::Failed { target: "a" });
            voice
        };
        let mut voice = failed();
        assert_eq!((voice.failed(&"a"), voice.failed(&"b")), (Some(Duration::from_secs(5)), None));
        assert_eq!((voice.show(&"a"), voice.show(&"b")), (Show::Hidden, Show::Mic));
        assert!(voice.retry(&"a"));
        assert_eq!(voice.wrote(Ok("fix it".into())), Done::Insert { target: "a", text: "fix it".into() });
        assert_eq!(voice.show(&"a"), Show::Mic);
    }

    #[test]
    fn another_chats_dictation_leaves_a_kept_recording_alone() {
        let t0 = Instant::now();
        let mut voice = listening(t0);
        voice.stop(t0 + Duration::from_secs(5));
        voice.recorded(Ok(()));
        voice.wrote(Err("no model".into()));
        assert!(voice.begin("b"));
        assert_eq!(voice.failed(&"a"), Some(Duration::from_secs(5)));
        assert!(!voice.retry(&"a"), "one dictation at a time");
        voice.cancel(t0);
        voice.started(Err("gone".into()), t0);
        voice.shown = Some(("b", Shown { at: 0, after: 0, text: "fix it".into(), under: String::new() }));
        assert!(voice.retry(&"a"));
        assert!(voice.owns(&"a"));
        assert_eq!(voice.shown, None, "giving up on a's words leaves b's");
    }

    #[test]
    fn two_chats_whose_dictations_failed_each_keep_their_recording() {
        let t0 = Instant::now();
        let mut voice = Voice::<&str>::default();
        for (chat, secs) in [("a", 5), ("b", 9)] {
            assert!(voice.begin(chat));
            voice.started(Ok(()), t0);
            voice.stop(t0 + Duration::from_secs(secs));
            voice.recorded(Ok(()));
            assert_eq!(voice.wrote(Err("no model".into())), Done::Failed { target: chat });
        }
        assert_eq!((voice.failed(&"a"), voice.failed(&"b")), (Some(Duration::from_secs(5)), Some(Duration::from_secs(9))));
        assert!(voice.retry(&"b"));
        assert!(voice.owns(&"b"));
        assert_eq!(voice.failed(&"a"), Some(Duration::from_secs(5)));
    }

    #[test]
    fn pressing_the_mic_shows_a_quiet_pill_at_zero() {
        let mut voice = Voice::<&str>::default();
        assert!(voice.begin("a"));
        assert_eq!(voice.show(&"a"), Show::Pill(Pill { clock: Clock::Stopped(Duration::ZERO), lively: false }));
    }

    #[test]
    fn the_clock_runs_from_the_moment_pocketd_starts_listening() {
        let t0 = Instant::now();
        let voice = listening(t0);
        assert_eq!(voice.show(&"a"), Show::Pill(Pill { clock: Clock::Running(t0), lively: true }));
    }

    #[test]
    fn a_second_dictation_cannot_begin_while_one_is_on() {
        let mut voice = listening(Instant::now());
        assert!(!voice.begin("b"));
        assert!(voice.owns(&"a"));
    }

    #[test]
    fn another_chat_shows_neither_mic_nor_pill_while_one_dictates() {
        let voice = listening(Instant::now());
        assert_eq!(voice.show(&"b"), Show::Hidden);
        assert!(!voice.owns(&"b"));
    }

    #[test]
    fn stopping_waits_for_the_transcript_then_inserts_it_for_the_chat_it_began_in() {
        let t0 = Instant::now();
        let mut voice = listening(t0);
        assert_eq!(voice.stop(t0 + Duration::from_secs(7)), Order::Stop);
        assert_eq!(voice.show(&"a"), Show::Pill(Pill { clock: Clock::Stopped(Duration::from_secs(7)), lively: false }));
        assert_eq!(voice.recorded(Ok(())), Recorded::Write);
        assert_eq!(voice.wrote(Ok("fix the bug".into())), Done::Insert { target: "a", text: "fix the bug".into() });
        assert_eq!(voice.show(&"a"), Show::Mic);
    }

    #[test]
    fn escape_while_listening_cancels_and_inserts_nothing() {
        let t0 = Instant::now();
        let mut voice = listening(t0);
        assert_eq!(voice.cancel(t0 + Duration::from_secs(2)), Order::Cancel);
        assert_eq!(voice.wrote(Ok("said before escape".into())), Done::Nothing);
        assert_eq!(voice.recorded(Ok(())), Recorded::Nothing);
        assert_eq!(voice.show(&"a"), Show::Mic);
    }

    #[test]
    fn escape_while_transcribing_drops_the_transcript() {
        let t0 = Instant::now();
        let mut voice = listening(t0);
        assert_eq!(voice.stop(t0 + Duration::from_secs(2)), Order::Stop);
        assert_eq!(voice.recorded(Ok(())), Recorded::Write);
        assert_eq!(voice.cancel(t0 + Duration::from_secs(3)), Order::Drop);
        assert_eq!(voice.wrote(Ok("said before escape".into())), Done::Nothing);
        assert_eq!(voice.show(&"a"), Show::Mic);
    }

    #[test]
    fn escape_before_pocketd_listens_ends_the_recording_it_then_begins() {
        let mut voice = Voice::<&str>::default();
        voice.begin("a");
        assert_eq!(voice.cancel(Instant::now()), Order::Nothing);
        assert_eq!(voice.started(Ok(()), Instant::now()), Started::Cancel);
        assert_eq!(voice.recorded(Ok(())), Recorded::Nothing);
        assert_eq!(voice.show(&"a"), Show::Mic);
    }

    #[test]
    fn a_start_that_failed_after_escape_says_nothing() {
        let mut voice = Voice::<&str>::default();
        voice.begin("a");
        voice.cancel(Instant::now());
        assert_eq!(voice.started(Err("No audio detected".into()), Instant::now()), Started::Nothing);
        assert_eq!(voice.show(&"a"), Show::Mic);
    }

    #[test]
    fn a_failed_start_returns_to_idle_with_pocketds_words() {
        let mut voice = Voice::<&str>::default();
        voice.begin("a");
        assert_eq!(voice.started(Err("The microphone is in use".into()), Instant::now()), Started::Failed("The microphone is in use".into()));
        assert_eq!(voice.show(&"a"), Show::Mic);
    }

    #[test]
    fn a_silent_mic_returns_to_idle_with_pocketds_words() {
        let t0 = Instant::now();
        let mut voice = listening(t0);
        voice.stop(t0);
        assert_eq!(voice.recorded(Err("Your mic is silent".into())), Recorded::Failed("Your mic is silent".into()));
        assert_eq!(voice.show(&"a"), Show::Mic);
    }

    #[test]
    fn an_empty_transcript_inserts_nothing() {
        let t0 = Instant::now();
        let mut voice = listening(t0);
        voice.stop(t0);
        voice.recorded(Ok(()));
        assert_eq!(voice.wrote(Ok("  ".into())), Done::Silent);
    }

    #[test]
    fn replies_that_match_no_phase_are_ignored() {
        let t0 = Instant::now();
        let mut voice = Voice::<&str>::default();
        assert_eq!(voice.started(Ok(()), t0), Started::Nothing);
        assert_eq!(voice.wrote(Ok("late".into())), Done::Nothing);
        let mut voice = listening(t0);
        assert_eq!(voice.started(Ok(()), t0 + Duration::from_secs(5)), Started::Nothing);
        assert_eq!(voice.wrote(Ok("late".into())), Done::Nothing);
        assert_eq!(voice.show(&"a"), Show::Pill(Pill { clock: Clock::Running(t0), lively: true }));
    }

    #[test]
    fn a_second_press_while_finishing_changes_nothing() {
        let t0 = Instant::now();
        let mut voice = listening(t0);
        voice.stop(t0);
        assert_eq!(voice.stop(t0), Order::Nothing);
        assert_eq!(voice.cancel(t0), Order::Nothing);
        assert!(voice.owns(&"a"));
    }

    #[test]
    fn the_timer_reads_minutes_and_two_digit_seconds() {
        assert_eq!(clock_label(Duration::ZERO), "0:00");
        assert_eq!(clock_label(Duration::from_millis(7900)), "0:07");
        assert_eq!(clock_label(Duration::from_secs(65)), "1:05");
        assert_eq!(clock_label(Duration::from_secs(600)), "10:00");
    }

    #[test]
    fn dictated_words_are_spaced_from_the_words_beside_them() {
        assert_eq!(spaced("", "", " fix it "), "fix it");
        assert_eq!(spaced("please", "", "fix it"), " fix it");
        assert_eq!(spaced("please ", "", "fix it"), "fix it");
        assert_eq!(spaced("please\n", "", "fix it"), "fix it");
        assert_eq!(spaced("", "now", "fix it"), "fix it ");
        assert_eq!(spaced("a", ". Thanks", "b"), " b");
    }

    #[test]
    fn a_dictation_for_the_prompt_leaves_the_chats_boxes_alone() {
        #[derive(Clone, Debug, PartialEq)]
        enum Place {
            Chat(&'static str),
            Prompt,
        }
        let t0 = Instant::now();
        let mut voice = Voice::default();
        assert!(voice.begin(Place::Prompt));
        assert_eq!(voice.started(Ok(()), t0), Started::Listening);
        assert!(voice.owns(&Place::Prompt));
        assert!(!voice.owns(&Place::Chat("a")));
        assert_eq!(voice.show(&Place::Chat("a")), Show::Hidden);
        assert!(!voice.begin(Place::Chat("a")));
        voice.stop(t0);
        voice.recorded(Ok(()));
        assert_eq!(voice.wrote(Ok("hello".into())), Done::Insert { target: Place::Prompt, text: "hello".into() });
        assert_eq!(voice.show(&Place::Chat("a")), Show::Mic);
    }

    fn write(value: &str, cursor: usize, shown: Option<&Shown>, said: &str) -> (String, Shown) {
        let (range, now) = written(value, cursor..cursor, shown, said).expect("an edit");
        let mut out = value.to_string();
        out.replace_range(range, &now.text);
        (out, now)
    }

    #[test]
    fn words_said_over_a_selection_give_it_back_when_nothing_is_kept() {
        let (range, shown) = written("keep this", 5..9, None, "that").expect("an edit");
        let mut value = "keep this".to_string();
        value.replace_range(range, &shown.text);
        assert_eq!(value, "keep that");
        let (value, shown) = write(&value, 0, Some(&shown), "that one");
        assert_eq!(value, "keep that one");
        let (value, _) = write(&value, 0, Some(&shown), "");
        assert_eq!(value, "keep this");
    }

    #[test]
    fn a_selection_apart_from_the_heard_words_stays_put() {
        assert_eq!(outside(0..4, &(6..9), 12), Some(0..4), "before the words");
        assert_eq!(outside(12..14, &(6..9), 5), Some(14..16), "after them, moved by how much they grew");
        assert_eq!(outside(9..9, &(6..9), 12), None, "a cursor at their end follows them");
        assert_eq!(outside(6..9, &(6..9), 12), None, "the words themselves");
    }

    #[test]
    fn a_hearing_that_changes_nothing_leaves_the_input_alone() {
        let (value, shown) = write("please", 6, None, "fix");
        assert_eq!(written(&value, 0..0, Some(&shown), "fix"), None);
        assert_eq!(written("please", 6..6, None, ""), None, "nothing shown, nothing said");
        assert!(written("please", 6..6, Some(&shown), "fix").is_some(), "words gone from the input are written again");
    }

    #[test]
    fn words_heard_go_in_at_the_cursor_and_each_newer_hearing_replaces_them() {
        let (value, shown) = write("please", 6, None, "fix");
        assert_eq!(value, "please fix");
        let (value, shown) = write(&value, 0, Some(&shown), "fix the build");
        assert_eq!(value, "please fix the build", "the cursor moved, the words stayed where they began");
        let (value, _) = write(&value, 0, Some(&shown), "Fix the build.");
        assert_eq!(value, "please Fix the build.");
    }

    #[test]
    fn heard_words_are_found_again_after_typing_before_them() {
        let (value, shown) = write("a b", 1, None, "said");
        assert_eq!(value, "a said b");
        let typed = format!("xx {value}");
        let (value, _) = write(&typed, 0, Some(&shown), "said more");
        assert_eq!(value, "xx a said more b");
    }

    #[test]
    fn the_same_words_typed_elsewhere_are_not_the_ones_said() {
        let (value, shown) = write("Please fix it;", 14, None, "fix it");
        assert_eq!(value, "Please fix it; fix it");
        assert_eq!(shown.place(&format!("Oh. {value}")), Some(18..25));
        assert_eq!(shown.place(&format!("{value} now")), Some(14..21));
        assert_eq!(shown.place("Please fix it; do it"), None);
    }

    #[test]
    fn nothing_said_takes_the_heard_words_out() {
        let (value, shown) = write("please", 6, None, "fix it");
        let (value, now) = write(&value, 6, Some(&shown), "");
        assert_eq!(value, "please");
        assert_eq!(now, Shown { at: 6, after: 0, text: String::new(), under: String::new() });
    }

    #[test]
    fn hearings_into_a_parked_draft_leave_the_final_words_once() {
        let (mut draft, mut shown) = ("note".to_string(), None);
        for said in ["fix", "fix the", "fix the build", "Fix the build."] {
            let end = draft.len();
            let now;
            (draft, now) = write(&draft, end, shown.as_ref(), said);
            shown = Some(now);
        }
        assert_eq!(draft, "note Fix the build.");
    }

    #[test]
    fn heard_words_deleted_from_the_input_come_back_at_the_cursor() {
        let (_, shown) = write("note", 4, None, "one");
        let (value, _) = write("note", 4, Some(&shown), "one two");
        assert_eq!(value, "note one two");
    }
}
