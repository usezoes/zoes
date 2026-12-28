use crate::bots::face::{self, Act, Actor, Looks};
use agents::Item;
use chat::{Block, ToolCall, ToolKind, ToolStatus};
use gpui_kit::*;
use std::cell::RefCell;
use std::rc::Rc;
use std::time::{Duration, Instant};
use theme::*;

/// How tall the row under a chat's messages is, which is kept for this line while nothing shows in it, so that nothing
/// moves as an agent begins and ends its work. It holds two lines of text.
const HEIGHT: f32 = 36.;
const FACE: f32 = 32.;
/// How long a line stands before another takes its place, so that quick steps can be read.
const STAND: Duration = Duration::from_millis(700);
/// How long the last line stays once the work ended.
const LINGER: Duration = Duration::from_millis(250);
/// How long it then takes to fade.
const FADE: Duration = Duration::from_millis(240);
const POP: Duration = Duration::from_millis(420);
const ENTER: Duration = Duration::from_millis(350);
const SWEEP: Duration = Duration::from_millis(1100);

#[derive(Clone, Debug, PartialEq)]
struct Line {
    text: String,
    since: Instant,
}

/// What an agent does now, as the line under its chat shows it.
#[derive(Default, Debug)]
pub(super) struct Doing {
    line: Option<Line>,
    mascot: Option<Rc<RefCell<Actor>>>,
    act: Act,
    began: Option<Instant>,
    /// When the work ended, while the line still shows.
    ended: Option<Instant>,
}

impl Doing {
    /// Takes what the agent of `looks` does now, in words and as its mascot does it, `None` once it rests, and says how
    /// soon the line changes though nothing else does.
    pub(super) fn set(&mut self, doing: Option<(String, Act)>, looks: Looks, now: Instant) -> Option<Duration> {
        let since = |at: Instant| now.saturating_duration_since(at);
        let Some((text, act)) = doing else {
            self.line.as_ref()?;
            let left = (LINGER + FADE).checked_sub(since(*self.ended.get_or_insert(now))).filter(|left| !left.is_zero());
            if left.is_none() {
                *self = Self::default();
            }
            return left;
        };
        self.ended = None;
        self.act = act;
        self.mascot.get_or_insert_with(|| Rc::new(RefCell::new(Actor::on(looks, act)))).borrow_mut().play(looks, act, face::clock());
        self.began.get_or_insert(now);
        match &mut self.line {
            Some(line) if goes_on(&line.text, &text) => line.text = text,
            Some(line) if since(line.since) < STAND => return Some(STAND - since(line.since)),
            line => *line = Some(Line { text, since: now }),
        }
        None
    }

    /// `chat`'s row.
    pub(super) fn row(&self, chat: &str, looks: Looks, still: bool) -> Div {
        let row = div().h(px(HEIGHT)).w_full();
        let (Some(line), Some(mascot), Some(began)) = (self.line.clone(), self.mascot.clone(), self.began) else { return row };
        if still {
            return if self.ended.is_some() { row } else { row.child(drawn(&line.text, face::posing(looks, self.act, FACE), None, 1., 1., 1.)) };
        }
        let ended = self.ended;
        let id = SharedString::from(format!("doing-{chat}-{looks:?}-{}-{}", ended.is_some(), line.text));
        row.child(ui::own_view(id, move || {
            let (line, mascot) = (line.clone(), mascot.clone());
            let sweep = Animation::new(SWEEP).repeat_synced().with_max_fps(30.);
            div()
                .size_full()
                .with_animation("doing", sweep, move |d, t| {
                    let part = |at: Instant, of: Duration| (at.elapsed().as_secs_f32() / of.as_secs_f32()).min(1.);
                    let pop = ui::ease::cubic_bezier(0.34, 1.56, 0.64, 1.)(part(began, POP));
                    let enter = ui::ease::cubic_bezier(0.2, 0.8, 0.3, 1.)(part(line.since, ENTER));
                    let gone = ended.map_or(0., |at| (at.elapsed().saturating_sub(LINGER).as_secs_f32() / FADE.as_secs_f32()).min(1.));
                    let face = mascot.borrow_mut().drawn(looks, face::clock(), FACE * (0.5 + 0.5 * pop) * (1. - 0.4 * gone));
                    d.child(drawn(&line.text, face, Some(t), pop, enter, 1. - gone))
                })
                .into_any_element()
        }))
    }
}

