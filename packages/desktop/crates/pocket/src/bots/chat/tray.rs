//! What waits for a bot or a group that is away, stacked on the box it was written in.

use super::Desktop;
use crate::accounts::Host;
use crate::actions::OpenSettings;
use crate::automations::logic::soon;
use crate::bots::outbox::Away;
use crate::bots::page::small;
use crate::settings::Section;
use crate::settings::accounts::Scope;
use crate::util::now_ms;
use agents::bot_chat::{Waiting, one_line};
use agents::groups::{Group, Member};
use chrono::Local;
use gpui_kit::component::tooltip::Tooltip;
use gpui_kit::prelude::FluentBuilder as _;
use gpui_kit::*;
use theme::*;

/// How far the tray goes under the box: to where the box's round corners meet its sides, as the box is see-through in the dark.
const UNDER: f32 = 3.;
const ROW: f32 = 34.;
/// How many rows show before they scroll.
const ROWS: f32 = 5.;

/// When the `n` messages in the tray go, or what is written if there are none: `what` is whom they wait for, or the time a usage limit ends.
fn until(away: Away, n: usize, what: &str) -> String {
    let count = n.to_string();
    match (away, n) {
        (Away::Offline, 0) => i18n::tf("What you write waits until {} is back.", &[what]),
        (Away::Offline, 1) => i18n::tf("1 message waits until {} is back.", &[what]),
        (Away::Offline, _) => i18n::tf("{} messages wait until {} is back.", &[&count, what]),
        (Away::Paused, 0) => i18n::tf("What you write waits until you resume {}.", &[what]),
        (Away::Paused, 1) => i18n::tf("1 message waits until you resume {}.", &[what]),
        (Away::Paused, _) => i18n::tf("{} messages wait until you resume {}.", &[&count, what]),
        (Away::Limited(_), 0) => i18n::tf("Goes on at {}.", &[what]),
        (Away::Limited(_), 1) => i18n::tf("1 message waits until {}.", &[what]),
        (Away::Limited(_), _) => i18n::tf("{} messages wait until {}.", &[&count, what]),
    }
}

impl Desktop {
    /// The tray of `chat`, `name` its bot's or its group's; none while it takes messages and no bot of the group is at its limit.
    pub(in crate::bots) fn tray(&self, chat: &str, name: &str, cx: &mut Context<Self>) -> Option<Div> {
        if self.is_making(chat) {
            return None;
        }
        let group = self.agents.bots.group(chat);
        let limited: Vec<&Member> = group.into_iter().flat_map(Group::limited).collect();
        let away = self.away(chat).or_else(|| group?.limited_until().map(Away::Limited))?;
        let waits = self.waits_in(chat);
        let what = match away {
            Away::Limited(at) => soon(at, now_ms(), &Local),
            _ if group.is_some() => i18n::t("the group").into(),
            _ => name.into(),
        };
        let is = match away {
            Away::Offline => i18n::tf("{} is offline.", &[name]),
            Away::Paused => i18n::tf("{} is paused.", &[name]),
            Away::Limited(_) if limited.is_empty() => i18n::t("Usage limit reached.").into(),
            Away::Limited(_) => {
                let names: Vec<String> = limited.iter().filter_map(|m| self.bot_named(chat, &m.bot_id)).collect();
                i18n::tf("{} reached the usage limit.", &[&names.join(", ")])
            }
        };
        let strong = HighlightStyle { color: Some(TEXT.into()), font_weight: Some(FontWeight::MEDIUM), ..Default::default() };
        let says = div()
            .flex_1()
            .min_w_0()
            .py(px(6.))
            .line_height(px(18.))
            .text_color(TEXT_2)
            .child(StyledText::new(format!("{is} {}", until(away, waits.len(), &what))).with_highlights([(0..is.len(), strong)]));
        let acts: Vec<Stateful<Div>> = if self.agents.observe_only() {
            Vec::new()
        } else {
            let own = chat.to_string();
            match away {
                Away::Offline => Vec::new(),
                Away::Paused => {
                    let resume = small("talk-resume", ui::Variant::Secondary, i18n::t("Resume"));
                    vec![resume.on_click(cx.listener(move |this, _: &ClickEvent, _, cx| this.resume_chat(&own, cx)))]
                }
                Away::Limited(_) => {
                    let (stop, go) =
                        (small("talk-limit-stop", ui::Variant::Ghost, i18n::t("Stop")), small("talk-limit-go", ui::Variant::Secondary, i18n::t("Try now")));
                    let same = own.clone();
                    let backup = self.lacks_backup(chat, &limited).map(|host| {
                        let add = small("talk-limit-backup", ui::Variant::Ghost, i18n::t("Add a backup model"));
                        add.on_click(cx.listener(move |this, _: &ClickEvent, window, cx| this.show_account_settings(&host, window, cx)))
                    });
                    backup
                        .into_iter()
                        .chain([
                            stop.on_click(cx.listener(move |this, _: &ClickEvent, _, cx| this.stop_talk(&own, cx))),
                            go.on_click(cx.listener(move |this, _: &ClickEvent, _, cx| this.go_on_talk(&same, cx))),
                        ])
                        .collect()
                }
            }
        };
        let folded = self.bots.talks.get(chat).is_some_and(|t| t.folded);
        let own = chat.to_string();
        let fold = (!waits.is_empty()).then(|| {
            let tip = if folded { "Show what waits" } else { "Hide what waits" };
            ui::icon_button_sized("talk-tray-fold", if folded { "chevron-up" } else { "chevron-down" }, 26., TEXT_3)
                .tooltip(move |window, cx| Tooltip::new(i18n::t(tip)).build(window, cx))
                .on_click(cx.listener(move |this, _: &ClickEvent, _, cx| {
                    if let Some(talk) = this.bots.talks.get_mut(&own) {
                        talk.folded = !talk.folded;
                    }
                    cx.notify();
                }))
        });
        let head =
            div().min_h(px(ROW)).pl(px(9.)).flex().items_center().gap(px(8.)).child(icon("clock", 15., TEXT_3)).child(says).children(acts).children(fold);
        let rows = (!folded && !waits.is_empty()).then(|| {
            let rows = waits.iter().enumerate().map(|(i, w)| self.waiting_row(chat, i, w, cx));
            div().id("talk-tray-rows").max_h(px(ROW * ROWS)).overflow_y_scroll().flex().flex_col().children(rows)
        });
        let tray = div()
            .mx(px(12.))
            .mb(px(-UNDER))
            .pt(px(4.))
            .pb(px(UNDER + 4.))
            .px(px(6.))
            .rounded_t(px(20.))
            .bg(FILL_2)
            .border(px(0.5))
            .border_b(px(0.))
            .border_color(SEPARATOR_STRONG)
            .text_size(px(13.));
        Some(tray.child(head).children(rows))
    }

