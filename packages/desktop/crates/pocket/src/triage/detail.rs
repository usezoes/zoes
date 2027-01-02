use super::files::middle;
use super::{Triage, TriageEvent};
use crate::desktop::chrome::{drag_area, with_caption};
use crate::git_ui::pull_request::{INSET, PrEvent, READABLE, checks_badge, said, status_label};
use crate::terminal_view::context::thousands;
use crate::util::{ago_long, now_ms};
use git::github::{Pr, PrState, base_branch};
use git::triage::Item;
use gpui_kit::component::tooltip::Tooltip;
use gpui_kit::prelude::FluentBuilder as _;
use gpui_kit::*;
use theme::*;

#[derive(Clone, Copy, Debug, PartialEq)]
pub(super) enum Tab {
    Overview,
    Conversation,
    Files,
    Checks,
}

pub(super) fn state(state: PrState, draft: bool) -> (&'static str, &'static str, Token) {
    let (glyph, _, tone) = status_label(state, draft);
    (glyph, crate::git_ui::pull_requests::word(state, draft), tone)
}

pub(super) fn label(name: &str, color: u32) -> Div {
    div()
        .min_w_0()
        .max_w_full()
        .h(px(20.))
        .px(px(6.))
        .flex()
        .items_center()
        .gap(px(4.))
        .rounded(px(7.))
        .bg(FILL_2)
        .text_size(px(11.))
        .text_color(TEXT_BODY)
        .child(div().size(px(7.)).flex_none().rounded_full().bg(rgb(color)).shadow(vec![ui::ring(SEPARATOR_STRONG, 1.)]))
        .child(div().min_w_0().truncate().child(name.to_string()))
}

fn count(n: usize) -> AnyElement {
    div()
        .h(px(18.))
        .px(px(6.))
        .flex()
        .items_center()
        .rounded(px(6.))
        .bg(FILL_2)
        .text_size(px(11.))
        .font_weight(FontWeight::NORMAL)
        .child(n.to_string())
        .into_any_element()
}

impl Triage {
    pub(super) fn detail_pane(&mut self, beside: bool, window: &Window, cx: &mut Context<Self>) -> Div {
        let pane = div().h_full().min_w_0().flex().flex_col();
        let Some((item, detail)) = self.list.open.as_ref().and_then(|i| Some((i, self.details.get(&i.url)?))) else {
            return pane.child(with_caption(drag_area(div()).h(px(44.)).flex().justify_end()));
        };
        let tab = self.tab(cx);
        let pr = &detail.pr;
        let talk = detail.read.then(|| count(said(pr)));
        let files = self.files.count().unwrap_or(item.files as usize);
        let tabs = [
            (Tab::Overview, "Overview", None),
            (Tab::Conversation, "Conversation", talk),
            (Tab::Files, "Files", (files > 0).then(|| count(files))),
            (Tab::Checks, "Checks", checks_badge(pr.checks)),
        ];
        let tabs = tabs.map(|(t, label, tail)| self.detail_tab(t, label, tail, tab == t, cx));
        let width = self.side.page - self.list_width().unwrap_or_default();
        let compact = width < 710. || !beside;
        let (facts, actions) = self.pr.update(cx, |p, cx| (p.page_facts(cx), p.page_acts(cx)));
        let nav = div()
            .mt(px(8.))
            .flex()
            .flex_wrap_reverse()
            .items_center()
            .gap(px(8.))
            .child(div().id("triage-tabs").flex().min_w_0().overflow_x_scroll().gap(px(if compact { 14. } else { 22. })).children(tabs))
            .children(actions);
        let labels = (!pr.labels.is_empty()).then(|| {
            div()
                .id("triage-labels")
                .mt(px(10.))
                .flex()
                .overflow_x_scroll()
                .gap(px(6.))
                .children(pr.labels.iter().map(|l| label(&l.name, l.color).flex_none().h(px(22.)).px(px(8.)).gap(px(6.)).text_size(px(12.))))
        });
        let heading = self.heading(pr, beside, compact, width, window, cx);
        let header = div()
            .w_full()
            .max_w(px(READABLE + 2. * INSET))
            .mx_auto()
            .px(px(INSET))
            .flex()
            .flex_col()
            .child(heading)
            .child(self.byline(item, pr, cx))
            .children(labels)
            .children(facts)
            .child(nav);
        let body = match tab {
            Tab::Files => self.files_view(cx),
            Tab::Conversation | Tab::Checks if detail.failed => {
                let retry = self
                    .act("triage-talk-retry", i18n::t("Try again"))
                    .on_click(cx.listener(|this, _: &ClickEvent, window, cx| this.act_on(&PrEvent::Refresh, window, cx)));
                let said = div().text_size(px(13.)).text_color(TEXT_2).child(i18n::t("Couldn't read this pull request from GitHub."));
                middle(div().px(px(20.)).flex().flex_col().items_center().gap(px(12.)).child(said).child(retry))
            }
            Tab::Conversation | Tab::Checks if !detail.read => {
                middle(div().flex().items_center().gap(px(8.)).child(spinner("triage-talk-loading", 14., TEXT_3)).child(i18n::t("Loading…")))
            }
            Tab::Overview | Tab::Conversation | Tab::Checks => {
                let body = crate::region::cached(&self.pr, StyleRefinement::default().flex_1().min_h_0());
                div().flex_1().min_h_0().min_w_0().flex().flex_col().child(body)
            }
        };
        pane.child(div().flex_none().border_b_1().border_color(SEPARATOR).child(header)).child(body)
    }

