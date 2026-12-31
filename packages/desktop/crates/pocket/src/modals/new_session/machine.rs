pub(crate) use project::start::{Blocker, blocker};

use super::side::Side;
use super::{NewForm, NewFormEvent};
use crate::agent_cli::Row;
use agents::providers;
use agents::setup::Phase;
use gpui_kit::prelude::FluentBuilder as _;
use gpui_kit::*;
use project::start::Reach;
use theme::*;

pub(crate) struct Machine {
    pub id: String,
    pub glyph: &'static str,
    pub tint: Option<u32>,
    pub name: String,
    pub reach: Reach,
    pub enabled: bool,
    pub direct: bool,
}

impl Machine {
    pub fn lead(&self, size: f32) -> Svg {
        icon(self.glyph, size, self.tint.map_or(TEXT_2.into(), |c| Hsla::from(rgb(c))))
    }
}

fn ghost(id: &'static str, label: &str) -> Stateful<Div> {
    ui::button(id, ui::Variant::Ghost, None, i18n::t(label).to_string()).h(px(26.)).px(px(10.)).text_size(px(12.5))
}

pub(super) fn button(id: &'static str, glyph: Option<&str>, label: String, primary: bool) -> Stateful<Div> {
    ui::button(id, if primary { ui::Variant::Primary } else { ui::Variant::Secondary }, glyph, label).h(px(26.)).px(px(11.)).text_size(px(12.5))
}

/// What the page says of an agent with no CLI on `machine`; the command ends it, so nothing runs into what is typed.
fn install_note(agent: &str, machine: &str, command: &str) -> String {
    if command.is_empty() {
        return i18n::tf("{} isn't installed on {}. Install it there, then check again.", &[agent, machine]);
    }
    i18n::tf("{} isn't installed on {}. To install it, run: {}", &[agent, machine, command])
}

pub(super) fn note(lead: AnyElement, text: String, failed: bool) -> Div {
    div()
        .w_full()
        .max_w(px(600.))
        .mt(px(10.))
        .min_h(px(40.))
        .px(px(13.))
        .py(px(9.))
        .rounded(px(12.))
        .bg(FILL_1)
        .flex()
        .items_center()
        .gap(px(9.))
        .text_size(px(13.))
        .text_color(TEXT_2)
        .child(lead)
        .child(div().flex_1().min_w_0().child(crate::machine_notice::line(text, failed)))
}

