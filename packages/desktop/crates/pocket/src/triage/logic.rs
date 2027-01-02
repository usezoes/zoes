use git::github::{Pr, Review, base_branch};
use git::triage::{Item, Standing, View};
use theme::{FAILED_TEXT, MERGED_TEXT, SUCCESS_TEXT, TEXT_2, TEXT_3, Token, WAITING_TEXT};

const MIN_LIST: f32 = 280.;
const MAX_LIST: f32 = 480.;
const MIN_DETAIL: f32 = 460.;

pub(super) fn list_width(window: f32, page: f32, dragged: Option<f32>) -> Option<f32> {
    (page >= MIN_LIST + MIN_DETAIL).then(|| {
        let width = dragged.unwrap_or((window * 0.22).clamp(MIN_LIST, 320.));
        width.clamp(MIN_LIST, MAX_LIST.min(page - MIN_DETAIL))
    })
}

pub(super) fn none_in(view: View) -> &'static str {
    match view {
        View::NeedsYou => i18n::t("Nothing needs you right now"),
        View::Mine => i18n::t("You have no open pull requests"),
        View::ToReview => i18n::t("Nothing to review"),
        View::AllOpen => i18n::t("No open pull requests"),
        View::Merged => i18n::t("Nothing merged yet"),
    }
}

pub(super) fn said(item: &Item) -> (String, Token) {
    let failed = |n: u16| i18n::tf(if n == 1 { "{} check failed" } else { "{} checks failed" }, &[&n.to_string()]);
    match item.standing() {
        Standing::ReviewRequested => (i18n::t("Review requested").into(), TEXT_2),
        Standing::ChecksFailed { .. } => (failed(item.checks.failed), FAILED_TEXT),
        Standing::ChangesRequested { mine: true } => (i18n::t("Changes requested").into(), FAILED_TEXT),
        Standing::ChangesRequested { mine: false } => (i18n::t("Changes requested").into(), TEXT_3),
        Standing::Conflicts => (i18n::tf("Conflicts with {}", &[base_branch(&item.base)]), FAILED_TEXT),
        Standing::Ready => (i18n::t("Ready to merge").into(), SUCCESS_TEXT),
        Standing::Merged => (i18n::t("Merged").into(), MERGED_TEXT),
        Standing::Closed => (i18n::t("Closed").into(), TEXT_3),
        Standing::Draft => (i18n::t("Draft").into(), TEXT_3),
        Standing::ChecksRunning => (i18n::t("Checks in progress").into(), WAITING_TEXT),
        Standing::Approved => (i18n::t("Approved").into(), TEXT_3),
        Standing::Waiting => (i18n::t("Review pending").into(), TEXT_3),
    }
}

/// [`said`] for the PR's own page, whose checks say themselves that they failed.
pub(super) fn standing(item: &Item) -> Option<(String, Token)> {
    match item.standing() {
        Standing::ChecksFailed { .. } if item.review == Review::ChangesRequested => Some((i18n::t("Changes requested").into(), FAILED_TEXT)),
        Standing::ChecksFailed { .. } => None,
        _ => Some(said(item)),
    }
}

/// The PR as far as the list knows it, shown until its own page is read.
pub(super) fn provisional(item: &Item) -> Pr {
    Pr {
        number: item.number,
        title: item.title.clone(),
        labels: item.labels.clone(),
        url: item.url.clone(),
        state: item.state,
        draft: item.draft,
        checks: item.checks,
        review: item.review,
        mergeable: item.mergeable,
        blocked: item.blocked,
        base: item.base.clone(),
        author: item.author.clone(),
        opened: item.opened,
        additions: item.additions,
        deletions: item.deletions,
        ..Pr::default()
    }
}

/// What Esc does on the page, nearest thing first.
#[derive(Clone, Copy, Debug, PartialEq)]
pub(super) enum Escape {
    ClearSearch,
    LeaveField,
    Overview,
    BackToList,
    LeavePage,
}

