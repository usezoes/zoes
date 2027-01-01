//! The files a bot's message names. One that is there reads as its whole path and opens; one that isn't is only text.

use super::Desktop;
use crate::chat::markdown::{Target, at_line, path_in, target};
use crate::fs::fs_for;
use agents::bot_chat::Message;
use gpui_kit::base::text::markdown_ast::Node;
use gpui_kit::*;
use markdown::{ParseOptions, to_mdast};
use percent_encoding::{AsciiSet, NON_ALPHANUMERIC, utf8_percent_encode};
use std::collections::HashMap;
use std::ops::Range;
use std::path::Path;
use std::time::{Duration, Instant};

/// How long what was found on disk holds for a message on screen.
const FRESH: Duration = Duration::from_secs(30);
/// How long a message that is still being written has to stand still before its files are looked for.
const STILL: Duration = Duration::from_millis(300);
const PLAIN: &AsciiSet = &NON_ALPHANUMERIC.remove(b'/').remove(b'-').remove(b'_').remove(b'.').remove(b'~');

/// A file as a message names it.
#[derive(Debug, PartialEq)]
struct Named {
    span: Range<usize>,
    path: String,
    /// The Markdown a link had for its text, unless that only repeats the path's end.
    words: Option<Range<usize>>,
    kind: Kind,
}

#[derive(Clone, Copy, Debug, PartialEq)]
enum Kind {
    Code,
    Link,
    Bare,
}

fn span(node: &Node) -> Option<Range<usize>> {
    node.position().map(|p| p.start.offset..p.end.offset)
}

fn rooted(path: &str) -> bool {
    path.starts_with('/') || path.starts_with("~/")
}

/// Whether a link's address is a place on disk, rather than one on the web, in the page or for another app.
fn on_disk(url: &str) -> bool {
    let path = at_line(url.trim_start_matches("file://")).0;
    let scheme = path.split_once(':').is_some_and(|(s, _)| s.len() > 1 && s.bytes().all(|b| b.is_ascii_alphabetic()));
    !path.is_empty() && !scheme
}

/// Finds what `node`, of the message `text`, names as a file, in the order written.
fn named(node: &Node, text: &str, found: &mut Vec<Named>) {
    match node {
        Node::InlineCode(code) if rooted(&code.value) || path_in(at_line(&code.value).0) == Some(false) => {
            found.extend(span(node).map(|span| Named { span, path: code.value.clone(), words: None, kind: Kind::Code }));
        }
        Node::Link(link) => {
            let Some(span) = span(node).filter(|_| on_disk(&link.url)) else { return };
            let said: String = link.children.iter().map(|c| c.to_string()).collect();
            let words = link.children.first().and_then(self::span).zip(link.children.last().and_then(self::span)).map(|(a, b)| a.start..b.end);
            let words = words.filter(|_| !link.url.ends_with(said.trim()));
            found.push(Named { span, path: link.url.clone(), words, kind: Kind::Link });
        }
        Node::Text(_) => {
            let Some(span) = span(node) else { return };
            let words = text[span.clone()].split(char::is_whitespace);
            found.extend(words.filter_map(|word| {
                let path = word
                    .trim_start_matches(['(', '[', '"', '\'', '“', '‘'])
                    .trim_end_matches(['.', ',', ';', ':', '!', '?', ')', ']', '"', '\'', '”', '’', '…']);
                let at = path.as_ptr() as usize - text.as_ptr() as usize;
                (rooted(path) && path.len() > 2).then(|| Named { span: at..at + path.len(), path: path.to_string(), words: None, kind: Kind::Bare })
            }));
        }
        _ => node.children().into_iter().flatten().for_each(|child| named(child, text, found)),
    }
}