    fn heading(&self, pr: &Pr, beside: bool, compact: bool, width: f32, window: &Window, cx: &mut Context<Self>) -> Div {
        let back = (!beside).then(|| {
            ui::icon_button("triage-back", "back").tooltip(|window, cx| Tooltip::new(i18n::t("Back to pull requests")).build(window, cx)).on_click(cx.listener(
                |this, _: &ClickEvent, _, cx| {
                    this.reading = false;
                    cx.notify();
                },
            ))
        });
        let mut room = (width - 2. * INSET).min(READABLE);
        let tools_gap = 16.;
        let button_gap = 4.;
        let send = (!self.side.observe_only && self.side.project.is_some()).then(|| {
            let label = i18n::t("Send to agent");
            let mut run = window.text_style().to_run(label.len());
            run.font.weight = FontWeight::SEMIBOLD;
            let padding = 14.;
            let icon_and_gap = 14. + 7.;
            let send_width = padding * 2. + icon_and_gap + f32::from(window.text_system().shape_line(label.into(), px(13.), &[run], None).width().ceil());
            if !compact {
                room -= send_width + 6. + button_gap;
            }
            ui::button("triage-send", ui::Variant::Primary, Some("agent"), label)
                .h(px(34.))
                .shadow(Vec::new())
                .px(px(padding))
                .rounded(px(9.))
                .mr(px(6.))
                .on_click(cx.listener(|_, _: &ClickEvent, _, cx| cx.emit(TriageEvent::NewSession)))
        });
        let external = ui::icon_button("triage-open-github", "external")
            .tooltip(|window, cx| Tooltip::new(i18n::t("Open on GitHub")).build(window, cx))
            .on_click(cx.listener(|this, _: &ClickEvent, _, cx| {
                if let Some(url) = this.open_url() {
                    cx.emit(TriageEvent::OpenUrl(url.to_string()));
                }
            }));
        let copy = ui::icon_button("triage-copy", "copy").tooltip(|window, cx| Tooltip::new(i18n::t("Copy link")).build(window, cx)).on_click(cx.listener(
            |this, _: &ClickEvent, _, cx| {
                if let Some(url) = this.open_url() {
                    this.pr.update(cx, |p, cx| p.copy_link(url.to_owned(), cx));
                }
            },
        ));
        if !compact {
            room -= tools_gap + 2. * 28. + button_gap;
        }
        let tools = div().ml_auto().flex().flex_none().items_center().gap(px(button_gap)).children(send).child(external).child(copy);
        let (glyph, name, tone) = state(pr.state, pr.draft);
        let tip = self.pr.read(cx).frame.page.as_ref().and_then(|p| p.standing.as_ref()).map(|(s, _)| s.clone());
        let badge = div()
            .id("triage-state")
            .h(px(24.))
            .px(px(9.))
            .flex()
            .flex_none()
            .items_center()
            .gap(px(5.))
            .rounded_full()
            .bg(Hsla::from(tone).opacity(0.1))
            .text_color(tone)
            .text_size(px(12.))
            .font_weight(FontWeight::MEDIUM)
            .child(icon(glyph, 13., tone))
            .child(name)
            .when_some(tip, |d, tip| d.tooltip(move |window, cx| Tooltip::new(tip.clone()).build(window, cx)));
        let full = format!("{} #{}", pr.title, pr.number);
        let tail = div()
            .flex()
            .flex_none()
            .items_center()
            .gap(px(7.))
            .font_weight(FontWeight::MEDIUM)
            .text_color(TEXT_2)
            .child(format!("#{}", pr.number))
            .child(badge);
        let size = px(if compact { 20. } else { 24. });
        let mut run = window.text_style().to_run(pr.title.len());
        run.font.weight = FontWeight::SEMIBOLD;
        let lines = window.text_system().shape_text(pr.title.clone().into(), size, &[run], Some(px(room.floor() - 2.)), None).unwrap_or_default();
        let last = lines.first().and_then(|line| {
            let wrap = line.wrap_boundaries().iter().take(2).next_back()?;
            Some(line.unwrapped_layout.runs[wrap.run_ix].glyphs[wrap.glyph_ix].index)
        });
        let (head, end) = pr.title.split_at(last.unwrap_or_default());
        let title = div()
            .id("triage-title")
            .min_w_0()
            .when(!compact, |d| d.flex_1())
            .flex()
            .flex_col()
            .text_size(size)
            .line_height(px(if compact { 25. } else { 30. }))
            .font_weight(FontWeight::SEMIBOLD)
            .text_color(TEXT)
            .when(!head.is_empty(), |d| d.child(div().child(head.trim_end().to_string())))
            .child(
                div()
                    .flex()
                    .items_center()
                    .gap(px(7.))
                    .when(lines.first().is_some_and(|l| l.wrap_boundaries().len() < 2), |d| d.flex_wrap())
                    .child(div().min_w_0().truncate().child(end.trim_start().to_string()))
                    .child(tail),
            )
            .tooltip(move |window, cx| Tooltip::new(full.clone()).build(window, cx));
        let top = drag_area(div())
            .flex()
            .gap(px(8.))
            .when(!beside, |d| d.pl(px((self.side.pad - INSET).max(0.))))
            .children((!beside).then(|| self.sidebar_toggle(cx)).flatten())
            .children(back);
        if compact {
            div().child(with_caption(top.h(px(50.)).items_center().child(tools))).child(title)
        } else {
            with_caption(top.pt(px(22.)).items_start().gap(px(tools_gap)).child(title).child(tools))
        }
    }

