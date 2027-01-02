//! Where the words of a dictation are in an input that its user may edit meanwhile, and the edits that keep them up to date.
use std::ops::Range;
use unicode_segmentation::UnicodeSegmentation;

#[derive(Clone, Debug, PartialEq)]
pub struct Shown {
    /// The input when it was last written or followed.
    value: String,
    /// The words in it, and what the user typed among them.
    at: Range<usize>,
    heard: String,
    /// What the words were written over, put back when there are none after all.
    under: String,
    /// Whether the user changed the words, so they no longer read as heard.
    touched: bool,
}

#[derive(Debug, PartialEq)]
pub struct Edit {
    pub range: Range<usize>,
    pub text: String,
    /// A selection equal to this moves to `end`.
    at_end: Range<usize>,
    end: usize,
}

impl Edit {
    /// `selection` after the edit: at the words' end if it stood there, else on the same text, or where that text was.
    pub fn carry(&self, selection: Range<usize>) -> Range<usize> {
        if selection == self.at_end {
            return self.end..self.end;
        }
        let moved = |i: usize| match i {
            _ if i == selection.start && !selection.is_empty() && self.range == (i..i) => i + self.text.len(),
            _ if i <= self.range.start => i,
            _ if i >= self.range.end => i - self.range.len() + self.text.len(),
            _ => self.range.start,
        };
        moved(selection.start)..moved(selection.end)
    }
}

impl Shown {
    /// Words still to come, which go over `selection` in `value`.
    pub fn new(value: &str, selection: Range<usize>) -> Self {
        Self { value: value.into(), under: value[selection.clone()].into(), at: selection, heard: String::new(), touched: false }
    }

    pub fn intact(&self) -> bool {
        !self.touched
    }

    /// Takes in a change the user made: several at once read as one that spans them. What is typed right after
    /// the words is among them while `listening`, as more words come after it; once all is said, it is the user's own.
    pub fn follow(&mut self, value: &str, listening: bool) {
        if value == self.value {
            return;
        }
        let words = self.at.clone();
        let (old, new) = changed(&self.value, value, words.end);
        let shifted = |i: usize| i - old.end + new.end;
        let typed_on = old.is_empty() && old.start == words.end;
        if old.end <= words.start && !typed_on {
            self.at = shifted(words.start)..shifted(words.end);
        } else if old.start < words.end || typed_on && listening {
            self.at = words.start.min(old.start)..if old.end <= words.end { shifted(words.end) } else { new.end };
            self.touched = true;
        }
        self.value = value.into();
    }

    /// The edit that shows `said`, all that is heard by now, leaving what the user changed as they left it. None when it
    /// changes nothing.
    pub fn hear(&mut self, said: &str) -> Option<Edit> {
        let (before, ours, after) = (&self.value[..self.at.start], &self.value[self.at.clone()], &self.value[self.at.end..]);
        let said = said.trim();
        let (text, heard) = match (self.touched, said.is_empty()) {
            (false, true) => (self.under.clone(), String::new()),
            (false, false) => (spaced(before, after, said), said.into()),
            (true, true) => return None,
            (true, false) => {
                let (text, heard) = merge(&self.heard, ours, said);
                let apart = text.ends_with(char::is_whitespace) || !after.starts_with(char::is_alphanumeric) || text == ours;
                let text = match text.as_str() {
                    "" => text,
                    _ if ours.is_empty() => spaced(before, after, &text),
                    _ if apart => text,
                    _ => text + " ",
                };
                (text, heard)
            }
        };
        self.heard = heard;
        self.write(text)
    }

    /// The edit that takes the words back out, leaving what the user typed among them.
    pub fn take_out(mut self) -> Option<Edit> {
        let (before, ours, after) = (&self.value[..self.at.start], &self.value[self.at.clone()], &self.value[self.at.end..]);
        let typed = if self.touched { typed(&self.heard, ours) } else { String::new() };
        let text = match (self.under.as_str(), typed.trim_end()) {
            (under, "") => under.to_string(),
            ("", typed) => spaced(before, after, typed),
            (under, typed) => format!("{under}{}", spaced(under, "", typed)),
        };
        self.write(text)
    }

