//! Requests from this Mac's pocketd to list or change this desktop's settings.
use crate::{Event, Outbox};
use serde::{Deserialize, Serialize};
use serde_json::json;

pub(super) const CAP: &str = "desktop-settings.v1";

#[derive(Deserialize, Clone, Copy, Debug, PartialEq, Eq)]
#[serde(rename_all = "lowercase")]
pub enum Op {
    List,
    Set,
    Reset,
}

#[derive(Deserialize, Clone, Debug, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct Request {
    pub id: String,
    pub op: Op,
    #[serde(default)]
    pub key: String,
    #[serde(default)]
    pub value: String,
    #[serde(default)]
    pub by_agent: bool,
}

#[derive(Serialize, Clone, Copy, Debug, PartialEq, Eq)]
#[serde(rename_all = "lowercase")]
pub enum Kind {
    Switch,
    Choice,
    Number,
    Text,
}

#[derive(Serialize, Clone, Copy, Debug, PartialEq, Eq)]
pub struct Range {
    pub min: i32,
    pub max: i32,
    pub step: i32,
    #[serde(skip_serializing_if = "str::is_empty")]
    pub unit: &'static str,
}

/// One setting, its value written as `Request::value` takes it.
#[derive(Serialize, Clone, Debug, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct Setting {
    pub key: &'static str,
    pub section: &'static str,
    pub group: &'static str,
    pub label: &'static str,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub hint: Option<&'static str>,
    pub kind: Kind,
    pub value: String,
    pub default: String,
    #[serde(skip_serializing_if = "Vec::is_empty")]
    pub options: Vec<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub range: Option<Range>,
    #[serde(skip_serializing_if = "std::ops::Not::not")]
    pub user_only: bool,
}

pub(super) fn decode(kind: &str, raw: &str) -> Option<Event> {
    (kind == "setting.request").then(|| serde_json::from_str(raw).ok().map(Event::Setting)).flatten()
}

impl Outbox {
    pub fn setting_result(&self, id: &str, result: Result<Vec<Setting>, String>) {
        let _ = self.0.send(match result {
            Ok(settings) => json!({"type": "setting.result", "id": id, "settings": settings}),
            Err(error) => json!({"type": "setting.result", "id": id, "error": error}),
        });
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::Value;

    #[test]
    fn a_request_reads_as_pocketd_writes_it() {
        let raw = include_str!("../../../../pocketd/internal/proto/testdata/golden/server/setting_request_set.json");
        let Some(Event::Setting(request)) = decode("setting.request", raw) else { panic!("no request") };
        assert_eq!(request, Request { id: "s2".into(), op: Op::Set, key: "scrollback".into(), value: "20000".into(), by_agent: true });
        let raw = include_str!("../../../../pocketd/internal/proto/testdata/golden/server/setting_request_list.json");
        let Some(Event::Setting(request)) = decode("setting.request", raw) else { panic!("no request") };
        assert_eq!((request.op, request.by_agent), (Op::List, false));
    }

    #[test]
    fn an_answer_reads_as_pocketd_takes_it() {
        let (tx, sent) = std::sync::mpsc::channel();
        let out = Outbox::from(tx);
        let range = Some(Range { min: 1000, max: 100_000, step: 1000, unit: " lines" });
        let scrollback = Setting {
            key: "scrollback",
            section: "terminal",
            group: "Shell",
            label: "Scrollback",
            hint: None,
            kind: Kind::Number,
            value: "20000".into(),
            default: "10000".into(),
            options: Vec::new(),
            range,
            user_only: false,
        };
        out.setting_result("s2", Ok(vec![scrollback]));
        out.setting_result("s2", Err("scrollback is a number from 1000 to 100000 in steps of 1000".into()));
        for golden in [
            include_str!("../../../../pocketd/internal/proto/testdata/golden/client/setting_result.json"),
            include_str!("../../../../pocketd/internal/proto/testdata/golden/client/setting_result_error.json"),
        ] {
            assert_eq!(sent.try_recv().unwrap(), serde_json::from_str::<Value>(golden).unwrap());
        }
    }
}
