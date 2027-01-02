use super::listing::Listing;
use crate::models::capitalised;
use git::github::PrState;
use git::triage::{Age, Filter, Size, Who};
use std::collections::BTreeMap;

#[derive(Clone, Copy, Debug, PartialEq)]
pub(crate) enum Kind {
    Repo,
    Person,
    State,
    Label,
}

impl Kind {
    pub(super) const ALL: [Kind; 4] = [Kind::Repo, Kind::Person, Kind::State, Kind::Label];

    pub(super) fn of(filter: &Filter) -> Option<Self> {
        match filter {
            Filter::Repo(_) => Some(Self::Repo),
            Filter::Author(Who::Login(_)) => Some(Self::Person),
            Filter::State(_) | Filter::Draft => Some(Self::State),
            Filter::Label(_) => Some(Self::Label),
            _ => None,
        }
    }

    pub(super) fn name(self) -> &'static str {
        match self {
            Kind::Repo => i18n::t("Project"),
            Kind::Person => i18n::t("Author"),
            Kind::State => i18n::t("Status"),
            Kind::Label => i18n::t("Label"),
        }
    }

    pub(super) fn icon(self) -> &'static str {
        match self {
            Kind::Repo => "folder",
            Kind::Person => "people",
            Kind::State => "pull-request",
            Kind::Label => "tag",
        }
    }
}

fn value(filter: &Filter) -> String {
    let said = filter.value();
    match filter {
        Filter::Author(Who::Login(_)) | Filter::Repo(_) | Filter::Owner(_) | Filter::Label(_) | Filter::Title(_) => said,
        Filter::Updated(Age::Within(n) | Age::Over(n)) | Filter::Size(Size::Under(n) | Size::Over(n)) => {
            let n = n.to_string();
            i18n::tf(&said.replacen(&n, "{}", 1), &[&n])
        }
        _ => i18n::t(&said).to_string(),
    }
}

pub(super) fn title(filter: &Filter) -> String {
    match filter {
        Filter::Draft => i18n::t("Draft").into(),
        Filter::State(_) => capitalised(&value(filter)),
        _ => value(filter),
    }
}

pub(super) struct Choice {
    pub(super) filter: Filter,
    pub(super) color: Option<u32>,
}

pub(super) fn choices(kind: Kind, list: &Listing) -> Vec<Choice> {
    let plain = |filter| Choice { filter, color: None };
    let mut options: Vec<_> = match kind {
        Kind::State => {
            [Filter::State(PrState::Open), Filter::Draft, Filter::State(PrState::Merged), Filter::State(PrState::Closed)].into_iter().map(plain).collect()
        }
        Kind::Person => list.values(|i| vec![i.author.clone()]).into_iter().map(|login| plain(Filter::Author(Who::Login(login)))).collect(),
        Kind::Repo => list.values(|i| vec![i.repo.clone()]).into_iter().map(|r| plain(Filter::Repo(r))).collect(),
        Kind::Label => list
            .scoped
            .iter()
            .flat_map(|i| &i.labels)
            .map(|l| (l.name.clone(), l.color))
            .collect::<BTreeMap<_, _>>()
            .into_iter()
            .map(|(name, color)| Choice { filter: Filter::Label(name), color: Some(color) })
            .collect(),
    };
    for term in &list.terms {
        if !term.not && Kind::of(&term.filter) == Some(kind) && !options.iter().any(|o| o.filter == term.filter) {
            options.push(plain(term.filter.clone()));
        }
    }
    options
}

#[cfg(test)]
mod tests {
    use super::*;
    use git::triage::{Found, Item, parse_terms};

    fn list(repos: &[&str]) -> Listing {
        let items = repos
            .iter()
            .enumerate()
            .map(|(i, r)| Item { url: format!("{r}/{i}"), repo: r.to_string(), author: format!("p{i}"), account: "me".into(), ..Item::default() })
            .collect();
        let mut l = Listing::new();
        l.set_repos(repos.iter().map(|s| s.to_string()).collect(), 0);
        l.take(vec![("me".into(), Some(Found { items, ..Found::default() }))], 0);
        l
    }

    fn labels(choices: Vec<Choice>) -> Vec<String> {
        choices.into_iter().map(|c| title(&c.filter)).collect()
    }

    #[test]
    fn projects_with_matching_repo_names_show_their_owners() {
        let got = labels(choices(Kind::Repo, &list(&["me/app", "acme/web", "acme/app", "acme/app"])));
        assert_eq!(got, ["acme/app", "acme/web", "me/app"]);
    }

    #[test]
    fn authors_are_listed_by_login() {
        let got = labels(choices(Kind::Person, &list(&["a/b", "a/c"])));
        assert_eq!(got, ["p0", "p1"]);
    }

    #[test]
    fn a_reload_keeps_missing_selections_available_to_remove_individually() {
        let mut l = list(&["a/b"]);
        let author = Filter::Author(Who::Login("p0".into()));
        l.terms = vec![author.clone().into(), Filter::Label("bug".into()).into()];
        assert_eq!(labels(choices(Kind::Person, &l)), ["p0"]);
        l.take(vec![("me".into(), Some(Found::default()))], 0);
        assert_eq!(labels(choices(Kind::Person, &l)), ["p0"]);
        let mut options = choices(Kind::Label, &l);
        assert_eq!(options.len(), 1);
        l.terms = git::triage::toggle(&l.terms, options.remove(0).filter);
        assert_eq!(l.terms, [author.into()]);
        assert!(choices(Kind::Label, &l).is_empty());
    }

    #[test]
    fn the_menu_only_offers_project_author_status_and_label() {
        assert_eq!(Kind::ALL.map(Kind::name).as_slice(), ["Project", "Author", "Status", "Label"]);
        assert_eq!(labels(choices(Kind::State, &list(&[]))), ["Open", "Draft", "Merged", "Closed"]);
        assert!(choices(Kind::Label, &list(&[])).is_empty());
    }

    #[test]
    fn filters_read_in_the_language_picked_but_not_what_people_named() {
        let fixed = "is:open is:merged is:closed draft:true author:@me author:bot review-requested:@me status:failure status:pending status:success review:none review:required review:approved review:changes_requested updated:<1d updated:<7d updated:>30d size:<100 size:>500 only:needs-me only:ready only:conflicts only:session";
        let named = "author:me repo:me/open org:me label:open title:open";
        i18n::set(i18n::Locale::ChineseSimplified);
        let said = [fixed, named].map(|words| {
            let said: Vec<_> = parse_terms(words).unwrap().iter().map(|t| format!("{} {}", i18n::t(t.filter.name()), value(&t.filter))).collect();
            said.join("|")
        });
        i18n::set(i18n::Locale::English);
        assert_eq!(
            said[0],
            "状态 已打开|状态 已合并|状态 已关闭|草稿 是|作者 我|作者 机器人|审查人 我|检查 失败|检查 进行中|检查 通过|审查 尚无|审查 需要审查|审查 已批准|审查 已请求更改|更新时间 今天|更新时间 最近 7 天|更新时间 30 天以前|大小 少于 100 行|大小 超过 500 行|仅看 需要你处理的|仅看 可以合并的|仅看 有冲突的|仅看 有会话的"
        );
        assert_eq!(said[1], "作者 me|仓库 me/open|所有者 me|标签 open|标题包含 open");
    }
}
