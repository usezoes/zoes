use super::dialog::Dialog;
use super::logic::{When, when_text};
use super::panel::{boxed, empty};
use crate::automations::glyph::glyph;
use crate::automations::logic::{fallback_name, stamp};
use crate::desktop::Desktop;
use crate::util::now_ms;
use agents::automations::{Automation, AutomationDraft, Run, RunStatus, Schedule};
use agents::bots::Bot;
use agents::groups::Group;
use chrono::Local;
use gpui_kit::prelude::FluentBuilder as _;
use gpui_kit::*;
use theme::*;

/// How many of an automation's runs its dialog lists.
const RUNS: usize = 5;

impl Desktop {
    pub(super) fn bot_automations_page(&self, bot: &Bot, cx: &mut Context<Self>) -> AnyElement {
        let list: Vec<Automation> = self.agents.bots.automations(&bot.id).cloned().collect();
        let new = self.new_automation_button(&bot.id, cx);
        let kept = self.follow_ups_group(bot, cx);
        if list.is_empty() && kept.is_none() {
            let hint = i18n::tf("Tell {} what to do and when, or set it up here. It can also start on a pull request or a webhook.", &[&bot.name]);
            return div().h_full().flex().flex_col().child(new).child(empty("bolt", "No automations yet", hint).flex_1()).into_any_element();
        }
        let rows: Vec<AnyElement> = list.iter().enumerate().map(|(i, a)| self.automation_row(i, a, &bot.id, &bot.access, cx)).collect();
        let hint = div().px(px(4.)).text_size(px(12.)).text_color(TEXT_3).child(i18n::t("Each run reports in the main chat."));
        let scheduled = (!rows.is_empty()).then(|| boxed(rows));
        let hint = scheduled.is_some().then_some(hint);
        div().flex().flex_col().gap(px(10.)).children(kept.map(|k| k.mb(px(6.)))).child(new).children(scheduled).children(hint).into_any_element()
    }

    pub(super) fn group_automations(&self, g: &Group, cx: &mut Context<Self>) -> AnyElement {
        let rows: Vec<AnyElement> = self.agents.bots.automations(&g.id).enumerate().map(|(i, a)| self.automation_row(i, a, &g.id, "", cx)).collect();
        let page = div().pt(px(12.)).flex().flex_col().gap(px(10.)).child(self.new_automation_button(&g.id, cx));
        let lead = self.bot_named(&g.id, &g.lead).unwrap_or_default();
        if rows.is_empty() {
            let hint = i18n::tf("Tell {} what to do and when, or set it up here. As the lead, it can hand out the work.", &[&lead]);
            return page.child(empty("bolt", "No automations yet", hint).pt(px(120.))).into_any_element();
        }
        let hint = match lead.as_str() {
            "" => i18n::t("Nobody is left to run these.").to_string(),
            lead => i18n::tf("Each run is a message here that {}, the lead, takes.", &[lead]),
        };
        page.child(boxed(rows)).child(div().px(px(4.)).text_size(px(12.)).text_color(TEXT_3).child(hint)).into_any_element()
    }

    fn new_automation_button(&self, of: &str, cx: &mut Context<Self>) -> Div {
        let of = of.to_string();
        let new = ui::button("bot-auto-new", ui::Variant::Secondary, Some("plus"), i18n::t("New automation"))
            .h(px(28.))
            .rounded(px(14.))
            .text_size(px(12.5))
            .on_click(cx.listener(move |this, _: &ClickEvent, window, cx| this.open_automation_dialog(&of, None, window, cx)));
        div().flex().flex_none().child(new)
    }