    fn write(&mut self, text: String) -> Option<Edit> {
        let words = self.at.clone();
        let first = self.value[words.clone()] == self.under && !self.touched;
        let (old, new) = changed(&self.value[words.clone()], &text, words.len());
        self.at = words.start..words.start + text.len();
        let edit = Edit {
            range: words.start + old.start..words.start + old.end,
            text: text[new].into(),
            at_end: if first { words.clone() } else { words.end..words.end },
            end: self.at.end,
        };
        if edit.range.is_empty() && edit.text.is_empty() {
            return None;
        }
        self.value.replace_range(edit.range.clone(), &edit.text);
        Some(edit)
    }
}

/// `text` as typed between `before` and `after`, spaced from the words beside it.
fn spaced(before: &str, after: &str, text: &str) -> String {
    let text = if before.is_empty() { text.trim() } else { text.trim_matches(' ') };
    let lead = if before.ends_with(|c: char| !c.is_whitespace()) && !text.starts_with(char::is_whitespace) { " " } else { "" };
    let trail = if after.starts_with(char::is_alphanumeric) { " " } else { "" };
    format!("{lead}{text}{trail}")
}

/// The part of `old` that differs in `new`, and what stands there. Text put beside text like it could have gone in at
/// several places: this takes the one nearest `near`.
fn changed(old: &str, new: &str, near: usize) -> (Range<usize>, Range<usize>) {
    let mut start = alike(old.chars(), new.chars());
    let mut tail = alike(old[start..].chars().rev(), new[start..].chars().rev());
    while start > near && (start + tail == old.len() || start + tail == new.len()) {
        let Some(c) = old[..start].chars().next_back().filter(|c| old[..old.len() - tail].ends_with(*c) && new[..new.len() - tail].ends_with(*c)) else {
            break;
        };
        start -= c.len_utf8();
        tail += c.len_utf8();
    }
    (start..old.len() - tail, start..new.len() - tail)
}

fn alike(a: impl Iterator<Item = char>, b: impl Iterator<Item = char>) -> usize {
    a.zip(b).take_while(|(a, b)| a == b).map(|(a, _)| a.len_utf8()).sum()
}

/// A word or a mark, and the space before it.
#[derive(Clone, Copy)]
struct Token<'a> {
    lead: &'a str,
    text: &'a str,
}

impl Token<'_> {
    fn is_mark(&self) -> bool {
        !self.text.contains(char::is_alphanumeric)
    }
}

/// The words and marks of `text`, and the space at its end. Scripts that don't space their words give a token a character.
fn tokens(text: &str) -> (Vec<Token<'_>>, &str) {
    let (mut all, mut from) = (Vec::new(), 0);
    for (i, part) in text.split_word_bound_indices() {
        if !part.trim().is_empty() {
            all.push(Token { lead: &text[from..i], text: part });
            from = i + part.len();
        }
    }
    (all, &text[from..])
}

/// How many of `all` come before the marks that end it.
fn words_in(all: &[Token]) -> usize {
    all.iter().rposition(|t| !t.is_mark()).map_or(0, |i| i + 1)
}

