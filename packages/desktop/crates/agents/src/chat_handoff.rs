//! A preview belongs to one selection, not to the provider's settings.
//! A deliberately empty edit is different from a missing preview.
use serde::Deserialize;

pub const CAP: &str = "chat-handoff.v1";
pub(crate) const PREVIEW: &str = "context-preview-";

#[derive(Clone, Debug, Default, Deserialize, PartialEq)]
pub struct Preview {
    pub revision: String,
    pub context: String,
    pub account: String,
    #[serde(default)]
    pub resume: bool,
    pub included: usize,
    pub omitted: usize,
    pub clipped: usize,
    #[serde(default)]
    pub redacted: usize,
    #[serde(default)]
    pub excluded: usize,
    pub limit: usize,
}

#[derive(Clone, Debug, Deserialize, PartialEq)]
#[serde(rename_all = "camelCase")]
pub struct Change {
    pub from_provider: String,
    pub to_provider: String,
    pub from: String,
    pub to: String,
    #[serde(default)]
    pub edited: bool,
    #[serde(default)]
    pub resume: bool,
    pub bytes: usize,
}

impl Preview {
    pub fn accepts(&self, body: &str) -> bool {
        !self.revision.is_empty() && body.len() <= self.limit && !body.contains('\0')
    }
}

impl crate::Agents {
    pub fn can_transfer_context(&self, agent: &crate::Summary, provider: &str) -> bool {
        self.owner()
            && agent.chat_only
            && agent.relationship != "subagent"
            && agent.provider != provider
            && crate::providers::get(&agent.provider).is_some()
            && crate::providers::get(provider).is_some()
            && self.agent_can(&agent.id, CAP)
            && self.agent_can(&agent.id, crate::caps::DELIVERY_CAP)
            && agent.provider_session_id.as_deref().is_some_and(|id| !id.is_empty())
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn managed_chats_need_handoff_and_receipts_on_the_machine_running_them() {
        let hello = |scope: &str, caps: &[&str]| crate::Event::Connected {
            scopes: vec![scope.into()],
            caps: caps.iter().map(|c| c.to_string()).collect(),
            version: String::new(),
        };
        let mut live = crate::Agents::default();
        let mut a =
            crate::Summary { id: "a".into(), provider: "claude".into(), chat_only: true, provider_session_id: Some("native".into()), ..Default::default() };
        let caps = [CAP, crate::caps::DELIVERY_CAP];
        assert!(!live.can_transfer_context(&a, "codex"));
        live.apply(hello("observe", &caps));
        assert!(!live.can_transfer_context(&a, "codex"));
        live.apply(hello("owner", &caps));
        for target in crate::providers::IDS {
            assert_eq!(live.can_transfer_context(&a, target), target != "claude");
        }
        assert!(!live.can_transfer_context(&a, "unknown"));
        a.id = "host/a".into();
        assert!(!live.can_transfer_context(&a, "codex"));
        for cap in caps {
            live.apply_from(Some("host"), hello("owner", &[cap]));
            assert!(!live.can_transfer_context(&a, "codex"));
        }
        live.apply_from(Some("host"), hello("owner", &caps));
        assert!(live.can_transfer_context(&a, "codex"));
        a.chat_only = false;
        assert!(!live.can_transfer_context(&a, "codex"));
    }

    #[test]
    fn clearing_the_transfer_is_explicit_and_the_limit_counts_utf8_bytes() {
        let p = Preview { revision: "v1".into(), limit: 4, ..Default::default() };
        assert!(p.accepts(""));
        assert!(p.accepts("aç"));
        assert!(!p.accepts("ação"));
        assert!(!Preview::default().accepts(""));
    }
}
