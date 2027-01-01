//! How much of a chat stays in memory: pocketd has all of it, and sends what is scrolled back to again.

use super::{Desktop, Talk};
use crate::desktop::chrome::Screen;
use agents::bot_chat::{Chat, Message, Row};
use gpui_kit::*;
use std::collections::HashSet;
use std::ops::Range;
use std::time::Duration;

/// How many messages are kept parsed before those further than `REACH` rows from the ones on screen are let go, and how
/// many more come before the next time.
pub(super) const PARSED: usize = 400;
const MORE: usize = 250;
const REACH: usize = 100;
/// How many messages are held of a chat before all but its last `HELD` are let go.
const MOST: usize = 400;
const HELD: usize = 200;
/// How long a chat isn't looked at before the place it was left at is given up.
const LEFT: Duration = Duration::from_secs(30 * 60);

/// The messages within `REACH` of the row `top`.
fn near(rows: &[Row], top: usize) -> Range<usize> {
    let end = (top + REACH).min(rows.len());
    let span = |row: &Row| match *row {
        Row::Time { ix, .. } | Row::Said { ix, .. } | Row::Answered(ix) => (ix, ix),
        Row::Answers { first, last, .. } => (first, last),
    };
    match &rows[top.saturating_sub(REACH).min(end)..end] {
        [] => 0..0,
        [first, .., last] => span(first).0..span(last).1 + 1,
        [only] => span(only).0..span(only).1 + 1,
    }
}

/// Where the user is in a chat, which says what it can do without.
#[derive(Debug, PartialEq)]
enum Stands<'a> {
    /// Further up than its end, or on its way there.
    Reading,
    /// At the end of these rows, on screen.
    AtEnd(&'a [Row]),
    Away,
}

/// The first message to keep of the `held` of a chat, if it holds too many. One on screen keeps enough rows that it
/// doesn't ask for those before at once, as where many messages are drawn as one row.
fn keeps_from(held: usize, stands: Stands) -> Option<usize> {
    let last = held.checked_sub(HELD).filter(|_| held > MOST)?;
    let at = match stands {
        Stands::Reading => return None,
        Stands::AtEnd(rows) => last.min(near(rows, rows.len()).start),
        Stands::Away => last,
    };
    (at > 0).then_some(at)
}

impl Talk {
    /// Lets go of what was worked out for messages far from those on screen, once that is a lot. They are parsed again when
    /// they are scrolled back to.
    pub(super) fn forget_far(&mut self, messages: &[Message]) {
        if self.docs.len() <= self.parsed_cap {
            return;
        }
        let near = near(&self.rows, self.list.logical_scroll_top().item_ix);
        let near: HashSet<&str> = messages.get(near).unwrap_or_default().iter().map(|m| m.id.as_str()).collect();
        self.keep_parsed(|id| near.contains(id));
        self.parsed_cap = PARSED.max(self.docs.len() + MORE);
    }

    fn keep_parsed(&mut self, keep: impl Fn(&str) -> bool) {
        self.docs.retain(&keep);
        self.diagrams.retain(|id, _| keep(id));
        self.colours.retain(|id, _| keep(id));
        self.files.retain(&keep);
    }

    fn is_left(&self) -> bool {
        self.seen.elapsed() > LEFT
    }

    /// Where the user is in it, when its messages are at `revision` and it is `shown`; `opened` is whether something
    /// further up is open beside it.
    fn stands(&self, revision: u64, shown: bool, opened: bool) -> Stands<'_> {
        let up = opened || self.wanted.is_some() || !(self.list.is_following_tail() || self.glide.is_some());
        // What just came is laid out first, as it glides in only when nothing else changed.
        let moves = self.glide.is_some() || self.laid.is_none_or(|(laid, _)| laid != revision);
        match shown {
            true if up || moves => Stands::Reading,
            true => Stands::AtEnd(&self.rows),
            false if up && !self.is_left() => Stands::Reading,
            false => Stands::Away,
        }
    }
}

impl Desktop {
    /// Lets go of the old messages of each chat that isn't being read further up, and of all that was worked out for those
    /// left long ago.
    pub(crate) fn let_go_of_chats(&mut self) {
        for talk in self.bots.talks.values_mut().filter(|t| t.is_left()) {
            talk.keep_parsed(|_| false);
        }
        let bots = &self.agents.bots;
        let shown = self.bot_body_chat().filter(|_| self.screen == Screen::Bots);
        let opened = |c: &Chat| self.bots.groups.exchange().is_some_and(|id| c.asking(id).is_some());
        let keeps = bots.chats().filter_map(|(id, c)| {
            let stands = self.bots.talks.get(id).map_or(Stands::Away, |t| t.stands(c.revision, shown.as_deref() == Some(id), opened(c)));
            Some((id.to_string(), keeps_from(c.messages.len(), stands)?))
        });
        for (chat, at) in keeps.collect::<Vec<_>>() {
            if self.agents.bots.let_go(&chat, at)
                && let Some(talk) = self.bots.talks.get_mut(&chat)
            {
                talk.glide = None;
                talk.list.set_follow_mode(FollowMode::Tail);
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::{HELD, MOST, REACH, Stands, keeps_from, near};
    use agents::bot_chat::{Gap, Row};

    fn said(n: usize) -> Vec<Row> {
        (0..n).map(|ix| Row::Said { ix, gap: Gap::Wide }).collect()
    }

    #[test]
    fn messages_are_near_by_the_rows_between_and_not_by_how_many_one_row_holds() {
        let mut rows = said(500);
        assert_eq!(near(&rows, 250), 250 - REACH..250 + REACH);
        assert_eq!(near(&rows, 500), 500 - REACH..500, "at its end");
        assert_eq!(near(&rows, 0), 0..REACH);
        rows.push(Row::Answers { first: 500, last: 900, gap: Gap::Wide });
        assert_eq!(near(&rows, 501), 501 - REACH..901);
        assert_eq!(near(&[], 0), 0..0);
    }

    #[test]
    fn a_chat_that_holds_too_many_messages_keeps_its_last_unless_it_is_read_further_up() {
        assert_eq!(keeps_from(MOST, Stands::AtEnd(&said(MOST))), None);
        assert_eq!(keeps_from(1000, Stands::AtEnd(&said(1000))), Some(1000 - HELD));
        assert_eq!(keeps_from(1000, Stands::Away), Some(1000 - HELD));
        assert_eq!(keeps_from(1000, Stands::Reading), None);
    }

    #[test]
    fn a_chat_that_draws_many_messages_as_one_row_keeps_enough_rows_to_fill_it() {
        let mut rows = said(300);
        rows.push(Row::Answers { first: 300, last: 999, gap: Gap::Wide });
        assert_eq!(keeps_from(1000, Stands::AtEnd(&rows)), Some(301 - REACH));
        assert_eq!(keeps_from(1000, Stands::AtEnd(&rows[250..])), Some(250));
        assert_eq!(keeps_from(1000, Stands::AtEnd(&[Row::Answers { first: 0, last: 999, gap: Gap::Wide }])), None);
    }
}