/// `text` with each file it names that `is_file` finds linked and written by its whole path, and every other one plain.
/// `None` when that leaves it as it was.
fn linked(text: &str, cwd: &str, home: &str, mut is_file: impl FnMut(&str) -> bool) -> Option<String> {
    let mut found = Vec::new();
    named(&to_mdast(text, &ParseOptions::gfm()).ok()?, text, &mut found);
    let (mut out, mut at) = (String::new(), 0);
    for file in found {
        let Target::File(key) = target(&file.path, cwd, home) else { continue };
        let whole = hosts::split(&key).1;
        let there = (whole.starts_with('/') || hosts::on_windows(whole)) && !whole.contains(['`', '|', '\n']) && is_file(&key);
        let line = at_line(&file.path).1;
        let path = match there {
            true => format!("[`{whole}{line}`](<{}{line}>)", utf8_percent_encode(whole, PLAIN)),
            false if file.kind == Kind::Link && !file.path.contains('`') => format!("`{}`", file.path),
            false => continue,
        };
        out.push_str(&text[at..file.span.start]);
        if let Some(words) = file.words {
            out.push_str(&text[words]);
            out.push(' ');
        }
        out.push_str(&path);
        at = file.span.end;
    }
    (at > 0).then(|| out + &text[at..])
}

/// What was found for a message that read `said`.
struct Looked {
    said: String,
    at: Instant,
    linked: Option<SharedString>,
}

/// Each message's text with its files linked, by the message's id.
#[derive(Default)]
pub(super) struct Files(HashMap<String, Looked>);

impl Files {
    pub(super) fn retain(&mut self, keep: impl Fn(&str) -> bool) {
        self.0.retain(|id, _| keep(id));
    }

    fn known(&self, id: &str, said: &str) -> Option<&Looked> {
        self.0.get(id).filter(|l| l.said == said)
    }

    /// How long from now to look for the files of the message `id`, which reads `said`; `None` while that isn't due. It then
    /// counts as looked for.
    fn due(&mut self, id: &str, said: &str, now: Instant) -> Option<Duration> {
        let linked = match self.known(id, said) {
            Some(l) if now.duration_since(l.at) < FRESH => return None,
            l => l.and_then(|l| l.linked.clone()),
        };
        let was = self.0.insert(id.into(), Looked { said: said.into(), at: now, linked });
        Some(if was.is_some_and(|w| w.said != said) { STILL } else { Duration::ZERO })
    }

    /// Takes in what was `found` for the message as it read then, and says whether that shows.
    fn found(&mut self, id: &str, said: &str, found: Option<SharedString>) -> bool {
        let Some(l) = self.0.get_mut(id).filter(|l| l.said == said && l.linked != found) else { return false };
        l.linked = found;
        true
    }

    /// `m`'s text with its files linked; `None` where it names none, or until they were looked for. `m` is of `chat`, whose
    /// files these are, and names them from `cwd`.
    pub(super) fn linked(&mut self, chat: &str, m: &Message, cwd: String, home: String, cx: &mut Context<Desktop>) -> Option<SharedString> {
        if !m.text.contains(['/', '`']) && !m.text.contains("](") {
            return None;
        }
        let due = self.due(&m.id, &m.text, Instant::now());
        let text = self.known(&m.id, &m.text).and_then(|l| l.linked.clone());
        let Some(wait) = due else { return text };
        let (chat, id, said) = (chat.to_string(), m.id.clone(), m.text.clone());
        cx.spawn(async move |this, cx| {
            if !wait.is_zero() {
                cx.background_executor().timer(wait).await;
                let same = this.update(cx, |this, _| this.bots.talks.get(&chat).is_some_and(|t| t.files.known(&id, &said).is_some()));
                if !same.unwrap_or_default() {
                    return;
                }
            }
            let of = said.clone();
            let found = cx.background_spawn(async move {
                let mut asked = HashMap::<String, bool>::new();
                let is_file = |key: &str| *asked.entry(key.to_string()).or_insert_with(|| fs_for(key).is_file(Path::new(key)));
                linked(&of, &cwd, &home, is_file).map(SharedString::from)
            });
            let found = found.await;
            this.update(cx, |this, cx| {
                if this.bots.talks.get_mut(&chat).is_some_and(|t| t.files.found(&id, &said, found)) {
                    cx.notify();
                }
            })
            .ok();
        })
        .detach();
        text
    }
}

#[cfg(test)]
mod tests {
    use super::{FRESH, Files, STILL, linked};
    use std::time::{Duration, Instant};

    fn read(text: &str) -> String {
        let there = ["/r/a.rs", "/r/src/a.rs", "/r/My notes.md", "/home/me/b.md", "/r/a_b(1).md"];
        linked(text, "/r", "/home/me", |p| there.contains(&p)).unwrap_or_else(|| text.to_string())
    }