impl NewForm {
    pub(super) fn machine_notice(&self, side: &Side, cx: &mut Context<Self>) -> Option<Div> {
        let m = &side.machine;
        if let Some(n) = &side.offline {
            let lead = if n.connecting { spinner("form-connecting", 13., TEXT_3).into_any_element() } else { icon(m.glyph, 15., TEXT_3).into_any_element() };
            let buttons = n.actions.iter().enumerate().map(|(i, a)| {
                let a = *a;
                ui::button(
                    ("form-host-action", i),
                    if i == 0 && n.actions.len() > 1 { ui::Variant::Ghost } else { ui::Variant::Secondary },
                    None,
                    i18n::t(a.label()),
                )
                .h(px(26.))
                .px(px(10.))
                .text_size(px(12.5))
                .on_click(cx.listener(move |_, _: &ClickEvent, _, cx| cx.emit(NewFormEvent::HostAction(a))))
            });
            return Some(
                note(lead, n.text.clone(), n.failed).children(buttons).when(n.connecting, |d| d.child(div().text_color(TEXT_3).child(i18n::t("Connecting…")))),
            );
        }
        if let Some(Blocker::Capability(reason)) = &side.blocker {
            return Some(note(icon("info", 15., TEXT_3).into_any_element(), i18n::t(reason).to_string(), false));
        }
        if let Some(p) = &side.preparation {
            let name = side.project.as_ref().map_or("Project", |p| p.name.as_str());
            match &p.phase {
                Phase::Github(_) => {
                    return Some(
                        note(
                            spinner("form-github-wait", 13., TEXT_3).into_any_element(),
                            i18n::tf("Waiting for gh auth login in {}'s terminal…", &[&m.name]),
                            false,
                        )
                        .child(
                            button("form-github-cancel", None, i18n::t("Cancel").into(), false)
                                .on_click(cx.listener(|_, _: &ClickEvent, _, cx| cx.emit(NewFormEvent::CancelGithub))),
                        ),
                    );
                }
                Phase::Running => {
                    let doing = if p.copy { "Copying {} to {}…" } else { "Cloning {} to {}…" };
                    return Some(
                        note(spinner("form-setup-wait", 13., TEXT_3).into_any_element(), i18n::tf(doing, &[name, &m.name]), false)
                            .child(ghost("form-setup-cancel", "Cancel").on_click(cx.listener(|_, _: &ClickEvent, _, cx| cx.emit(NewFormEvent::CancelSetup)))),
                    );
                }
                Phase::NoAccess => {
                    let repo = project::origin::https_url(&p.origin).trim_start_matches("https://github.com/").trim_end_matches(".git").to_string();
                    let line = note(icon("info", 15., WAITING).into_any_element(), i18n::tf("{} can't read {} on GitHub.", &[&m.name, &repo]), false);
                    return Some(if m.direct {
                        line.child(
                            button("form-cloud-setup-retry", None, i18n::t("Try again").into(), true)
                                .on_click(cx.listener(|_, _: &ClickEvent, _, cx| cx.emit(NewFormEvent::Setup(false)))),
                        )
                    } else {
                        line.child(
                            button("form-setup-change", None, i18n::t("Change…").into(), true)
                                .on_click(cx.listener(|_, _: &ClickEvent, _, cx| cx.emit(NewFormEvent::AddTo))),
                        )
                    });
                }
                Phase::Failed(reason) => {
                    let text = if reason.is_empty() {
                        i18n::tf("Couldn't add {} to {}.", &[name, &m.name])
                    } else {
                        i18n::tf("Couldn't add {} to {}. {}", &[name, &m.name, i18n::t(reason)])
                    };
                    return Some(
                        note(icon("circle-x", 15., FAILED).into_any_element(), text, true)
                            .child(ghost("form-setup-change", "Change…").on_click(cx.listener(|_, _: &ClickEvent, _, cx| cx.emit(NewFormEvent::AddTo))))
                            .child(
                                button("form-setup-retry", None, i18n::t("Try again").into(), false)
                                    .on_click(cx.listener(|_, _: &ClickEvent, _, cx| cx.emit(NewFormEvent::Setup(false)))),
                            ),
                    );
                }
                Phase::Ready(_) if side.blocker.is_none() && p.copy => {
                    return Some(note(
                        ui::seal(15.).into_any_element(),
                        i18n::tf("{} is ready on {}. It can't push until it signs in to GitHub.", &[name, &m.name]),
                        false,
                    ));
                }
                Phase::Ready(_) => {}
            }
        }
        match side.blocker {
            Some(Blocker::Elsewhere) => {
                let name = side.project.as_ref().map_or("Project", |p| p.name.as_str());
                Some(
                    note(m.lead(15.).into_any_element(), i18n::tf("{} isn't on {} yet.", &[name, &m.name]), false).child(
                        button("form-setup", None, i18n::tf("Add to {}…", &[&m.name]), true)
                            .on_click(cx.listener(|_, _: &ClickEvent, _, cx| cx.emit(NewFormEvent::AddTo))),
                    ),
                )
            }
            Some(Blocker::NotInstalled) => {
                let agent = provider_name(&side.agent);
                let command = providers::install_command(&side.agent, side.windows);
                if side.install == Some(Row::Busy) {
                    let text = i18n::tf("Installing {} on {}…", &[agent, &m.name]);
                    return Some(note(spinner("form-agent-installing", 13., TEXT_3).into_any_element(), text, false));
                }
                let failed = side.install == Some(Row::Failed);
                let (lead, text) = if failed {
                    (icon("circle-x", 15., FAILED).into_any_element(), i18n::tf("Couldn't install {} on {}.", &[agent, &m.name]))
                } else {
                    (provider_icon(&side.agent, 15., TEXT).into_any_element(), install_note(agent, &m.name, command))
                };
                // A failed install's output starts with the command, so copying it covers both.
                let copied = if failed { side.install_error.clone().unwrap_or_default() } else { command.to_string() };
                let copy = if failed { "Copy error" } else { "Copy command" };
                Some(
                    note(lead, text, failed)
                        .when(!copied.is_empty(), |d| {
                            d.child(
                                button("form-agent-copy-install", None, i18n::t(copy).into(), false)
                                    .on_click(cx.listener(move |_, _: &ClickEvent, _, cx| cx.write_to_clipboard(ClipboardItem::new_string(copied.clone())))),
                            )
                        })
                        .child(
                            button("form-agent-install-check", None, i18n::t("Check again").into(), side.install.is_none())
                                .on_click(cx.listener(|_, _: &ClickEvent, _, cx| cx.emit(NewFormEvent::CheckInstall))),
                        )
                        .when(side.install.is_some(), |d| {
                            d.child(
                                button("form-agent-install", None, i18n::t(if failed { "Try again" } else { "Install" }).into(), true)
                                    .on_click(cx.listener(|_, _: &ClickEvent, _, cx| cx.emit(NewFormEvent::InstallAgent))),
                            )
                        }),
                )
            }
            Some(Blocker::Agent) if m.direct => Some(
                note(
                    provider_icon(&side.agent, 15., TEXT).into_any_element(),
                    i18n::tf("{} isn't signed in on {}. Sign in on that machine, then check again.", &[provider_name(&side.agent), &m.name]),
                    false,
                )
                .child(
                    button("form-cloud-agent-check", None, i18n::t("Check again").into(), true)
                        .on_click(cx.listener(|_, _: &ClickEvent, _, cx| cx.emit(NewFormEvent::CheckAccounts))),
                ),
            ),
            Some(Blocker::Agent) => Some(
                note(
                    provider_icon(&side.agent, 15., TEXT).into_any_element(),
                    i18n::tf("{} isn't signed in on {}.", &[provider_name(&side.agent), &m.name]),
                    false,
                )
                .child(
                    button("form-agent-signin", None, i18n::tf("Sign in on {}", &[&m.name]), true)
                        .on_click(cx.listener(|_, _: &ClickEvent, _, cx| cx.emit(NewFormEvent::SignInAgent))),
                ),
            ),
            _ => None,
        }
    }
}

#[cfg(test)]
mod tests {
    use super::install_note;

    #[test]
    fn a_missing_cli_is_named_with_how_to_get_it() {
        assert_eq!(
            install_note("Claude Code", "This Mac", "curl -fsSL https://claude.ai/install.sh | bash"),
            "Claude Code isn't installed on This Mac. To install it, run: curl -fsSL https://claude.ai/install.sh | bash"
        );
        assert_eq!(install_note("Cursor", "box", ""), "Cursor isn't installed on box. Install it there, then check again.");
    }
}
