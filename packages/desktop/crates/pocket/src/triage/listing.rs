use git::github::PrState;
use git::triage::{Context, Filter, Found, Item, Term, View, matches, merged};
use std::collections::{BTreeMap, BTreeSet, HashSet};

/// The list and what narrows it, apart from the inputs so it tests without a window.
#[derive(Default)]
pub(super) struct Listing {
    /// What each account's searches last found.
    found: BTreeMap<String, Found>,
    pub(super) rows: Vec<Item>,
    /// How many each of `View::ALL` holds.
    counts: [usize; View::ALL.len()],
    pub(super) view: View,
    pub(super) terms: Vec<Term>,
    pub(super) query: String,
    /// The accounts left out.
    pub(super) off: HashSet<String>,
    /// The URLs of the PRs a session works on.
    pub(super) sessions: HashSet<String>,
    /// The PR beside the list, which may have left it since.
    pub(super) open: Option<Item>,
}

impl Listing {
    pub(super) fn new() -> Self {
        Self { terms: View::default().terms(), ..Self::default() }
    }

    /// An account a reload couldn't read keeps what it had. The open PR stays open even once it left the list, so a reload never
    /// changes what is being read.
    pub(super) fn take(&mut self, found: Vec<(String, Option<Found>)>, now: u64) {
        self.off.retain(|login| found.iter().any(|(l, _)| l == login));
        let mut before = std::mem::take(&mut self.found);
        self.found = found.into_iter().filter_map(|(login, f)| Some((login.clone(), f.or_else(|| before.remove(&login))?))).collect();
        self.relist(now);
        self.reopen();
        if self.open.is_none() {
            self.open = self.rows.first().cloned();
        }
    }

    fn reopen(&mut self) {
        let Some(url) = self.open.as_ref().map(|i| i.url.clone()) else { return };
        if let Some(now) = self.rows.iter().find(|i| i.url == url).cloned().or_else(|| self.scoped().into_iter().find(|i| i.url == url)) {
            self.open = Some(now);
        }
    }

    fn scoped(&self) -> Vec<Item> {
        let all: Vec<Item> = self.found.values().flat_map(|f| f.items.iter().cloned()).collect();
        merged(&all, |login| !self.off.contains(login)).into_iter().cloned().collect()
    }

    fn relist(&mut self, now: u64) {
        let all = self.scoped();
        let cx = Context { now, sessions: &self.sessions };
        self.counts = View::ALL.map(|v| {
            let terms = v.terms();
            all.iter().filter(|i| matches(i, &terms, &cx)).count()
        });
        let mut terms = self.terms.clone();
        if !self.query.trim().is_empty() {
            terms.push(Filter::Title(self.query.trim().into()).into());
        }
        self.rows = all.iter().filter(|i| matches(i, &terms, &cx)).cloned().collect();
    }

    /// Lists again after the user changed what narrows it; the first PR opens when the open one no longer shows.
    pub(super) fn narrow(&mut self, now: u64) {
        self.relist(now);
        self.reopen();
        if self.position().is_none() {
            self.open = self.rows.first().cloned();
        }
    }

    pub(super) fn show(&mut self, view: View, now: u64) {
        (self.view, self.terms) = (view, view.terms());
        self.query.clear();
        self.relist(now);
        self.open = self.rows.first().cloned();
    }

    pub(super) fn set_sessions(&mut self, sessions: HashSet<String>, now: u64) -> bool {
        if self.sessions == sessions {
            return false;
        }
        self.sessions = sessions;
        self.relist(now);
        true
    }

    /// PR `url` as the account its row shows it for.
    pub(super) fn item(&self, url: &str) -> Option<Item> {
        self.open.clone().into_iter().chain(self.scoped()).find(|i| i.url == url)
    }

    /// No account left in was ever read.
    pub(super) fn unread(&self) -> bool {
        self.found.keys().all(|login| self.off.contains(login))
    }

    pub(super) fn count(&self, view: usize) -> Option<usize> {
        (!self.found.is_empty()).then(|| self.counts[view])
    }

    /// Whether filters differ from what the view starts with.
    pub(super) fn filtered(&self) -> bool {
        self.terms != self.view.terms()
    }

    pub(super) fn on_view(&self) -> bool {
        self.view.terms().iter().all(|t| self.terms.contains(t))
    }

    pub(super) fn position(&self) -> Option<usize> {
        let url = &self.open.as_ref()?.url;
        self.rows.iter().position(|i| i.url == *url)
    }

    /// The row `by` away from the open one, stopping at the ends.
    pub(super) fn step(&self, by: isize) -> Option<usize> {
        let last = self.rows.len().checked_sub(1)?;
        Some(self.position().map_or(0, |at| at.saturating_add_signed(by).min(last)))
    }

    /// Changes PR `url` wherever it is listed, as its own page read it or an action left it.
    pub(super) fn edit(&mut self, url: &str, now: u64, change: impl Fn(&mut Item)) {
        for item in self.found.values_mut().flat_map(|f| f.items.iter_mut()).chain(&mut self.open).filter(|i| i.url == url) {
            change(item);
        }
        self.relist(now);
        self.reopen();
    }