    #[test]
    fn a_file_that_is_there_reads_as_its_whole_path_and_is_a_link() {
        assert_eq!(read("See `/r/src/a.rs`."), "See [`/r/src/a.rs`](</r/src/a.rs>).");
        assert_eq!(read("See `src/a.rs:12`."), "See [`/r/src/a.rs:12`](</r/src/a.rs:12>).");
        assert_eq!(read("`My-a.rs:4`, `a.rs:4`"), "`My-a.rs:4`, [`/r/a.rs:4`](</r/a.rs:4>)");
        assert_eq!(read("- **`~/b.md`**"), "- **[`/home/me/b.md`](</home/me/b.md>)**");
        assert_eq!(read("`/r/My notes.md`"), "[`/r/My notes.md`](</r/My%20notes.md>)");
        assert_eq!(read("(/r/src/a.rs), then /r/src/a.rs."), "([`/r/src/a.rs`](</r/src/a.rs>)), then [`/r/src/a.rs`](</r/src/a.rs>).");
        assert_eq!(read("`/r/a_b(1).md`"), "[`/r/a_b(1).md`](</r/a_b%281%29.md>)");
    }

    #[test]
    fn a_path_with_nothing_there_is_no_link() {
        for text in ["`/r/gone.rs`", "`src/gone.rs`", "`src/`", "Either/or, and /r/gone.rs", "`application/json`"] {
            assert_eq!(read(text), text);
        }
        assert_eq!(read("Read [gone.rs](/r/gone.rs)"), "Read `/r/gone.rs`");
    }

    #[test]
    fn a_link_shows_the_path_it_goes_to_after_any_words_of_its_own() {
        assert_eq!(read("[a.rs](/r/src/a.rs)"), "[`/r/src/a.rs`](</r/src/a.rs>)");
        assert_eq!(read("[the *notes*](</r/My notes.md>)"), "the *notes* [`/r/My notes.md`](</r/My%20notes.md>)");
        assert_eq!(read("[the plan](/r/gone.md)"), "the plan `/r/gone.md`");
    }

    #[test]
    fn code_blocks_and_links_to_elsewhere_stay_as_they_are() {
        let text = "```sh\ncat /r/src/a.rs\n```\n\n[docs](https://zoes.dev/r/src/a.rs), [top](#top), [me](mailto:a@b.co), [`src/a.rs`](https://x.dev)";
        assert_eq!(read(text), text);
    }

    #[test]
    fn a_file_on_a_host_shows_its_path_there() {
        let text = linked("`src/a.rs`", "//devbox/r", "/home/dev", |p| p == "//devbox/r/src/a.rs");
        assert_eq!(text.as_deref(), Some("[`/r/src/a.rs`](</r/src/a.rs>)"));
    }

    #[test]
    fn a_message_that_grew_is_not_shown_as_it_read_before() {
        let (mut f, t) = (Files::default(), Instant::now());
        let shown = |f: &Files, said: &str| f.known("m", said).and_then(|l| l.linked.clone());
        assert_eq!(f.due("m", "`/r/a", t), Some(Duration::ZERO));
        assert_eq!(f.due("m", "`/r/a.rs` is", t), Some(STILL));
        assert!(!f.found("m", "`/r/a", Some("old".into())), "what an earlier text was found to name is dropped");
        assert!(f.found("m", "`/r/a.rs` is", Some("linked".into())));
        assert_eq!(f.due("m", "`/r/a.rs` is", t + FRESH / 2), None);
        assert_eq!(shown(&f, "`/r/a.rs` is"), Some("linked".into()));
        assert_eq!(shown(&f, "`/r/a.rs` is done"), None);
        assert_eq!(f.due("m", "`/r/a.rs` is", t + FRESH), Some(Duration::ZERO));
        assert_eq!(shown(&f, "`/r/a.rs` is"), Some("linked".into()), "it stays while it is looked for again");
    }

    #[test]
    fn a_path_written_from_nowhere_known_is_not_looked_for() {
        assert_eq!(linked("`src/a.rs`", "", "/home/me", |_| true), None);
    }
}