/// Whether `next` is `line` with more said. pocketd sends the end of a long thought, so its start may be gone.
fn goes_on(line: &str, next: &str) -> bool {
    let next = next.trim_start_matches('…');
    let head = next.char_indices().nth(24).map_or(next, |(at, _)| &next[..at]);
    next.starts_with(line) || line.contains(head)
}

/// The mascot `face`, `pop` of the way in, beside `text` `enter` of the way in; `t` is how far its light
/// is, `None` for a line that holds still.
fn drawn(text: &str, face: Div, moving: Option<f32>, pop: f32, enter: f32, shown: f32) -> Div {
    let face = div().size(px(FACE)).flex_none().flex().items_center().justify_center().opacity(pop.min(1.)).child(face);
    let label = match moving {
        Some(t) => lit(text, t),
        None => StyledText::new(text.to_string()),
    };
    div()
        .size_full()
        .relative()
        .top(px(2. * (1. - shown)))
        .opacity(shown)
        .flex()
        .items_center()
        .gap(px(8.))
        .text_size(px(13.))
        .line_height(px(HEIGHT / 2.))
        .text_color(TEXT)
        .child(face)
        .child(div().min_w_0().relative().top(px(5. * (1. - enter))).opacity(enter).line_clamp(2).text_ellipsis().child(label))
}

/// `text` dimmed, with a band of light `t` of the way across it.
fn lit(text: &str, t: f32) -> StyledText {
    let peak = Hsla::from(TEXT);
    let base = peak.opacity(0.4);
    let n = text.chars().count().max(1) as f32;
    let runs: Vec<_> = text
        .char_indices()
        .enumerate()
        .map(|(i, (at, c))| (at..at + c.len_utf8(), ui::painted(ui::toward(base, peak, band((i as f32 + 0.5) / n, t)))))
        .collect();
    StyledText::new(text.to_string()).with_highlights(runs)
}

/// How lit the point `x` across a line is, `t` through a sweep.
fn band(x: f32, t: f32) -> f32 {
    (1. - (x - (-0.35 + 1.7 * t)).abs() / 0.35).max(0.)
}

/// What an agent of `provider` does at `item`, in words and as its mascot does it; `None` for what has no words.
pub(in crate::bots) fn said(item: &Item, provider: &str) -> Option<(String, Act)> {
    let done = chat::for_provider(provider).transcript(std::slice::from_ref(item));
    done.turns.iter().flat_map(|t| &t.blocks).find_map(|b| match b {
        Block::Thinking(m) => Some((m.text.clone(), Act::Thinking)),
        Block::Tool(call) => Some((tool(call), act(call))),
        _ => None,
    })
}

fn act(call: &ToolCall) -> Act {
    match &call.kind {
        // It looks at what came out of it.
        _ if call.status != ToolStatus::Running => Act::Thinking,
        ToolKind::Shell { .. } => Act::Running,
        ToolKind::Edit { .. } | ToolKind::Write { .. } | ToolKind::Page { .. } => Act::Editing,
        ToolKind::Search { .. } => Act::Searching,
        ToolKind::Fetch { .. } => Act::Browsing,
        ToolKind::Agent(_) | ToolKind::Workflow(_) => Act::Delegating,
        _ if call.name.contains("bot_thread") || call.name.contains("bot_send") => Act::Delegating,
        _ if call.name.contains("browser_") => Act::Browsing,
        ToolKind::Read { .. } | ToolKind::Question(_) | ToolKind::Other { .. } => Act::Working,
    }
}