    fn automation_row(&self, i: usize, a: &Automation, of: &str, access: &str, cx: &mut Context<Self>) -> AnyElement {
        let last = self.agents.bots.runs(&a.id).next().map(|r| r.status);
        let late = match last {
            Some(RunStatus::Failed) => Some(("last run failed", FAILED_TEXT)),
            Some(RunStatus::Running | RunStatus::Pending) => Some(("working now", WORKING)),
            _ if check_waits(a, access) => Some(("needs your OK", WAITING)),
            _ => None,
        };
        let (open, id, key, on) = ((of.to_string(), a.id.clone()), a.id.clone(), of.to_string(), a.enabled);
        let when = div()
            .flex()
            .gap(px(4.))
            .text_size(px(11.5))
            .text_color(TEXT_3)
            .child(when_text(&a.schedule))
            .children(late.map(|(text, ink)| div().text_color(ink).child(format!("· {}", i18n::t(text)))));
        let body = div()
            .id(("bot-auto", i))
            .flex_1()
            .min_w_0()
            .pl(px(12.))
            .py(px(9.))
            .flex()
            .items_center()
            .gap(px(11.))
            .cursor_pointer()
            .child(icon(When::of(&a.schedule).0.icon(), 15., TEXT_2))
            .child(
                div()
                    .flex_1()
                    .min_w_0()
                    .flex()
                    .flex_col()
                    .gap(px(2.))
                    .child(div().truncate().text_size(px(13.)).font_weight(FontWeight::MEDIUM).text_color(if on { TEXT } else { TEXT_3 }).child(a.name.clone()))
                    .child(when),
            )
            .on_click(cx.listener(move |this, _: &ClickEvent, window, cx| this.open_automation_dialog(&open.0, Some(&open.1), window, cx)));
        let switch = div().id(("bot-auto-switch", i)).px(px(12.)).py(px(9.)).cursor_pointer().child(ui::toggle(("bot-auto-toggle", i), on)).on_click(
            cx.listener(move |this, _: &ClickEvent, _, cx| {
                if let Some(outbox) = this.outbox.of_agent(&key) {
                    outbox.automation_enable(&id, !on);
                }
                cx.notify();
            }),
        );
        div().flex().items_center().child(body).child(switch).into_any_element()
    }

    /// No `id` opens a blank one.
    fn open_automation_dialog(&mut self, of: &str, id: Option<&str>, window: &mut Window, cx: &mut Context<Self>) {
        let was = id.and_then(|id| self.agents.bots.automations(of).find(|a| a.id == id)).cloned();
        let start = Schedule::Days { days: vec![1, 2, 3, 4, 5], time: crate::automations::logic::DEFAULT_TIME.into() };
        let (when, time) = When::of(was.as_ref().map_or(&start, |a| &a.schedule));
        let check = was.as_ref().map(|a| a.check.clone()).unwrap_or_default();
        self.open_bot_dialog(Dialog::Automation { of: of.to_string(), was: was.map(Box::new), when, error: None }, window, cx);
        self.bots.fields.time.update(cx, |s, cx| s.set_value(time, window, cx));
        self.bots.fields.check.update(cx, |s, cx| s.set_value(check, window, cx));
    }

    /// Saves the automation in the dialog; what stands in its way otherwise.
    pub(super) fn save_bot_automation(&self, of: &str, was: Option<&Automation>, when: &When, cx: &App) -> Result<(), String> {
        let fields = &self.bots.fields;
        let (name, prompt) = (fields.name.read(cx).value().trim().to_string(), fields.text.read(cx).value().trim().to_string());
        let group = self.agents.bots.group(of);
        let runs_it = self.agents.bots.get(group.map_or(of, |g| &g.lead));
        let provider = runs_it.map(|b| &b.provider).or(was.map(|a| &a.provider)).cloned().unwrap_or_default();
        let bare = hosts::session::untag(of).1.to_string();
        let (group_id, bot_id) = if group.is_some() { (bare, String::new()) } else { (String::new(), bare) };
        let schedule = when.schedule(&fields.time.read(cx).value());
        let zoned = matches!(schedule, Schedule::Days { .. });
        let draft = AutomationDraft {
            id: was.map(|a| a.id.clone()),
            name: if name.is_empty() { fallback_name(&prompt) } else { name },
            prompt,
            provider,
            folder: String::new(),
            schedule,
            enabled: was.is_none_or(|a| a.enabled),
            access: String::new(),
            new_worktree: false,
            base: String::new(),
            model: String::new(),
            effort: String::new(),
            time_zone: was.filter(|_| zoned).map(|a| a.time_zone.clone()).unwrap_or_default(),
            bot_id,
            group_id,
            check: check_to_save(&fields.check.read(cx).value(), was, when),
        };
        if let Some(problem) = draft.problem() {
            return Err(i18n::t(problem).to_string());
        }
        let outbox = self.outbox.of_agent(of).ok_or_else(|| i18n::tf("{} is offline", &[&self.bot_host_name(of)]))?;
        outbox.automation_save(draft);
        Ok(())
    }