pub(super) fn escape(searching: bool, typing: bool, on_overview: bool, covers_list: bool) -> Escape {
    match () {
        _ if searching => Escape::ClearSearch,
        _ if typing => Escape::LeaveField,
        _ if !on_overview => Escape::Overview,
        _ if covers_list => Escape::BackToList,
        _ => Escape::LeavePage,
    }
}

#[derive(Clone, Copy, Debug, PartialEq)]
pub(super) enum Key {
    Search,
    Ask,
    Step(isize),
    Open,
}

pub(super) fn key(key: &str) -> Option<Key> {
    match key {
        "/" => Some(Key::Search),
        "a" => Some(Key::Ask),
        "j" | "down" => Some(Key::Step(1)),
        "k" | "up" => Some(Key::Step(-1)),
        "enter" => Some(Key::Open),
        _ => None,
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use git::github::{Checks, Mergeable};

    #[test]
    fn the_list_tracks_its_divider_without_squeezing_the_detail() {
        assert_eq!(list_width(1440., 1128., None), Some(316.8));
        assert_eq!(list_width(2000., 1700., None), Some(320.));
        assert_eq!(list_width(900., 740., None), Some(280.));
        assert_eq!(list_width(1000., 739., Some(370.)), None);
        assert_eq!(list_width(1440., 1128., Some(-1.)), Some(280.));
        assert_eq!(list_width(1440., 1128., Some(390.)), Some(390.));
        assert_eq!(list_width(1440., 1128., Some(1100.)), Some(480.));
        assert_eq!(list_width(1200., 830., Some(480.)), Some(370.));
    }

    #[test]
    fn esc_clears_the_search_then_leaves_the_field_then_the_tab_then_the_pr_then_the_page() {
        assert_eq!(escape(false, true, false, true), Escape::LeaveField);
        assert_eq!(escape(true, true, false, true), Escape::ClearSearch);
        assert_eq!(escape(false, false, false, true), Escape::Overview);
        assert_eq!(escape(false, false, true, true), Escape::BackToList);
        assert_eq!(escape(false, false, true, false), Escape::LeavePage);
    }

    #[test]
    fn the_list_reads_in_the_language_picked() {
        let failing = Item { account: "me".into(), author: "me".into(), checks: Checks { failed: 2, ..Checks::default() }, ..Item::default() };
        let conflicting = Item { mergeable: Mergeable::Conflicting, base: "origin/main".into(), checks: Checks::default(), ..failing.clone() };
        i18n::set(i18n::Locale::ChineseSimplified);
        let views = View::ALL.map(|v| (i18n::t(v.name()), none_in(v)));
        let rows = [said(&failing).0, said(&conflicting).0];
        let open = || super::super::detail::state(failing.state, failing.draft).1;
        let chinese = open();
        i18n::set(i18n::Locale::Korean);
        let korean = open();
        i18n::set(i18n::Locale::English);
        assert_eq!([open(), chinese, korean], ["Open", "已打开", "열림"]);
        assert_eq!(
            views,
            [
                ("需要你", "目前没有需要你处理的事项"),
                ("我的", "你没有打开的拉取请求"),
                ("待审查", "没有需要审查的拉取请求"),
                ("所有打开的", "没有打开的拉取请求"),
                ("已合并", "还没有已合并的拉取请求"),
            ]
        );
        assert_eq!(rows, ["2 项检查失败", "与 main 冲突"]);
    }

    #[test]
    fn failed_checks_are_said_once_on_the_prs_own_page() {
        let failing = Item { author: "me".into(), account: "me".into(), checks: Checks { failed: 2, ..Checks::default() }, ..Item::default() };
        assert_eq!(said(&failing).0, "2 checks failed");
        assert_eq!(standing(&failing), None);
        let reviewed = Item { review: Review::ChangesRequested, ..failing };
        assert_eq!(standing(&reviewed).map(|(s, _)| s).as_deref(), Some("Changes requested"));
    }
}