    /// The machine of a bot that waits in `chat`, one of `limited` in a group, and could go on with a backup model if it
    /// had one.
    fn lacks_backup(&self, chat: &str, limited: &[&Member]) -> Option<Host> {
        let bots: Vec<String> = match self.talk_of(chat) {
            Some((bot, _)) => vec![bot.id],
            None => limited.iter().map(|m| m.bot_id.clone()).collect(),
        };
        bots.iter().filter_map(|id| self.agents.bots.get(id)).find_map(|b| {
            let host = hosts::session::untag(&b.id).0.map(str::to_string);
            self.accounts.lacks_backup(&host, &b.provider).then_some(host)
        })
    }

    fn show_account_settings(&mut self, host: &Host, window: &mut Window, cx: &mut Context<Self>) {
        self.settings.update(cx, |s, cx| {
            s.clear_search(window, cx);
            s.accounts_view.scope = Scope::of(host);
        });
        self.show_section(Section::Accounts, cx);
        self.open_settings(&OpenSettings, window, cx);
    }

    fn waiting_row(&self, chat: &str, i: usize, w: &Waiting, cx: &mut Context<Self>) -> Stateful<Div> {
        let images = &w.said.images;
        let thumb =
            images.first().map(|key| img(self.bots.pictures.read(cx).source(key)).size(px(22.)).flex_none().rounded(px(6.)).object_fit(ObjectFit::Cover));
        let text = one_line(&w.said.text);
        let text = match images.len() {
            _ if !text.is_empty() => text,
            1 => i18n::t("1 image").into(),
            n => i18n::tf("{} images", &[&n.to_string()]),
        };
        let does = |key: &str, glyph: &str, tip: &'static str, back: bool, cx: &mut Context<Self>| {
            let (chat, id) = (chat.to_string(), w.id.clone());
            ui::icon_button_sized(SharedString::from(format!("waiting-{key}-{}", w.id)), glyph, 26., TEXT_3)
                .tooltip(move |window, cx| Tooltip::new(i18n::t(tip)).build(window, cx))
                .on_click(cx.listener(move |this, _: &ClickEvent, window, cx| {
                    if let Some(said) = this.take_waiting(&chat, &id, cx).filter(|_| back) {
                        this.bring_back(&chat, said, window, cx);
                    }
                    cx.notify();
                }))
        };
        let can = !self.agents.observe_only();
        div()
            .id(SharedString::from(format!("waiting-{}", w.id)))
            .h(px(ROW))
            .flex_none()
            .pl(px(9.))
            .flex()
            .items_center()
            .gap(px(8.))
            .rounded(px(10.))
            .hover(|s| s.bg(FILL_1))
            .child(div().w(px(15.)).flex_none().text_center().text_size(px(12.)).text_color(TEXT_4).child((i + 1).to_string()))
            .children(w.said.reply.as_ref().map(|_| icon("reply", 13., TEXT_3)))
            .children(thumb)
            .child(div().flex_1().min_w_0().truncate().text_color(TEXT_BODY).child(text))
            .when(can, |d| d.child(does("edit", "pencil", "Edit", true, cx)).child(does("remove", "x", "Remove", false, cx)))
    }
}

#[cfg(test)]
mod tests {
    use super::{Away, until};

    #[test]
    fn the_tray_counts_what_waits_and_says_until_when() {
        assert_eq!(until(Away::Offline, 0, "Scout"), "What you write waits until Scout is back.");
        assert_eq!(until(Away::Offline, 1, "Scout"), "1 message waits until Scout is back.");
        assert_eq!(until(Away::Paused, 2, "the group"), "2 messages wait until you resume the group.");
        let limited = |n| until(Away::Limited(1), n, "Mon 03:00");
        assert_eq!([limited(0), limited(1), limited(2)], ["Goes on at Mon 03:00.", "1 message waits until Mon 03:00.", "2 messages wait until Mon 03:00."]);
    }
}