/// Which of `to` each of `from` became, and where in `to` they end: with `more`, the rest of `to` is new.
fn align(from: &[Token], to: &[Token], more: bool) -> (Vec<Option<usize>>, usize) {
    const GAP: u32 = 2;
    let same = from.iter().zip(to).take_while(|(a, b)| a.text == b.text).count();
    let (rest, others) = (&from[same..], &to[same..]);
    // No allocation per pair: a long dictation compares millions while the user types.
    let plain = |all: &[Token]| all.iter().map(|t| (t.text.to_lowercase(), t.is_mark())).collect::<Vec<_>>();
    let (plain_rest, plain_others) = (plain(rest), plain(others));
    let swap = |i: usize, j: usize| {
        let ((a, mark), (b, other_mark)) = (&plain_rest[i], &plain_others[j]);
        if a == b {
            u32::from(rest[i].text != others[j].text)
        } else if mark == other_mark {
            GAP
        } else {
            3 * GAP
        }
    };
    let wide = others.len() + 1;
    let mut cost = vec![0; (rest.len() + 1) * wide];
    for i in 0..=rest.len() {
        for j in 0..wide {
            let gap = |from: usize| cost[from] + GAP;
            cost[i * wide + j] = match (i, j) {
                (0, 0) => 0,
                (0, _) => gap(j - 1),
                (_, 0) => gap((i - 1) * wide),
                _ => (cost[(i - 1) * wide + j - 1] + swap(i - 1, j - 1)).min(gap((i - 1) * wide + j)).min(gap(i * wide + j - 1)),
            };
        }
    }
    let last = rest.len() * wide;
    let heard_as_last = |j: usize| j > 0 && plain_rest.last() == Some(&plain_others[j - 1]);
    let best = (0..wide).min_by_key(|&j| (cost[last + j], !heard_as_last(j), j.abs_diff(rest.len())));
    let end = if more { best.unwrap_or(0) } else { others.len() };
    let mut became: Vec<Option<usize>> = (0..same).map(Some).chain(rest.iter().map(|_| None)).collect();
    let (mut i, mut j) = (rest.len(), end);
    while i > 0 {
        let here = cost[i * wide + j];
        if j > 0 && here == cost[(i - 1) * wide + j - 1] + swap(i - 1, j - 1) {
            (i, j) = (i - 1, j - 1);
            became[same + i] = Some(same + j);
        } else if here == cost[(i - 1) * wide + j] + GAP {
            i -= 1;
        } else {
            j -= 1;
        }
    }
    (became, same + end)
}

/// How many of `said` are `word` written apart, as "web site" is "website": one when they aren't.
fn split(word: Token, said: &[Token]) -> usize {
    let word = word.text.to_lowercase();
    let mut left = word.as_str();
    for (i, part) in said.iter().enumerate() {
        match left.strip_prefix(part.text.to_lowercase().as_str()) {
            Some("") => return i + 1,
            Some(rest) => left = rest,
            None => break,
        }
    }
    1
}

/// `ours`, which the user made of `heard`, with what `said` says differently or after it. Words the user changed or took
/// out stay that way, and the words after all those heard before go last.
///
/// Words that `said` dropped are often heard again, and would then come as new. So its last ones, up to the last the user
/// changed, stay in the text, and every changed one in what is returned to take for heard the next time. There it stands as
/// heard before the change: as heard now, it could match the user's and be taken for one they left alone.
fn merge(heard: &str, ours: &str, said: &str) -> (String, String) {
    let ((heard, _), (ours, tail), (mut said, _)) = (tokens(heard), tokens(ours), tokens(said));
    let (words, all) = (words_in(&heard), words_in(&said));
    let (kept, _) = align(&heard, &ours, false);
    let (now, end) = align(&heard[..words], &said[..all], true);
    // The words before it may stay, and `said` has no space there.
    if let Some(i) = now.iter().position(|n| *n == Some(0)) {
        said[0].lead = heard[i].lead;
    }
    let stands = |i: usize| kept[i].is_some_and(|k| ours[k].text == heard[i].text);
    let until = |i: usize, n: usize| split(heard[i], &said[n..now[i + 1..].iter().flatten().next().copied().unwrap_or(all)]) + n;
    let end = now.last().copied().flatten().map_or(end, |n| end.max(until(words - 1, n)));
    let more = if end < all { &said[end..] } else { &[] };
    let dropped = now.iter().rposition(Option::is_some).map_or(0, |i| i + 1);
    let held = dropped..(dropped..words).rfind(|&i| !stands(i)).map_or(dropped, |i| i + 1);

    let mut out = Merged::default();
    let (mut ours_at, mut said_at) = (0, 0);
    for i in 0..heard.len() {
        let became = now.get(i).copied().flatten();
        if let Some(k) = kept[i] {
            out.add(&ours[ours_at..k]);
            ours_at = k + 1;
            if !stands(i) || held.contains(&i) {
                out.add(&ours[k..=k]);
            } else if let Some(n) = became {
                if i == 0 || stands(i - 1) {
                    out.add(&said[said_at..n]);
                }
                out.push(if ours[k].lead == heard[i].lead { said[n].lead } else { ours[k].lead }, said[n].text);
                out.add(&said[n + 1..until(i, n)]);
            }
            // Most hearings end in a full stop that the next one moves, so closing marks go with the end, not the word.
            let ends = i == words || i + 1 == heard.len() && i < words && k + 1 == ours.len();
            if i == words && stands(i) && ours[k].lead != heard[i].lead {
                out.text.push_str(ours[k].lead);
            }
            if ends && stands(i) && more.is_empty() {
                out.add(&said[all..]);
            }
        }
        if let Some(n) = became {
            said_at = until(i, n);
        }
    }
    out.add(&ours[ours_at..]);
    out.text.push_str(tail);
    let marks = more.iter().take_while(|t| t.is_mark()).count();
    out.add(&more[if out.takes_mark() { 0 } else { marks }..]);
    let lead = ours.first().map_or("", |t| t.lead);

    let mut next = Merged::default();
    let (mut from, mut said_at) = (0, 0);
    for i in 0..dropped {
        if !stands(i) && (now[i].is_none() || kept[i].is_some()) {
            next.add(&said[from..now[i].unwrap_or(said_at)]);
            next.push(now[i].map_or(heard[i].lead, |n| said[n].lead), heard[i].text);
            from = now[i].map_or(said_at, |n| until(i, n));
        }
        said_at = now[i].map_or(said_at, |n| until(i, n));
    }
    next.add(&said[from..all]);
    next.add(&heard[held]);
    next.add(&said[all..]);
    (format!("{lead}{}", out.text), next.text)
}