fn tool(call: &ToolCall) -> String {
    let line = |s: &str| s.lines().map(str::trim).find(|l| !l.is_empty()).unwrap_or_default().to_string();
    let file = |path: &str| path.rsplit('/').next().unwrap_or(path).to_string();
    match &call.kind {
        ToolKind::Shell { description, .. } | ToolKind::Other { description, .. } if !description.is_empty() => line(description),
        ToolKind::Shell { command, .. } => line(command),
        ToolKind::Read { path } => i18n::tf("Reading {}", &[&file(path)]),
        ToolKind::Edit { path, .. } => i18n::tf("Editing {}", &[&file(path)]),
        ToolKind::Write { path, .. } => i18n::tf("Writing {}", &[&file(path)]),
        ToolKind::Search { query } => i18n::tf("Looking for {}", &[&line(query)]),
        ToolKind::Fetch { url } => i18n::tf("Opening {}", &[url.split("://").last().unwrap_or(url)]),
        ToolKind::Agent(a) if !a.description.is_empty() => line(&a.description),
        ToolKind::Workflow(w) if !w.name.is_empty() => w.name.clone(),
        ToolKind::Page { title, .. } if !title.is_empty() => line(title),
        ToolKind::Question(_) => i18n::t("Writing you a question").into(),
        _ => match call.name.rsplit("__").next().unwrap_or_default() {
            "bot_thread_start" => i18n::t("Starting a thread").into(),
            "bot_thread_send" => i18n::t("Writing to a thread").into(),
            "bot_thread_read" | "bot_thread_list" => i18n::t("Checking on its threads").into(),
            "bot_thread_stop" | "bot_thread_done" => i18n::t("Closing a thread").into(),
            "bot_send" | "group_ask" => i18n::t("Writing to a teammate").into(),
            "react" => i18n::t("Reacting to your message").into(),
            "bot_list" => i18n::t("Looking who can help").into(),
            "remember" => i18n::t("Writing to its memory").into(),
            name => i18n::tf("Using {}", &[&name.replace('_', " ")]),
        },
    }
}

#[cfg(test)]
mod tests {
    use super::{Act, Doing, FADE, LINGER, Looks, band};
    use agents::Item;
    use serde_json::json;
    use std::path::Path;
    use std::time::{Duration, Instant};

    fn at(ms: u64, from: Instant) -> Instant {
        from + Duration::from_millis(ms)
    }

    fn set(d: &mut Doing, text: Option<&str>, now: Instant) -> Option<Duration> {
        d.set(text.map(|t| (t.into(), Act::Working)), Looks::nth(0), now)
    }

    fn said(item: &Item, provider: &str) -> Option<String> {
        super::said(item, provider).map(|(text, _)| text)
    }

    fn text(d: &Doing) -> &str {
        d.line.as_ref().map_or("", |l| &l.text)
    }

    #[test]
    fn a_line_stands_long_enough_to_read_but_one_that_goes_on_grows_at_once() {
        let (mut d, t0) = (Doing::default(), Instant::now());
        assert_eq!(set(&mut d, Some("Read"), t0), None);
        assert_eq!((set(&mut d, Some("Read the queue"), at(100, t0)), text(&d)), (None, "Read the queue"));
        assert_eq!(set(&mut d, Some("Run the tests"), at(200, t0)), Some(Duration::from_millis(500)));
        assert_eq!(text(&d), "Read the queue");
        assert_eq!((set(&mut d, Some("Run the tests"), at(700, t0)), text(&d)), (None, "Run the tests"));
    }

    #[test]
    fn a_long_thought_whose_start_is_cut_goes_on_in_place() {
        let (mut d, t0) = (Doing::default(), Instant::now());
        set(&mut d, Some("The ack comes late. The queue calls the last chunk sent too early"), t0);
        let next = "The queue calls the last chunk sent too early, so it waits";
        assert_eq!((set(&mut d, Some(next), at(100, t0)), text(&d)), (None, next));
        let next = "…the last chunk sent too early, so it waits for a reply";
        assert_eq!((set(&mut d, Some(next), at(200, t0)), text(&d)), (None, next));
        assert!(d.line.as_ref().is_some_and(|l| l.since == t0));
        assert!(set(&mut d, Some("Run the tests"), at(300, t0)).is_some());
    }

    #[test]
    fn the_last_line_lingers_and_fades_unless_the_work_goes_on() {
        let (mut d, t0) = (Doing::default(), Instant::now());
        assert_eq!(set(&mut d, None, t0), None);
        set(&mut d, Some("Read"), t0);
        assert_eq!(set(&mut d, None, at(900, t0)), Some(LINGER + FADE));
        assert_eq!((set(&mut d, Some("Read"), at(1000, t0)), d.ended), (None, None));
        set(&mut d, None, at(2000, t0));
        assert_eq!((set(&mut d, None, at(2740, t0)), text(&d)), (None, ""));
    }