    fn byline(&self, item: &Item, pr: &Pr, cx: &mut Context<Self>) -> Div {
        let author = div()
            .min_w_0()
            .flex()
            .items_center()
            .gap(px(6.))
            .child(self.pr.read(cx).face(&pr.author, 18.))
            .child(div().min_w_0().truncate().text_color(TEXT_BODY).font_weight(FontWeight::MEDIUM).child(pr.author.clone()))
            .child(div().ml(px(5.)).flex_none().child(i18n::tf("updated {}", &[&ago_long(item.updated as i64, now_ms())])));
        let head = item.branch.clone();
        let branch = div()
            .id("pr-branch")
            .h(px(24.))
            .px(px(8.))
            .flex()
            .min_w_0()
            .flex_shrink(100.)
            .items_center()
            .gap(px(6.))
            .font_family(MONO)
            .text_size(px(12.))
            .text_color(TEXT_2)
            .bg(FILL_1)
            .rounded(px(6.))
            .cursor_pointer()
            .hover(|d| d.bg(FILL_2))
            .active(|d| d.bg(FILL_3))
            .child(div().min_w_0().truncate().text_ellipsis_middle().child(head.clone()))
            .child(icon("arrow-right", 12., TEXT_3))
            .child(div().min_w_0().truncate().child(base_branch(&pr.base).to_string()))
            .tooltip(|window, cx| Tooltip::new(i18n::t("Copy branch name")).build(window, cx))
            .on_click(cx.listener(move |this, _: &ClickEvent, _, cx| {
                this.pr.update(cx, |p, cx| p.copy_branch(&head, cx));
            }));
        let changes = div()
            .flex()
            .flex_none()
            .gap(px(7.))
            .child(div().text_color(SUCCESS_TEXT).child(format!("+{}", thousands(pr.additions.into()))))
            .child(div().text_color(FAILED_TEXT).child(format!("−{}", thousands(pr.deletions.into()))));
        div()
            .mt(px(12.))
            .flex()
            .items_center()
            .gap(px(14.))
            .text_size(px(13.))
            .text_color(TEXT_3)
            .whitespace_nowrap()
            .child(author)
            .child(branch)
            .child(changes)
    }

    fn detail_tab(&self, tab: Tab, label: &'static str, tail: Option<AnyElement>, on: bool, cx: &mut Context<Self>) -> Stateful<Div> {
        div()
            .id(label)
            .relative()
            .h(px(42.))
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
            .children(tail)
            .when(on, |d| d.child(div().absolute().left_0().right_0().bottom_0().h(px(2.)).rounded(px(1.)).bg(TEXT)))
            .on_click(cx.listener(move |this, _: &ClickEvent, window, cx| this.show_tab(tab, window, cx)))
    }
}
