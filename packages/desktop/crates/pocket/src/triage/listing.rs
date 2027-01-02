use git::github::PrState;
use git::triage::{Context, Filter, Found, Item, Term, View, matches, merged};
use std::collections::{BTreeMap, BTreeSet, HashSet};

/// The list and what narrows it, apart from the inputs so it tests without a window.
#[derive(Default)]
pub(super) struct Listing {
    /// What each account's searches last found.
    found: BTreeMap<String, Found>,
    pub(super) rows: Vec<Item>,
    pub(super) repos: HashSet<String>,
    pub(super) scoped: Vec<Item>,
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
        Self { view: View::AllOpen, ..Self::default() }
    }

    pub(super) fn set_repos(&mut self, repos: HashSet<String>, now: u64) {
        self.terms.retain(|t| !matches!(&t.filter, Filter::Repo(r) if !repos.contains(&r.to_ascii_lowercase())));
        self.repos = repos;
        self.narrow(now);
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
        if let Some(now) = self.rows.iter().find(|i| i.url == url).cloned().or_else(|| self.scoped.iter().find(|i| i.url == url).cloned()) {
            self.open = Some(now);
        }
    }

    fn relist(&mut self, now: u64) {
        let all = self.found.values().flat_map(|f| &f.items).filter(|i| self.repos.contains(&i.repo.to_ascii_lowercase()));
        self.scoped = merged(all, |login| !self.off.contains(login)).into_iter().cloned().collect();
        let cx = Context { now, sessions: &self.sessions };
        let view = self.view.terms();
        let explicit_state = self.terms.iter().any(|t| !t.not && matches!(t.filter, Filter::State(_)));
        let visible = |i: &Item| match self.view {
            View::AllOpen | View::Mine => (self.view != View::Mine || i.mine()) && (explicit_state || i.state != PrState::Closed),
            _ => matches(i, &view, &cx),
        };
        let mut terms = self.terms.clone();
        if !self.query.trim().is_empty() {
            terms.push(Filter::Title(self.query.trim().into()).into());
        }
        self.rows = self.scoped.iter().filter(|i| visible(i) && matches(i, &terms, &cx)).cloned().collect();
        self.rows.sort_by_key(|i| match i.state {
            PrState::Open => 0,
            PrState::Merged => 1,
            PrState::Closed => 2,
        });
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
        self.view = view;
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
        self.open.iter().chain(&self.scoped).find(|i| i.url == url).cloned()
    }

    /// No account left in was ever read.
    pub(super) fn unread(&self) -> bool {
        self.found.keys().all(|login| self.off.contains(login))
    }

    pub(super) fn filtered(&self) -> bool {
        !self.terms.is_empty()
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
        let states: Vec<_> = self
            .terms
            .iter()
            .filter_map(|t| match t.filter {
                Filter::State(state) if !t.not => Some(state),
                _ => None,
            })
            .collect();
        let open = states.is_empty() || states.contains(&PrState::Open);
        let past = self.view != View::ToReview && (states.is_empty() || states.iter().any(|s| *s != PrState::Open));
        self.found.iter().filter(|(login, _)| !self.off.contains(*login)).any(|(_, f)| (open && f.more_open) || (past && f.more_closed))
    }

    /// Everything `of` names on the PRs in scope, each once and in order.
    pub(super) fn values(&self, of: impl Fn(&Item) -> Vec<String>) -> Vec<String> {
        self.scoped.iter().flat_map(of).collect::<BTreeSet<_>>().into_iter().collect()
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
        l.set_repos(["acme/app".into()].into(), 0);
        l.take(vec![("me".into(), found(items))], 0);
        l
    }

    fn open(l: &Listing) -> Option<u32> {
        l.open.as_ref().map(|i| i.number)
    }

    #[test]
    fn switching_machines_drops_only_project_filters_that_left_the_sidebar() {
        let other = Item { repo: "acme/web".into(), ..ready(2) };
        let mut l = listing(vec![ready(1), other]);
        l.terms = vec![Filter::Repo("Acme/App".into()).into(), Filter::State(PrState::Open).into()];
        l.set_repos(["acme/app".into(), "acme/web".into()].into(), 0);
        assert_eq!(l.rows.len(), 1);
        l.set_repos(["acme/web".into()].into(), 0);
        assert_eq!(open(&l), Some(2));
        assert_eq!(l.terms, [Filter::State(PrState::Open).into()]);
    }

    #[test]
    fn a_reload_keeps_the_open_pr_open_after_it_leaves_the_list() {
        let mut l = listing(vec![ready(1), ready(2)]);
        l.terms.push(Filter::State(PrState::Open).into());
        assert_eq!(open(&l), Some(1));
        l.take(vec![("me".into(), found(vec![Item { state: PrState::Merged, ..ready(1) }, ready(2)]))], 0);
        assert_eq!((open(&l), l.position(), l.rows.len()), (Some(1), None, 1));
        assert_eq!(l.open.as_ref().map(|i| i.state), Some(PrState::Merged));
    }

    #[test]
    fn an_account_that_failed_keeps_its_prs_and_one_signed_out_loses_them() {
        let work = |n| Item { account: "work".into(), author: "work".into(), ..ready(n) };
        let mut l = Listing::new();
        l.set_repos(["acme/app".into()].into(), 0);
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
        l.set_repos(["acme/app".into()].into(), 0);
        l.take(vec![("work".into(), None), ("me".into(), found(vec![ready(1)]))], 0);
        assert!(!l.unread());
        l.off.insert("me".into());
        assert!(l.unread());
    }

    #[test]
    fn a_pr_two_accounts_see_is_acted_on_as_its_row_shows_it() {
        let theirs = Item { account: "ann".into(), ..ready(1) };
        let mut l = Listing::new();
        l.set_repos(["acme/app".into()].into(), 0);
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
        l.set_repos(["acme/app".into()].into(), 0);
        l.take(vec![("me".into(), found(vec![ready(1)])), ("work".into(), found(vec![asked]))], 0);
        l.off.insert("me".into());
        l.narrow(0);
        assert_eq!(l.open.as_ref().map(|i| i.account.as_str()), Some("work"));
    }

    #[test]
    fn acting_on_a_pr_that_then_leaves_the_list_opens_the_one_in_its_place() {
        let mut l = listing(vec![ready(1), ready(2), ready(3), ready(4)]);
        l.terms.push(Filter::State(PrState::Open).into());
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
        l.set_repos(["acme/app".into()].into(), 0);
        l.take(vec![("me".into(), found(vec![asked("me")])), ("work".into(), found(vec![asked("work")]))], 0);
        l.acted(&ready(1).url, 0, reviewed_by("me".into()));
        assert_eq!(l.rows.iter().map(|i| i.account.as_str()).collect::<Vec<_>>(), ["work"]);
    }

    #[test]
    fn acting_on_a_pr_no_longer_open_moves_nothing() {
        let mut l = listing(vec![ready(1), ready(2), ready(3)]);
        l.terms.push(Filter::State(PrState::Open).into());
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
    fn changing_views_keeps_the_search_and_filters_in_effect() {
        let mut l = listing(vec![ready(1), Item { draft: true, ..ready(2) }, Item { draft: true, ..ready(3) }]);
        l.terms.push(Filter::Draft.into());
        l.query = "#2".into();
        l.show(View::Mine, 0);
        assert!(l.filtered());
        assert_eq!(open(&l), Some(2));
        assert_eq!(l.rows.len(), 1);
        l.off.insert("me".into());
        l.narrow(0);
        assert!(l.rows.is_empty());
    }

    #[test]
    fn only_sidebar_repos_contribute_rows_search_and_filter_choices() {
        let elsewhere = Item { repo: "beta/app".into(), url: "https://github.com/beta/app/pull/42".into(), ..ready(42) };
        let mut l = listing(vec![elsewhere, ready(42)]);
        l.query = "#42".into();
        l.narrow(0);
        assert_eq!(l.rows, [ready(42)]);
        assert_eq!(l.values(|i| vec![i.repo.clone()]), ["acme/app"]);
        l.show(View::Mine, 0);
        assert_eq!(l.rows, [ready(42)]);
    }

    #[test]
    fn open_prs_come_before_recent_merges_even_when_the_merge_is_newer() {
        let merged = Item { state: PrState::Merged, ..ready(1) };
        let other = Item { author: "rina".into(), asked: true, ..ready(3) };
        let closed = Item { state: PrState::Closed, ..ready(4) };
        let mut l = listing(vec![merged.clone(), other.clone(), ready(2), closed.clone()]);
        assert_eq!(l.rows, [ready(2), other.clone(), merged.clone()]);
        l.show(View::Mine, 0);
        assert_eq!(l.rows, [ready(2), merged]);
        l.show(View::ToReview, 0);
        assert_eq!(l.rows, [other]);
        l.show(View::AllOpen, 0);
        l.terms = vec![Filter::State(PrState::Closed).into()];
        l.narrow(0);
        assert_eq!(l.rows, [closed]);
    }

    #[test]
    fn removing_a_project_also_removes_its_detail_even_after_a_failed_reload() {
        let other = Item { repo: "beta/app".into(), url: "https://github.com/beta/app/pull/42".into(), ..ready(42) };
        let mut l = Listing::new();
        l.take(vec![("me".into(), found(vec![ready(42), other.clone()]))], 0);
        assert!(l.rows.is_empty() && l.open.is_none());
        l.set_repos(["acme/app".into()].into(), 0);
        assert_eq!(l.open, Some(ready(42)));
        l.set_repos(["beta/app".into()].into(), 0);
        assert_eq!(l.open, Some(other));
        assert!(l.item(&ready(42).url).is_none());
        l.set_repos(HashSet::new(), 0);
        l.take(vec![("me".into(), None)], 0);
        assert!(l.rows.is_empty() && l.open.is_none());
    }
}
