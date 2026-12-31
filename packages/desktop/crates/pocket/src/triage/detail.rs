use super::files::middle;
use super::{Triage, TriageEvent};
use crate::desktop::chrome::{drag_area, with_caption};
use crate::git_ui::pull_request::{PrEvent, said};
use gpui_kit::component::tooltip::Tooltip;
use gpui_kit::prelude::FluentBuilder as _;
use gpui_kit::*;
use theme::*;

#[derive(Clone, Copy, Debug, PartialEq)]
pub(super) enum Tab {
    Overview,
    Conversation,
    Files,
}

/// Holds a digit's room until the count is known.
pub(super) fn tab_count(n: String) -> Div {
    div().min_w(px(8.)).text_size(px(12.)).font_weight(FontWeight::NORMAL).text_color(TEXT_3).child(n)
}

impl Triage {
    /// The open PR: beside the list, or over it with a way back.
    pub(super) fn detail_pane(&mut self, beside: bool, window: &mut Window, cx: &mut Context<Self>) -> Div {
        let pane = div().h_full().min_w_0().flex().flex_col();
        let bar = drag_area(div()).h(px(44.)).flex_none().flex().items_center().gap(px(18.)).pl(px(if beside { 20. } else { self.side.pad })).pr(px(12.));
        let Some(url) = self.open_url().map(str::to_string) else {
            return pane.child(with_caption(bar));
        };
        let tab = self.tab(cx);
        let back = (!beside).then(|| {
            ui::icon_button("triage-back", "back").tooltip(|window, cx| Tooltip::new(i18n::t("Back to pull requests")).build(window, cx)).on_click(cx.listener(
                |this, _: &ClickEvent, _, cx| {
                    this.reading = false;
                    cx.notify();
                },
            ))
        });
        let read = self.details.get(&url).filter(|d| d.read).map(|d| d.pr.clone());
        let talk = read.as_deref().map(|pr| said(pr).to_string()).unwrap_or_default();
        let files = self.files.count().or(self.list.open.as_ref().map(|i| i.files as usize)).filter(|n| *n > 0).map(|n| n.to_string());
        let tabs = [(Tab::Overview, "Overview", None), (Tab::Conversation, "Conversation", Some(talk)), (Tab::Files, "Files", files)];
        let tabs = tabs.map(|(t, label, count)| self.detail_tab(t, label, count, tab == t, cx));
        let external = ui::icon_button("triage-open-github", "external")
            .tooltip(|window, cx| Tooltip::new(i18n::t("Open on GitHub")).build(window, cx))
            .on_click(cx.listener(move |this, _: &ClickEvent, _, cx| {
                if let Some(url) = this.open_url() {
                    cx.emit(TriageEvent::OpenUrl(url.to_string()));
                }
            }));
        let bar = bar
            .border_b_1()
            .border_color(SEPARATOR)
            .children((!beside).then(|| self.sidebar_toggle(cx)).flatten())
            .children(back)
            .children(tabs)
            .child(div().ml_auto().flex_none().child(external));
        let body = match tab {
            Tab::Files => self.files_view(cx),
            Tab::Conversation if self.details.get(&url).is_some_and(|d| d.failed) => {
                let retry = self
                    .act("triage-talk-retry", i18n::t("Try again"))
                    .on_click(cx.listener(|this, _: &ClickEvent, window, cx| this.act_on(&PrEvent::Refresh, window, cx)));
                let said = div().text_size(px(13.)).text_color(TEXT_2).child(i18n::t("Couldn't read this pull request from GitHub."));
                middle(div().px(px(20.)).flex().flex_col().items_center().gap(px(12.)).child(said).child(retry))
            }
            Tab::Conversation if read.is_none() => {
                middle(div().flex().items_center().gap(px(8.)).child(spinner("triage-talk-loading", 14., TEXT_3)).child(i18n::t("Loading…")))
            }
            Tab::Overview | Tab::Conversation => div().flex_1().min_h_0().min_w_0().flex().flex_col().child(self.pr.clone()),
        };
        pane.child(with_caption(bar)).child(body).children(self.dock(window, cx))
    }

    fn detail_tab(&self, tab: Tab, label: &'static str, count: Option<String>, on: bool, cx: &mut Context<Self>) -> Stateful<Div> {
        div()
            .id(label)
            .relative()
            .h_full()
            .flex()
            .flex_none()
            .items_center()
            .gap(px(6.))
            .cursor_pointer()
            .text_size(px(13.))
            .font_weight(FontWeight::MEDIUM)
            .text_color(if on { TEXT } else { TEXT_3 })
            .when(!on, |d| d.hover(|s| s.text_color(TEXT_BODY)).active(|s| s.text_color(TEXT)))
            .child(i18n::t(label))
            .children(count.map(tab_count))
            .when(on, |d| d.child(div().absolute().left_0().right_0().bottom(px(-1.)).h(px(2.)).rounded(px(1.)).bg(TEXT)))
            .on_click(cx.listener(move |this, _: &ClickEvent, window, cx| this.show_tab(tab, window, cx)))
    }
}