/// What the user typed in `ours`: the words that aren't `heard` ones, or what they left of those.
fn typed(heard: &str, ours: &str) -> String {
    let ((heard, _), (ours, _)) = (tokens(heard), tokens(ours));
    let (kept, _) = align(&heard, &ours, false);
    let mut out = Merged::default();
    for (k, token) in ours.iter().enumerate() {
        if !kept.iter().zip(&heard).any(|(of, h)| *of == Some(k) && h.text.contains(token.text)) {
            if out.text.is_empty() && token.lead.contains('\n') {
                out.text.push_str(token.lead);
            }
            out.push(token.lead, token.text);
        }
    }
    out.text
}

#[derive(Default)]
struct Merged {
    text: String,
}

impl Merged {
    fn push(&mut self, lead: &str, text: &str) {
        if !self.text.is_empty() && !self.text.ends_with(char::is_whitespace) {
            self.text.push_str(lead);
        }
        self.text.push_str(text);
    }

    fn add(&mut self, tokens: &[Token]) {
        tokens.iter().for_each(|t| self.push(t.lead, t.text));
    }

    fn takes_mark(&self) -> bool {
        self.text.ends_with(char::is_alphanumeric)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    // What tinyasr heard, hearing by hearing, of the same sort of request in three languages.
    const ENGLISH: [&str; 13] = [
        "Please fix the link.",
        "Please fix the login.",
        "Please fix the login bugger.",
        "Please fix the login bug in the set.",
        "Please fix the login bug in the settings.",
        "Please fix the login bug in the settings page.",
        "Please fix the login bug in the settings page, then add a tech.",
        "Please fix the login bug in the settings page, then add a test for the",
        "Please fix the login bug in the settings page, then add a test for the empty.",
        "Please fix the login bug in the settings page, then add a test for the empty pack.",
        "Please fix the login bug in the settings page, then add a test for the empty password.",
        "Please fix the login bug in the settings page, then add a test for the empty password, and run.",
        "Please fix the login bug in the settings page, then add a test for the empty password, and run the whole suite again before you open the pull request.",
    ];
    const VIETNAMESE: [&str; 17] = [
        "Xin chào.",
        "Xin chào hãy xem.",
        "Xin chào hãy sửa giúp.",
        "Xin chào, hãy sửa giúp mình.",
        "Xin chào, hãy sửa giúp mình lỗi.",
        "Xin chào, hãy sửa giúp mình lỗi đăng.",
        "Xin chào, hãy sửa giúp mình lỗi đăng nhập.",
        "Xin chào, hãy sửa giúp mình lỗi đăng nhập ở trên.",
        "Xin chào, hãy sửa giúp mình lỗi đăng nhập ở trang cao.",
        "Xin chào, hãy sửa giúp mình lỗi đăng nhập ở trang cài đặt.",
        "Xin chào, hãy sửa giúp mình lỗi đăng nhập ở trang cài đặt sau đây.",
        "Xin chào, hãy sửa giúp mình lỗi đăng nhập ở trang cài đặt sau đó viết.",
        "Xin chào, hãy sửa giúp mình lỗi đăng nhập ở trang cài đặt sau đó viết thêm một bài kiểm tra cho mình.",
        "Xin chào, hãy sửa giúp mình lỗi đăng nhập ở trang cài đặt sau đó viết thêm một bài kiểm tra cho mật khẩu.",
        "Xin chào, hãy sửa giúp mình lỗi đăng nhập ở trang cài đặt, sau đó viết thêm một bài kiểm tra cho mật khẩu chống.",
        "Xin chào, hãy sửa giúp mình lỗi đăng nhập ở trang cài đặt, sau đó viết thêm một bài kiểm tra cho mật khẩu chống rồi.",
        "Xin chào, hãy sửa giúp mình lỗi đăng nhập ở trang cài đặt, sau đó viết thêm một bài kiểm tra cho mật khẩu chống rồi chạy.",
    ];
    const CHINESE: [&str; 18] = [
        "請報告一下。",
        "請幫我休息一下。",
        "請幫我修復一下。",
        "請幫我修復登記。",
        "請幫我修復登錄頁面。",
        "請幫我修復登入頁面的標準。",
        "請幫我修復登入頁面的錯誤。",
        "請幫我修復登入頁面的錯誤，然後。",
        "請幫我修復登入頁面的錯誤，然後加上。",
        "請幫我修復登入頁面的錯誤，然後加上一個。",
        "請幫我修復登入頁面的錯誤，然後加上一個測試。",
        "請幫我修復登入頁面的錯誤，然後加上一個測試，最後。",
        "請幫我修復登入頁面的錯誤，然後加上一個測試，最後再。",
        "請幫我修復登入頁面的錯誤，然後加上一個測試，最後再執行。",
        "請幫我修復登入頁面的錯誤，然後加上一個測試，最後再執行全。",
        "請幫我修復登入頁面的錯誤，然後加上一個測試，最後再執行全部的。",
        "請幫我修復登入頁面的錯誤，然後加上一個測試，最後再執行全部的測試。",
        "請幫我修復登入頁面的錯誤，然後加上一個測試，最後再執行全部的測試。",
    ];

    struct Input {
        value: String,
        selection: Range<usize>,
        shown: Option<Shown>,
    }

    impl Input {
        fn new(value: &str, selection: Range<usize>) -> Self {
            Self { value: value.into(), selection, shown: None }
        }

        fn hear(&mut self, said: &str) -> &mut Self {
            let mut shown = self.shown.take().unwrap_or_else(|| Shown::new(&self.value, self.selection.clone()));
            shown.follow(&self.value, true);
            let edit = shown.hear(said);
            self.apply(edit);
            assert_eq!(shown.value, self.value);
            self.shown = Some(shown);
            self
        }

        fn hear_after_stop(&mut self, said: &str) -> &mut Self {
            let mut shown = self.shown.take().expect("words");
            shown.follow(&self.value, false);
            let edit = shown.hear(said);
            self.apply(edit);
            self
        }

        fn cancel(&mut self) -> &mut Self {
            let mut shown = self.shown.take().expect("words");
            shown.follow(&self.value, true);
            self.apply(shown.take_out());
            self
        }

        fn apply(&mut self, edit: Option<Edit>) {
            if let Some(edit) = edit {
                self.value.replace_range(edit.range.clone(), &edit.text);
                self.selection = edit.carry(self.selection.clone());
            }
        }

        fn type_in(&mut self, text: &str) -> &mut Self {
            self.value.replace_range(self.selection.clone(), text);
            self.selection = self.selection.start + text.len()..self.selection.start + text.len();
            self
        }

        fn backspace(&mut self) -> &mut Self {
            let last = self.value[..self.selection.start].chars().next_back().map_or(0, char::len_utf8);
            self.selection.start -= last;
            self.type_in("")
        }

        fn select(&mut self, text: &str) -> &mut Self {
            let at = self.value.find(text).expect("the text");
            self.selection = at..at + text.len();
            self
        }

        fn cursor(&mut self, at: usize) -> &mut Self {
            self.selection = at..at;
            self
        }
    }

    fn dictating(said: &str) -> Input {
        let mut input = Input::new("", 0..0);
        input.hear(said);
        input
    }

    /// How many words and marks stand in one of the two and not the other.
    fn apart(a: &str, b: &str) -> usize {
        let ((a, _), (b, _)) = (tokens(a), tokens(b));
        let (became, _) = align(&a, &b, false);
        let same = became.iter().enumerate().filter(|(i, j)| j.is_some_and(|j| a[*i].text == b[j].text)).count();
        a.len().max(b.len()) - same
    }

    /// Dictates each recorded request, making `edit` after every one of its hearings in turn, and gives `check` what came of it.
    fn edited_at_every_hearing(edit: impl Fn(&mut Input), check: impl Fn(&str, &str, &str)) {
        for hearings in [&ENGLISH[..], &VIETNAMESE, &CHINESE] {
            let last = hearings[hearings.len() - 1];
            for at in 0..hearings.len() {
                let mut input = Input::new("", 0..0);
                for (i, said) in hearings.iter().enumerate() {
                    input.hear(said);
                    if i == at {
                        edit(&mut input);
                    }
                }
                check(&input.value, hearings[at], last);
            }
        }
    }

    #[test]
    fn a_dictation_left_alone_reads_as_it_was_last_heard() {
        edited_at_every_hearing(|_| (), |value, _, last| assert_eq!(value, last));
    }

    #[test]
    fn a_letter_taken_off_the_words_never_brings_them_all_again() {
        edited_at_every_hearing(|input| _ = input.backspace().backspace(), |value, at, last| assert!(apart(value, last) <= 2, "after {at:?}: {value:?}"));
    }

    #[test]
    fn words_deleted_while_listening_stay_deleted_and_only_later_ones_come() {
        edited_at_every_hearing(
            |input| {
                input.selection = 0..input.value.len();
                input.type_in("");
            },
            |value, at, last| {
                assert!(last.ends_with(value), "after {at:?}: {value:?}");
                let (gone, left) = (tokens(at).0.len(), tokens(value).0.len());
                assert!((gone + left).abs_diff(tokens(last).0.len()) <= 2, "after {at:?}: {value:?}");
            },
        );
    }

    #[test]
    fn what_is_typed_before_among_or_after_the_words_is_kept_once_with_every_word_said() {
        let middle = |input: &Input| tokens(&input.value).0.iter().take(2).map(|t| t.lead.len() + t.text.len()).sum::<usize>();
        type Place = fn(&Input) -> usize;
        let places: [(&str, Place); 3] = [("before", |_| 0), ("among", middle), ("after", |input| input.value.len())];
        for (place, at) in places {
            edited_at_every_hearing(
                |input| _ = input.cursor(at(input)).type_in(" QQ "),
                |value, heard, last| {
                    assert_eq!(value.matches("QQ").count(), 1, "{place} {heard:?}: {value:?}");
                    assert!(apart(&value.replace("QQ", ""), last) <= 2, "{place} {heard:?}: {value:?}");
                },
            );
        }
    }

    #[test]
    fn words_said_after_something_typed_go_after_it() {
        let mut input = dictating("Fix the bug.");
        input.type_in(" in parser.rs").hear("Fix the bug and add a test.");
        assert_eq!(input.value, "Fix the bug in parser.rs and add a test.");
        assert_eq!(input.selection, 40..40, "the cursor goes on with the words");
    }

    #[test]
    fn a_word_heard_as_two_stays_before_what_was_typed_after_it() {
        let mut input = dictating("Open the website");
        input.type_in(" in Firefox").hear("Open the web site and log in");
        assert_eq!(input.value, "Open the web site in Firefox and log in");
        let mut input = dictating("Open the website today");
        input.cursor(16).type_in(" in Firefox").hear("Open the web site today");
        assert_eq!(input.value, "Open the web site in Firefox today");
        let mut input = dictating("Open the website");
        input.select("website").type_in("page").hear("Open the web site").hear("Open the web site now");
        assert_eq!(input.value, "Open the page now");
        let mut input = dictating("Open the website");
        input.select("website").type_in("page").hear("Open the web site").hear("Open the website now");
        assert_eq!(input.value, "Open the page now");
    }

    #[test]
    fn a_new_paragraph_starts_where_it_was_typed() {
        let mut input = dictating("Fix the bug.");
        input.type_in("\n\n").hear("Fix the bug. Add a test.");
        assert_eq!(input.value, "Fix the bug\n\nAdd a test.");
        let mut input = dictating("Fix the bug.");
        input.cursor(11).type_in("\n").hear("Fix the bug.");
        assert_eq!(input.value, "Fix the bug\n.");
        assert_eq!(input.hear("Fix the bug. Add a test.").value, "Fix the bug\nAdd a test.");
        let mut input = dictating("Fix it.");
        input.select(".").type_in("\n!");
        assert_eq!(input.hear("Fix it.").hear("Fix it.").value, "Fix it\n!");
    }

    #[test]
    fn a_word_the_user_corrected_stays_corrected_while_the_others_are_still_revised() {
        let mut input = dictating("fix the log in bug on the sight.");
        input.select("log in").type_in("login").hear("Fix the log in bug on the site today.");
        assert_eq!(input.value, "Fix the login bug on the site today.");
    }

    #[test]
    fn a_corrected_word_that_is_unheard_and_heard_again_does_not_come_back() {
        let mut input = dictating("fix the log");
        input.select("log").type_in("login page").hear("fix the").hear("fix the log today");
        assert_eq!(input.value, "fix the login page today");
        let mut input = dictating("for the empty pack.");
        input.select("empty pack").type_in("blank secret field").hear("for the empty.").hear("for the empty password.");
        assert_eq!(input.value, "for the blank secret field.");
        let mut input = dictating("請幫我修復");
        input.select("修復").type_in("检查").hear("請幫我修").hear("請幫我修復登入");
        assert_eq!(input.value, "請幫我检查登入");
        let mut input = dictating("fix the bug now");
        input.select(" now").type_in("").hear("fix the bug").hear("fix the bug now please");
        assert_eq!(input.value, "fix the bug please");
    }

    #[test]
    fn a_word_corrected_or_taken_out_stays_so_however_much_a_hearing_drops_and_the_next_brings_back() {
        let words = ["fix", "the", "bug", "in", "a", "parser", "today"];
        let shorter = |n: usize| words[..n].join(" ");
        let without = |n: usize| [&words[..n], &words[n + 1..]].concat().join(" ");
        for (changed, heard) in (0..words.len()).flat_map(|i| (1..words.len()).map(shorter).chain([without(i)]).map(move |h| (i, h))) {
            for to in [Some("QQ"), None] {
                let mut left = words.to_vec();
                left.splice(changed..=changed, to);
                let mut input = dictating(&words.join(" "));
                input.selection = 0..input.value.len();
                input.type_in(&left.join(" ")).hear(&heard).hear(&words.join(" "));
                assert_eq!(input.value, left.join(" "), "{:?} to {to:?}, {heard:?} heard", words[changed]);
            }
        }
    }

    #[test]
    fn a_corrected_word_stays_the_users_when_it_is_heard_as_they_wrote_it_and_then_otherwise() {
        let mut input = dictating("fix the bug");
        input.select("bug").type_in("issue").hear("fix the issue").hear("fix the issues today");
        assert_eq!(input.value, "fix the issue today");
    }

    #[test]
    fn a_hearing_leaves_the_cursor_and_a_selection_where_the_user_put_them() {
        let mut input = dictating("fix the bug");
        input.cursor(3).hear("fix the bug in the parser");
        assert_eq!(input.selection, 3..3);
        input.select("parser").hear("fix the bug in the parser and add");
        assert_eq!(&input.value[input.selection.clone()], "parser");
        input.hear("fix the bug in the new parser and add");
        assert_eq!(&input.value[input.selection.clone()], "parser");
    }

    #[test]
    fn typing_after_the_dictation_was_stopped_stays_after_the_words_still_written() {
        let mut input = dictating("fix the");
        input.type_in(" and thanks").hear_after_stop("Fix the build.");
        assert_eq!(input.value, "Fix the build. and thanks");
        assert_eq!(input.selection, 25..25);
    }

    #[test]
    fn words_that_first_come_after_the_stop_go_before_what_is_typed_since() {
        let mut input = Input::new("please", 6..6);
        input.shown = Some(Shown::new(&input.value, 6..6));
        input.type_in(" thanks").hear_after_stop("fix");
        assert_eq!(input.value, "please fix thanks");
    }

    #[test]
    fn cancelling_takes_the_words_out_and_leaves_what_was_typed() {
        assert_eq!(dictating("fix the bug").cancel().value, "");
        assert_eq!(dictating("fix the bug").type_in(" in parser.rs").hear("fix the bug and then").cancel().value, "in parser.rs");
        assert_eq!(dictating("fix the bug").backspace().cancel().value, "");
        assert_eq!(dictating("fix the tech").backspace().hear("fix the test").cancel().value, "");
        assert_eq!(dictating("fix the bug").select("bug").type_in("login issue").hear("fix the bug now").cancel().value, "login issue");
        assert_eq!(Input::new("Intro", 5..5).hear("fix it").type_in("\nnext").cancel().value, "Intro\nnext");
        let mut input = Input::new("please now", 6..6);
        assert_eq!(input.hear("fix it").value, "please fix it now");
        assert_eq!(input.cancel().value, "please now");
    }

    #[test]
    fn words_said_over_a_selection_give_it_back_when_nothing_is_kept() {
        let mut input = Input::new("keep this", 5..9);
        assert_eq!(input.hear("that").value, "keep that");
        assert_eq!(input.selection, 9..9);
        assert_eq!(input.hear("that one").value, "keep that one");
        assert_eq!(input.cancel().value, "keep this");
    }

    #[test]
    fn a_hearing_that_changes_nothing_is_no_edit() {
        let mut shown = Shown::new("please", 6..6);
        assert_eq!(shown.hear(""), None);
        assert!(shown.hear("fix").is_some());
        assert_eq!(shown.hear("fix"), None);
    }

    #[test]
    fn words_go_in_at_the_cursor_and_each_newer_hearing_replaces_them() {
        let mut input = Input::new("please", 6..6);
        assert_eq!(input.hear("fix").value, "please fix");
        assert_eq!(input.cursor(0).hear("fix the build").value, "please fix the build");
        assert_eq!(input.hear("Fix the build.").value, "please Fix the build.");
    }

    #[test]
    fn edits_around_the_words_move_them() {
        let mut input = Input::new("a b", 1..1);
        assert_eq!(input.hear("said").value, "a said b");
        assert_eq!(input.cursor(0).type_in("xx ").hear("said more").value, "xx a said more b");
        let end = input.value.len();
        assert_eq!(input.cursor(end).type_in("!").hear("said more now").value, "xx a said more now b!");
        assert!(input.shown.as_ref().is_some_and(Shown::intact));
    }

    #[test]
    fn once_all_is_said_typing_after_the_words_leaves_them_intact_and_changing_them_does_not() {
        let mut shown = Shown::new("", 0..0);
        shown.hear("fix it");
        shown.follow("fix it now", false);
        assert!(shown.intact());
        assert_eq!(shown.hear("sửa đi").map(|e| (e.range, e.text)), Some((0..6, "sửa đi".into())));
        shown.follow("sửa now", false);
        assert!(!shown.intact());
    }

    #[test]
    fn the_same_words_elsewhere_are_not_taken_for_the_ones_said() {
        let mut input = Input::new("Please fix it;", 14..14);
        assert_eq!(input.hear("fix it").value, "Please fix it; fix it");
        input.backspace().backspace();
        assert_eq!(input.hear("fix it now").value, "Please fix it; fix now");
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
}
