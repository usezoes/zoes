//! The PRs of several branches of one repo in one run of `gh`, where `gh pr view` takes three for each.

use super::{Pr, THREAD_FIELDS, parse, threads};
use serde_json::{Map, Value, json};

/// The most branches to ask about at once: GitHub gives up on a query that takes it over ten seconds.
pub const MOST: usize = 10;

const FIELDS: &str = "number title url state isDraft isCrossRepository reviewDecision mergeable mergeStateStatus headRefOid baseRefName body author{__typename login} createdAt additions deletions \
labels(first:100){nodes{name color}} \
latestReviews(first:100){nodes{author{login} state}} \
reviewRequests(first:100){nodes{requestedReviewer{...on User{login} ...on Bot{login} ...on Mannequin{login} ...on Team{slug:combinedSlug}}}} \
comments(first:100){pageInfo{hasNextPage} nodes{id author{login} body createdAt url}} \
reviews(first:100){pageInfo{hasNextPage} nodes{id author{login} state body submittedAt}} \
commits(first:100){pageInfo{hasNextPage} nodes{commit{oid messageHeadline authoredDate authors(first:1){nodes{name user{login}}}}}} \
head:commits(last:1){nodes{commit{statusCheckRollup{contexts(first:100){pageInfo{hasNextPage} nodes{__typename \
...on CheckRun{name status conclusion startedAt detailsUrl checkSuite{workflowRun{workflow{name}}}} ...on StatusContext{context state targetUrl startedAt:createdAt}}}}}}}";

/// Asks for the newest PR of each of `branches`, in the repo `gh` runs in.
pub fn argv(branches: &[String]) -> Vec<String> {
    let (mut vars, mut asks) = (String::new(), String::new());
    for i in 0..branches.len() {
        vars += &format!(",$b{i}:String!");
        asks += &format!(
            "b{i}:pullRequests(headRefName:$b{i},first:1,orderBy:{{field:CREATED_AT,direction:DESC}}){{nodes{{...pr}}}} \
             o{i}:pullRequests(headRefName:$b{i},states:OPEN,first:2){{nodes{{number}}}} "
        );
    }
    let query = format!(
        "query=query($owner:String!,$name:String!{vars}){{repository(owner:$owner,name:$name){{{asks}}}}} \
         fragment pr on PullRequest{{{FIELDS} reviewThreads(first:100){{nodes{{{THREAD_FIELDS}}}}}}}"
    );
    let mut argv = ["gh", "api", "graphql", "-F", "owner={owner}", "-F", "name={repo}"].map(String::from).to_vec();
    argv.extend(branches.iter().enumerate().flat_map(|(i, b)| ["-f".to_string(), format!("b{i}={b}")]));
    argv.extend(["-f".to_string(), query]);
    argv
}

/// The PR of each of `count` branches that [`argv`] asked about. `None` for one that only `gh pr view` can tell: there is
/// none by the branch's name, it is a fork's, another of the branch's is open, or it has more of something than one page.
pub fn result(json: &str, count: usize) -> Vec<Option<Pr>> {
    let v: Value = serde_json::from_str(json).unwrap_or_default();
    let repo = &v["data"]["repository"];
    (0..count).map(|i| found(&repo[format!("b{i}")]["nodes"][0], &repo[format!("o{i}")]["nodes"])).collect()
}

fn found(node: &Value, open: &Value) -> Option<Pr> {
    let open: Vec<&Value> = open.as_array()?.iter().map(|o| &o["number"]).collect();
    let sure = node["isCrossRepository"] == false && open.iter().all(|n| **n == node["number"]) && !more(node);
    let mut pr = parse(&as_view(node)).filter(|_| sure)?;
    pr.threads = threads(&node["reviewThreads"]["nodes"])?;
    Some(pr)
}

/// Whether a list in `v` goes on past its first page.
fn more(v: &Value) -> bool {
    match v {
        Value::Object(o) => o.get("hasNextPage") == Some(&Value::Bool(true)) || o.values().any(more),
        Value::Array(a) => a.iter().any(more),
        _ => false,
    }
}

/// `node` in the shape `gh pr view --json` prints.
fn as_view(node: &Value) -> Value {
    let list = |v: &Value, each: &dyn Fn(&Value) -> Value| Value::Array(v["nodes"].as_array().into_iter().flatten().map(each).collect());
    let mut view: Map<String, Value> = node.as_object().cloned().unwrap_or_default();
    for key in ["labels", "latestReviews", "comments", "reviews"] {
        view.insert(key.into(), list(&node[key], &Value::clone));
    }
    if node["author"]["__typename"] == "Bot" {
        view["author"]["login"] = format!("app/{}", node["author"]["login"].as_str().unwrap_or_default()).into();
    }
    view.insert("reviewRequests".into(), list(&node["reviewRequests"], &|r| r["requestedReviewer"].clone()));
    let commit = |c: &Value| {
        let (c, by) = (&c["commit"], &c["commit"]["authors"]["nodes"][0]);
        json!({ "oid": c["oid"], "messageHeadline": c["messageHeadline"], "authoredDate": c["authoredDate"], "authors": [{ "login": by["user"]["login"], "name": by["name"] }] })
    };
    view.insert("commits".into(), list(&node["commits"], &commit));
    let check = |c: &Value| {
        let mut c = c.clone();
        c["workflowName"] = c["checkSuite"]["workflowRun"]["workflow"]["name"].clone();
        c
    };
    view.insert("statusCheckRollup".into(), list(&node["head"]["nodes"][0]["commit"]["statusCheckRollup"]["contexts"], &check));
    Value::Object(view)
}