    /// [`Self::edit`] after the user acted on it: a PR that left the list for it makes way for the one that took its place.
    pub(super) fn acted(&mut self, url: &str, now: u64, change: impl Fn(&mut Item)) {
        let at = self.position();
        self.edit(url, now, change);
        let left = self.open.as_ref().is_some_and(|i| i.url == url) && self.position().is_none();
        if let (true, Some(at), Some(last)) = (left, at, self.rows.len().checked_sub(1)) {
            self.open = Some(self.rows[at.min(last)].clone());
        }
    }

    /// Whether GitHub has more of what the list shows than was read.
    pub(super) fn capped(&self) -> bool {
        let closed = self.terms.iter().any(|t| !t.not && matches!(t.filter, Filter::State(PrState::Merged | PrState::Closed)));
        self.found.iter().filter(|(login, _)| !self.off.contains(*login)).any(|(_, f)| if closed { f.more_closed } else { f.more_open })
    }

    /// Everything `of` names on the PRs in scope, each once and in order.
    pub(super) fn values(&self, of: impl Fn(&Item) -> Vec<String>) -> Vec<String> {
        self.scoped().iter().flat_map(of).collect::<BTreeSet<_>>().into_iter().collect()
    }
}

/// What `login`'s review changes: another account asked for one still is.
pub(super) fn reviewed_by(login: String) -> impl Fn(&mut Item) {
    move |i| i.asked &= i.account != login
}

#[cfg(test)]
mod tests {
    use super::*;
    use git::github::Mergeable;

    /// PR `n` of mine, ready to merge; a lower number moved later, so it lists first.
    fn ready(n: u32) -> Item {
        Item {
            url: format!("https://github.com/acme/app/pull/{n}"),
            repo: "acme/app".into(),
            number: n,
            title: format!("Change {n}"),
            author: "me".into(),
            account: "me".into(),
            updated: u64::from(100 - n),
            mergeable: Mergeable::Clean,
            ..Item::default()
        }
    }

    fn found(items: Vec<Item>) -> Option<Found> {
        Some(Found { items, ..Found::default() })
    }

    fn listing(items: Vec<Item>) -> Listing {
        let mut l = Listing::new();
        l.take(vec![("me".into(), found(items))], 0);
        l
    }

    fn open(l: &Listing) -> Option<u32> {
        l.open.as_ref().map(|i| i.number)
    }

    #[test]
    fn a_reload_keeps_the_open_pr_open_after_it_leaves_the_list() {
        let mut l = listing(vec![ready(1), ready(2)]);
        assert_eq!(open(&l), Some(1));
        l.take(vec![("me".into(), found(vec![Item { state: PrState::Merged, ..ready(1) }, ready(2)]))], 0);
        assert_eq!((open(&l), l.position(), l.rows.len()), (Some(1), None, 1));
        assert_eq!(l.open.as_ref().map(|i| i.state), Some(PrState::Merged));
    }

    #[test]
    fn an_account_that_failed_keeps_its_prs_and_one_signed_out_loses_them() {
        let work = |n| Item { account: "work".into(), author: "work".into(), ..ready(n) };
        let mut l = Listing::new();
        l.take(vec![("me".into(), found(vec![ready(1)])), ("work".into(), found(vec![work(2)]))], 0);
        l.off.insert("work".into());
        l.take(vec![("me".into(), None), ("work".into(), None)], 0);
        assert_eq!(l.rows.len(), 1);
        l.take(vec![("me".into(), None)], 0);
        assert!(l.off.is_empty());
        assert_eq!(l.rows.iter().map(|i| i.number).collect::<Vec<_>>(), [1]);
    }

    #[test]
    fn an_account_left_out_stays_out_though_it_was_never_read() {
        let mut l = listing(vec![ready(1)]);
        l.off.insert("work".into());
        l.take(vec![("me".into(), None), ("work".into(), None)], 0);
        l.take(vec![("me".into(), None), ("work".into(), found(vec![Item { account: "work".into(), author: "work".into(), ..ready(2) }]))], 0);
        assert_eq!(l.rows.iter().map(|i| i.number).collect::<Vec<_>>(), [1]);
    }

    #[test]
    fn what_an_account_left_out_has_isnt_what_was_read() {
        let mut l = Listing::new();
        l.take(vec![("work".into(), None), ("me".into(), found(vec![ready(1)]))], 0);
        assert!(!l.unread());
        l.off.insert("me".into());
        assert!(l.unread());
    }

    #[test]
    fn a_pr_two_accounts_see_is_acted_on_as_its_row_shows_it() {
        let theirs = Item { account: "ann".into(), ..ready(1) };
        let mut l = Listing::new();
        l.take(vec![("ann".into(), found(vec![theirs])), ("me".into(), found(vec![ready(1), ready(2)]))], 0);
        l.open = Some(ready(2));
        assert_eq!(l.item(&ready(1).url).map(|i| i.account), Some("me".into()));
    }