    /// An automation's last runs, each opening the chat it reports in.
    pub(super) fn automation_runs(&self, id: &str, cx: &mut Context<Self>) -> Option<Div> {
        let runs: Vec<Run> = self.agents.bots.runs(id).take(RUNS).cloned().collect();
        let now = now_ms();
        let rows: Vec<AnyElement> = runs
            .into_iter()
            .enumerate()
            .map(|(i, r)| {
                let thread = self.agents.get(&r.agent_id).map(|a| (a.id.clone(), crate::status::title(a)));
                let row = div()
                    .id(("bot-run", i))
                    .h(px(36.))
                    .px(px(12.))
                    .flex()
                    .items_center()
                    .gap(px(10.))
                    .child(div().w(px(16.)).flex().justify_center().child(glyph(r.status, 14., ("bot-run-mark", i))))
                    .child(div().flex_none().text_size(px(13.)).child(stamp(r.started_at, now, &Local)))
                    .child(div().flex_1());
                match thread {
                    Some((id, title)) => row
                        .cursor_pointer()
                        .hover(|s| s.bg(FILL_1))
                        .child(div().min_w_0().truncate().text_size(px(12.5)).text_color(TEXT_3).child(title))
                        .child(icon("chevron-right", 13., TEXT_4))
                        .on_click(cx.listener(move |this, _: &ClickEvent, window, cx| {
                            this.close_overlay(window, cx);
                            _ = this.open_bot_session(&id, window, cx);
                        })),
                    None => row.when(!r.why.is_empty(), |d| d.child(div().min_w_0().truncate().text_size(px(12.)).text_color(TEXT_3).child(r.why.clone()))),
                }
                .into_any_element()
            })
            .collect();
        (!rows.is_empty()).then(|| boxed(rows))
    }
}

/// Whether `a` can't run until the user agrees to its check, which a bot with this `access` wrote.
pub(super) fn check_waits(a: &Automation, access: &str) -> bool {
    !a.check.is_empty() && !a.check_approved && access != "full"
}

/// The check to save as `typed`; `None`, which leaves it out for an older pocketd, when there is none to set or clear.
fn check_to_save(typed: &str, was: Option<&Automation>, when: &When) -> Option<String> {
    let typed = typed.trim();
    (when.clocked() && (!typed.is_empty() || was.is_some_and(|a| !a.check.is_empty()))).then(|| typed.to_string())
}

#[cfg(test)]
mod tests {
    use super::{When, check_to_save, check_waits};
    use agents::automations::Automation;
    use serde_json::json;

    fn checked(check: &str, approved: bool) -> Automation {
        let auto = json!({"id": "a", "name": "n", "prompt": "p", "provider": "claude", "folder": "", "schedule": {"kind": "interval", "everyMin": 60},
            "enabled": true, "nextRunAt": 0, "check": check, "checkApproved": approved});
        serde_json::from_value(auto).unwrap()
    }

    #[test]
    fn a_check_the_bot_wrote_waits_for_the_user_unless_it_may_do_anything() {
        assert!(check_waits(&checked("ls", false), "edits"));
        assert!(!check_waits(&checked("ls", false), "full") && !check_waits(&checked("ls", true), "edits") && !check_waits(&checked("", false), "edits"));
    }

    #[test]
    fn a_check_is_sent_only_by_the_clock_and_when_there_is_one_to_set_or_clear() {
        let had = checked("ls", true);
        assert_eq!(check_to_save(" gh pr list ", None, &When::Hourly).as_deref(), Some("gh pr list"));
        assert_eq!(check_to_save("", Some(&had), &When::Hourly).as_deref(), Some(""));
        assert_eq!([check_to_save(" ", None, &When::Hourly), check_to_save("ls", Some(&had), &When::Webhook)], [None, None]);
    }
}
