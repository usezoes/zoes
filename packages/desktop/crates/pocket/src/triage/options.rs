use super::listing::Listing;
use crate::models::capitalised;
use git::github::{Outcome, PrState, Review};
use git::triage::{Age, Filter, Only, Size, Who};

#[derive(Clone, Copy, Debug, PartialEq)]
pub(crate) enum Kind {
    State,
    Person,
    Repo,
    Label,
    Checks,
    Review,
    Updated,
    Size,
}

impl Kind {
    pub(super) const ALL: [Kind; 8] = [Kind::State, Kind::Person, Kind::Repo, Kind::Label, Kind::Checks, Kind::Review, Kind::Updated, Kind::Size];

    pub(super) fn name(self) -> &'static str {
        match self {
            Kind::State => i18n::t("State"),
            Kind::Person => i18n::t("Person"),
            Kind::Repo => i18n::t("Repository"),
            Kind::Label => i18n::t("Label"),
            Kind::Checks => i18n::t("Checks"),
            Kind::Review => i18n::t("Review"),
            Kind::Updated => i18n::t("Updated"),
            Kind::Size => i18n::t("Size"),
        }
    }

    pub(super) fn icon(self) -> &'static str {
        match self {
            Kind::State => "pull-request",
            Kind::Person => "people",
            Kind::Repo => "folder",
            Kind::Label => "tag",
            Kind::Checks => "circle-check",
            Kind::Review => "eye",
            Kind::Updated => "clock",
            Kind::Size => "diff-multiple",
        }
    }
}

/// What the filter menu offers under its pages.
pub(super) const QUICK: [(Only, &str, &str); 3] =
    [(Only::Ready, "Ready to merge", "merge"), (Only::Conflicts, "Has conflicts", "warning"), (Only::Session, "Has a session", "session")];

#[derive(Clone, Debug, PartialEq)]
pub(super) enum Choice {
    Head(String),
    Pick(Filter, String),
}

/// What `filter` asks for, as a chip says it. What a person, a repository or a label is called stays as it is.
pub(super) fn value(filter: &Filter) -> String {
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

fn pick(filter: Filter) -> Choice {
    let label = capitalised(&value(&filter));
    Choice::Pick(filter, label)
}

/// What `kind`'s page offers, people, repositories and labels from the PRs listed.
pub(super) fn choices(kind: Kind, list: &Listing) -> Vec<Choice> {
    match kind {
        Kind::State => [Filter::State(PrState::Open), Filter::Draft, Filter::State(PrState::Merged), Filter::State(PrState::Closed)]
            .into_iter()
            .map(|f| if f == Filter::Draft { Choice::Pick(f, i18n::t("Draft").into()) } else { pick(f) })
            .collect(),
        Kind::Person => {
            let people = list.values(|i| if i.bot || i.mine() { Vec::new() } else { vec![i.author.clone()] });
            [
                Choice::Pick(Filter::Author(Who::Me), i18n::t("Opened by you").into()),
                Choice::Pick(Filter::Asked, i18n::t("Needs your review").into()),
                Choice::Head(i18n::t("Opened by").into()),
            ]
            .into_iter()
            .chain(people.into_iter().map(|p| Choice::Pick(Filter::Author(Who::Login(p.clone())), p)))
            .chain([Choice::Pick(Filter::Author(Who::Bot), i18n::t("Bots").into())])
            .collect()
        }
        Kind::Repo => {
            let repos = list.values(|i| vec![i.repo.clone()]);
            let mut out = Vec::new();
            for owned in repos.chunk_by(|a, b| owner(a) == owner(b)) {
                let owner = owner(&owned[0]);
                out.push(Choice::Head(owner.into()));
                if owned.len() > 1 {
                    out.push(Choice::Pick(Filter::Owner(owner.into()), i18n::t("All repositories").into()));
                }
                out.extend(owned.iter().map(|r| Choice::Pick(Filter::Repo(r.clone()), r.rsplit('/').next().unwrap_or_default().into())));
            }
            out
        }
        Kind::Label => list.values(|i| i.labels.clone()).into_iter().map(|l| Choice::Pick(Filter::Label(l.clone()), l)).collect(),
        Kind::Checks => [Outcome::Failed, Outcome::Passed, Outcome::Pending].into_iter().map(|o| pick(Filter::Checks(o))).collect(),
        Kind::Review => [Review::None, Review::Required, Review::Approved, Review::ChangesRequested].into_iter().map(|r| pick(Filter::Review(r))).collect(),
        Kind::Updated => [Age::Within(1), Age::Within(7), Age::Over(7), Age::Over(30)].into_iter().map(|a| pick(Filter::Updated(a))).collect(),
        Kind::Size => [Size::Under(100), Size::Under(300), Size::Over(500)].into_iter().map(|s| pick(Filter::Size(s))).collect(),
    }
}

fn owner(repo: &str) -> &str {
    repo.split('/').next().unwrap_or_default()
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
        l.take(vec![("me".into(), Some(Found { items, ..Found::default() }))], 0);
        l
    }

    fn labels(choices: Vec<Choice>) -> Vec<String> {
        choices
            .into_iter()
            .map(|c| match c {
                Choice::Head(h) => format!("# {h}"),
                Choice::Pick(_, label) => label,
            })
            .collect()
    }

    #[test]
    fn repositories_group_under_their_owner_which_is_offered_whole_only_with_several() {
        let got = labels(choices(Kind::Repo, &list(&["me/dots", "acme/web", "acme/app", "acme/app"])));
        assert_eq!(got, ["# acme", "All repositories", "app", "web", "# me", "dots"]);
    }

    #[test]
    fn people_are_the_authors_besides_me_and_bots() {
        let got = labels(choices(Kind::Person, &list(&["a/b", "a/c"])));
        assert_eq!(got, ["Opened by you", "Needs your review", "# Opened by", "p0", "p1", "Bots"]);
    }

    #[test]
    fn a_page_reads_as_a_menu_does() {
        assert_eq!(labels(choices(Kind::State, &list(&[]))), ["Open", "Draft", "Merged", "Closed"]);
        assert_eq!(labels(choices(Kind::Review, &list(&[]))), ["None yet", "Required", "Approved", "Changes requested"]);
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
        let quick = QUICK.map(|(_, label, _)| i18n::t(label));
        i18n::set(i18n::Locale::English);
        assert_eq!(
            said[0],
            "状态 已打开|状态 已合并|状态 已关闭|草稿 是|作者 我|作者 机器人|审查人 我|检查 失败|检查 进行中|检查 通过|审查 尚无|审查 需要审查|审查 已批准|审查 已请求更改|更新时间 今天|更新时间 最近 7 天|更新时间 30 天以前|大小 少于 100 行|大小 超过 500 行|仅看 需要你处理的|仅看 可以合并的|仅看 有冲突的|仅看 有会话的"
        );
        assert_eq!(said[1], "作者 me|仓库 me/open|所有者 me|标签 open|标题包含 open");
        assert_eq!(quick, ["可以合并", "有冲突", "有会话"]);
    }
}