    #[test]
    fn a_band_of_light_crosses_the_whole_line_and_starts_again_unseen() {
        assert_eq!([band(0., 0.), band(1., 1.)], [0., 0.]);
        assert_eq!(band(0.5, 0.5), 1.);
    }

    #[test]
    fn what_pocketd_sends_of_an_agent_at_work_reads_as_words() {
        let golden = Path::new(env!("CARGO_MANIFEST_DIR")).join("../../../pocketd/internal/proto/testdata/golden/server/bots_doing.json");
        let sent: serde_json::Value = serde_json::from_str(&std::fs::read_to_string(golden).unwrap()).unwrap();
        let item: Item = serde_json::from_value(sent["item"].clone()).unwrap();
        for provider in ["claude", "codex"] {
            assert_eq!(said(&item, provider).as_deref(), Some("Read issue 1020"));
            let draft = json!({"kind": "thinking", "id": "7", "seq": 7, "ts": 9, "text": "Checking the ack"});
            assert_eq!(said(&serde_json::from_value(draft).unwrap(), provider).as_deref(), Some("Checking the ack"));
        }
        let shell = json!({"kind": "tool", "id": "9", "seq": 9, "ts": 9, "call": {"toolUseId": "t2", "name": "shell", "detail": {"kind": "shell", "command": "go test ./..."}, "status": "running"}});
        assert_eq!(said(&serde_json::from_value(shell).unwrap(), "codex").as_deref(), Some("go test ./..."));
    }

    #[test]
    fn what_an_agent_does_reads_as_words() {
        let tool = |name: &str, detail: serde_json::Value| -> Item {
            serde_json::from_value(json!({"id": "1", "kind": "tool", "call": {"toolUseId": "t", "name": name, "detail": detail, "status": "running"}})).unwrap()
        };
        let of = |item: Item| said(&item, "claude").unwrap_or_default();
        assert_eq!(of(tool("Bash", json!({"kind": "shell", "command": "gh issue view 1020", "description": "Read issue 1020"}))), "Read issue 1020");
        assert_eq!(of(tool("Bash", json!({"kind": "shell", "command": "\n  pnpm test\npnpm lint"}))), "pnpm test");
        assert_eq!(of(tool("Read", json!({"kind": "read", "path": "/src/upload/queue.ts"}))), "Reading queue.ts");
        assert_eq!(
            of(tool("mcp__zoes__bot_thread_start", json!({"kind": "other", "name": "mcp__zoes__bot_thread_start", "input": null}))),
            "Starting a thread"
        );
        assert_eq!(of(tool("mcp__linear__list_issues", json!({"kind": "other", "name": "mcp__linear__list_issues", "input": null}))), "Using list issues");
        assert_eq!(of(serde_json::from_value(json!({"id": "2", "kind": "thinking", "text": "The ack comes late"})).unwrap()), "The ack comes late");
    }

    #[test]
    fn its_mascot_acts_out_each_kind_of_work_and_thinks_over_what_came_of_it() {
        let of = |name: &str, detail: serde_json::Value, status: &str| {
            let call = json!({"toolUseId": "t", "name": name, "detail": detail, "status": status});
            super::said(&serde_json::from_value(json!({"id": "1", "kind": "tool", "call": call})).unwrap(), "claude").unwrap().1
        };
        let shell = || json!({"kind": "shell", "command": "pnpm test"});
        assert_eq!((of("Bash", shell(), "running"), of("Bash", shell(), "ok")), (Act::Running, Act::Thinking));
        assert_eq!(of("Read", json!({"kind": "read", "path": "a.rs"}), "running"), Act::Working);
        assert_eq!(of("Edit", json!({"kind": "edit", "path": "a.rs"}), "running"), Act::Editing);
        assert_eq!(of("Grep", json!({"kind": "search", "query": "ack"}), "running"), Act::Searching);
        assert_eq!(of("mcp__zoes__bot_thread_send", json!({"kind": "other", "input": null}), "running"), Act::Delegating);
        assert_eq!(super::said(&serde_json::from_value(json!({"id": "2", "kind": "thinking", "text": "Hm"})).unwrap(), "claude").unwrap().1, Act::Thinking);
    }
}