    #[test]
    fn acting_on_the_open_pr_changes_it_though_no_search_found_it_again() {
        let mut l = listing(vec![Item { asked: true, author: "rina".into(), ..ready(1) }]);
        l.take(vec![("me".into(), found(vec![ready(2)]))], 0);
        l.edit(&ready(1).url, 0, reviewed_by("me".into()));
        assert_eq!(l.open.as_ref().map(|i| (i.number, i.asked)), Some((1, false)));
    }

    #[test]
    fn leaving_an_account_out_opens_its_pr_as_the_account_still_in() {
        let asked = Item { account: "work".into(), asked: true, ..ready(1) };
        let mut l = Listing::new();
        l.take(vec![("me".into(), found(vec![ready(1)])), ("work".into(), found(vec![asked]))], 0);
        l.off.insert("me".into());
        l.narrow(0);
        assert_eq!(l.open.as_ref().map(|i| i.account.as_str()), Some("work"));
    }

    #[test]
    fn acting_on_a_pr_that_then_leaves_the_list_opens_the_one_in_its_place() {
        let mut l = listing(vec![ready(1), ready(2), ready(3), ready(4)]);
        let merge = |i: &mut Item| i.state = PrState::Merged;
        l.open = Some(ready(2));
        l.acted(&ready(2).url, 0, merge);
        assert_eq!(open(&l), Some(3));
        l.acted(&ready(4).url, 0, merge);
        l.acted(&ready(3).url, 0, merge);
        assert_eq!(open(&l), Some(1));
        l.acted(&ready(1).url, 0, merge);
        assert_eq!((open(&l), l.rows.len()), (Some(1), 0));
    }

    #[test]
    fn a_review_by_one_account_leaves_the_other_still_asked() {
        let asked = |login: &str| Item { account: login.into(), author: "rina".into(), asked: true, ..ready(1) };
        let mut l = Listing::new();
        l.take(vec![("me".into(), found(vec![asked("me")])), ("work".into(), found(vec![asked("work")]))], 0);
        l.acted(&ready(1).url, 0, reviewed_by("me".into()));
        assert_eq!(l.rows.iter().map(|i| i.account.as_str()).collect::<Vec<_>>(), ["work"]);
    }

    #[test]
    fn acting_on_a_pr_no_longer_open_moves_nothing() {
        let mut l = listing(vec![ready(1), ready(2), ready(3)]);
        l.open = Some(ready(2));
        l.acted(&ready(1).url, 0, |i| i.state = PrState::Merged);
        assert_eq!((open(&l), l.rows.len()), (Some(2), 2));
    }

    #[test]
    fn a_search_opens_its_first_hit_only_when_the_open_pr_isnt_one() {
        let mut l = listing(vec![ready(1), ready(2), ready(12)]);
        l.open = Some(ready(12));
        l.query = "change #1".into();
        l.narrow(0);
        assert_eq!((open(&l), l.rows.len()), (Some(12), 2));
        l.query = "#2".into();
        l.narrow(0);
        assert_eq!(open(&l), Some(2));
        l.query = "nothing".into();
        l.narrow(0);
        assert_eq!((open(&l), l.step(1)), (None, None));
    }

    #[test]
    fn stepping_stops_at_both_ends_and_starts_at_the_top_when_nothing_shown_is_open() {
        let mut l = listing(vec![ready(1), ready(2)]);
        assert_eq!((l.step(-1), l.step(1), l.step(9)), (Some(0), Some(1), Some(1)));
        l.open = None;
        assert_eq!(l.step(1), Some(0));
    }

    #[test]
    fn a_filter_added_to_a_view_narrows_it_and_one_of_its_own_taken_off_leaves_it() {
        let mut l = listing(vec![ready(1)]);
        l.show(View::Mine, 0);
        assert!(l.on_view() && !l.filtered());
        l.terms.push(Filter::Draft.into());
        assert!(l.on_view() && l.filtered());
        l.terms.remove(0);
        assert!(!l.on_view());
    }

    #[test]
    fn counts_ignore_the_search_and_filters_but_not_the_accounts_left_out() {
        let mut l = listing(vec![ready(1), Item { draft: true, ..ready(2) }, Item { state: PrState::Merged, ..ready(3) }]);
        l.query = "nothing".into();
        l.narrow(0);
        assert_eq!(l.counts, [1, 2, 0, 2, 1]);
        l.off.insert("me".into());
        l.narrow(0);
        assert_eq!(l.counts, [0; 5]);
    }

    #[test]
    fn a_view_has_no_count_until_an_account_is_read() {
        let mut l = Listing::new();
        l.take(vec![("me".into(), None)], 0);
        assert_eq!(l.count(0), None);
        l.take(vec![("me".into(), found(vec![]))], 0);
        assert_eq!(l.count(0), Some(0));
    }
}