#[cfg(test)]
mod tests {
    use super::super::{Checks, PrState, Review};
    use super::*;

    fn node() -> Value {
        json!({
            "number": 7, "title": "Fix it", "url": "https://github.com/acme/app/pull/7", "state": "OPEN", "isDraft": false, "isCrossRepository": false,
            "author": { "login": "rina" }, "labels": { "nodes": [{ "name": "bug", "color": "ff0000" }] },
            "latestReviews": { "nodes": [{ "author": { "login": "tom" }, "state": "APPROVED" }] },
            "reviewRequests": { "nodes": [{ "requestedReviewer": { "login": "kai" } }, { "requestedReviewer": { "slug": "acme/core" } }] },
            "comments": { "pageInfo": { "hasNextPage": false }, "nodes": [{ "id": "c1", "author": { "login": "tom" }, "body": "Nice" }] },
            "reviews": { "nodes": [] },
            "commits": { "nodes": [{ "commit": { "oid": "abc", "messageHeadline": "Fix it", "authors": { "nodes": [{ "name": "Rina", "user": { "login": "rina" } }] } } }] },
            "head": { "nodes": [{ "commit": { "statusCheckRollup": { "contexts": { "nodes": [
                { "__typename": "CheckRun", "name": "test", "status": "COMPLETED", "conclusion": "FAILURE", "checkSuite": { "workflowRun": { "workflow": { "name": "CI" } } } },
                { "__typename": "CheckRun", "name": "test", "status": "COMPLETED", "conclusion": "SUCCESS", "checkSuite": { "workflowRun": { "workflow": { "name": "Nightly" } } } },
                { "__typename": "StatusContext", "context": "deploy", "state": "PENDING" }
            ] } } } }] },
            "reviewThreads": { "nodes": [{ "id": "t1", "path": "a.rs", "comments": { "nodes": [{ "id": "x", "body": "Why?" }] } }] }
        })
    }

    fn answer(node: Value, open: Value) -> String {
        json!({ "data": { "repository": { "b0": { "nodes": [node] }, "o0": { "nodes": open }, "b1": { "nodes": [] }, "o1": { "nodes": [] } } } }).to_string()
    }

    #[test]
    fn each_branch_is_asked_about_by_name_in_one_run() {
        let got = argv(&["fix/a".into(), "@123".into()]);
        assert_eq!(got[..11], ["gh", "api", "graphql", "-F", "owner={owner}", "-F", "name={repo}", "-f", "b0=fix/a", "-f", "b1=@123"]);
        assert!(got[12].contains("$b1:String!") && got[12].contains("b1:pullRequests(headRefName:$b1"));
    }

    #[test]
    fn a_pr_reads_as_gh_pr_view_tells_it_with_its_threads() {
        let got = result(&answer(node(), json!([{ "number": 7 }])), 2);
        let pr = got[0].as_ref().unwrap();
        assert_eq!((pr.number, pr.state, pr.author.as_str(), pr.commits[0].author.as_str()), (7, PrState::Open, "rina", "rina"));
        assert_eq!(pr.checks, Checks { passed: 1, failed: 1, pending: 1, skipped: 0 });
        assert_eq!((pr.reviews.as_slice(), pr.requested.as_slice()), (&[("tom".into(), Review::Approved)][..], &["kai".to_string(), "acme/core".into()][..]));
        assert_eq!((pr.notes.len(), pr.threads[0].comments[0].body.as_str(), pr.labels[0].color), (1, "Why?", 0xff0000));
        assert!(got[1].is_none(), "a branch with none by its name is asked about on its own");
    }

    #[test]
    fn an_app_that_opened_one_is_named_as_gh_pr_view_names_it() {
        let mut n = node();
        n["author"] = json!({ "__typename": "Bot", "login": "dependabot" });
        assert_eq!(result(&answer(n, json!([])), 1)[0].as_ref().map(|pr| pr.author.as_str()), Some("app/dependabot"));
    }

    #[test]
    fn what_one_page_cant_tell_for_sure_is_left_to_gh_pr_view() {
        let with = |key: &str, v: Value| {
            let mut n = node();
            n[key] = v;
            n
        };
        let one = |n: Value, open: Value| result(&answer(n, open), 1).remove(0);
        assert!(one(with("isCrossRepository", true.into()), json!([])).is_none());
        assert!(one(with("state", "CLOSED".into()), json!([{ "number": 5 }])).is_none(), "an older one of the branch is still open");
        assert!(one(with("comments", json!({ "pageInfo": { "hasNextPage": true }, "nodes": [] })), json!([])).is_none());
        assert_eq!(result("gh: rate limited", 2), [None, None]);
    }
}
