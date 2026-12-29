//! The pull requests a bot's or a group's threads opened.

use super::logic::{Row, sectioned};
use super::panel::empty;
use super::threads::section_head;
use super::work::relist;
use crate::desktop::Desktop;
use crate::git_ui::pull_requests::{Unlisted, detail, glyph, outcome};
use crate::util::{ago, now_ms};
use git::github::{Pr, PrState};
use gpui_kit::component::scroll::ScrollableElement as _;
use gpui_kit::component::tooltip::Tooltip;
use gpui_kit::*;
use std::collections::HashSet;
use std::sync::Arc;
use theme::*;

#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash)]
enum Section {
    Open,
    Past,
}

impl Section {
    const ALL: [Section; 2] = [Section::Open, Section::Past];

    fn of(pr: &Pr) -> Self {
        if pr.state == PrState::Open { Section::Open } else { Section::Past }
    }

    fn id(self) -> &'static str {
        match self {
            Section::Open => "prs-open",
            Section::Past => "prs-past",
        }
    }

    fn name(self) -> &'static str {
        match self {
            Section::Open => "Open",
            Section::Past => "Merged and closed",
        }
    }
}

struct Listed {
    pr: Arc<Pr>,
    thread: String,
    /// The thread's title.
    of: String,
}

pub(super) struct Prs {
    folded: HashSet<Section>,
    listed: Vec<Listed>,
    rows: Vec<Row<Section>>,
    list: ListState,
}

impl Default for Prs {
    fn default() -> Self {
        Self { folded: HashSet::new(), listed: Vec::new(), rows: Vec::new(), list: ListState::new(0, ListAlignment::Top, px(400.)) }
    }
}

impl Prs {
    fn show(&mut self, listed: Vec<Listed>) {
        self.listed = listed;
        let groups: Vec<Section> = self.listed.iter().map(|l| Section::of(&l.pr)).collect();
        let rows = sectioned(&Section::ALL, &groups, &self.folded);
        if rows != self.rows {
            relist(&self.list, &self.rows, &rows);
            self.rows = rows;
        }
    }
}

fn reading() -> Div {
    div().flex().items_center().justify_center().text_size(px(12.)).text_color(TEXT_3).child(i18n::t("Reading…"))
}

/// `text` whole over what cuts it short, on as many lines as it takes.
fn whole(text: String) -> impl Fn(&mut Window, &mut App) -> AnyView {
    let text = SharedString::from(text);
    move |window, cx| {
        let text = text.clone();
        Tooltip::element(move |_, _| div().max_w(px(360.)).child(text.clone())).build(window, cx)
    }
}

impl Desktop {
    pub(super) fn prs_beside(&mut self, cx: &mut Context<Self>) -> AnyElement {
        let threads = self.threads_beside();
        let tree = |t: &super::logic::ThreadNow| t.session.map(|a| a.tree.clone());
        let listed: Vec<Listed> =
            threads.iter().filter_map(|t| Some(Listed { pr: self.prs.handle(&tree(t)?)?, thread: t.thread.id.clone(), of: t.title() })).collect();
        let trees: Vec<String> = threads.iter().filter_map(tree).collect();
        let why = self.prs.unlisted(trees.iter().map(String::as_str));
        if listed.is_empty() {
            return self.no_prs(why);
        }
        self.bots.prs.show(listed);
        let state = self.bots.prs.list.clone();
        let rows = list(state.clone(), cx.processor(|this, ix, _, cx| this.pr_list_row(ix, cx))).size_full().pb(px(14.));
        let rows = div().relative().flex_1().min_h_0().child(rows).vertical_scrollbar(&state);
        let more = (why == Unlisted::Reading).then(|| reading().flex_none().h(px(32.)));
        div().flex_1().min_h_0().flex().flex_col().child(rows).children(more).into_any_element()
    }

    fn no_prs(&self, why: Unlisted) -> AnyElement {
        let blank = match why {
            Unlisted::Reading => reading(),
            Unlisted::Blocked(hint) => empty("pull-request", "Can't read pull requests", hint),
            Unlisted::None => {
                let name = self.group_shown().map(|g| self.group_name(g)).or_else(|| self.bot_shown().map(|b| b.name.clone())).unwrap_or_default();
                empty("pull-request", "No pull requests yet", i18n::tf("The ones {} opens show up here.", &[&name]))
            }
        };
        blank.flex_1().into_any_element()
    }

    fn pr_list_row(&self, ix: usize, cx: &mut Context<Self>) -> AnyElement {
        let prs = &self.bots.prs;
        let row = match prs.rows.get(ix) {
            Some(Row::Head(group, held)) => self.pr_section(*group, *held, cx),
            Some(Row::Item(i)) => div().pb(px(2.)).children(prs.listed.get(*i).map(|l| self.pr_row(*i, l, cx))),
            None => return Empty.into_any_element(),
        };
        div().w_full().px(px(10.)).child(row.w_full().max_w(px(700.)).mx_auto()).into_any_element()
    }

    fn pr_section(&self, group: Section, held: usize, cx: &mut Context<Self>) -> Div {
        let head =
            section_head(group.id(), group.name(), !self.bots.prs.folded.contains(&group), held).on_click(cx.listener(move |this, _: &ClickEvent, _, cx| {
                let folded = &mut this.bots.prs.folded;
                if !folded.remove(&group) {
                    folded.insert(group);
                }
                cx.notify();
            }));
        div().pt(px(14.)).pb(px(4.)).pl(px(6.)).flex().child(head)
    }

    fn pr_row(&self, i: usize, Listed { pr, thread, of }: &Listed, cx: &mut Context<Self>) -> Div {
        let (mark, ink) = glyph(pr);
        let (id, url) = (thread.clone(), pr.url.clone());
        let group = SharedString::from(format!("bot-pr-row-{i}"));
        let line = || div().flex().items_center().gap(px(12.)).text_size(px(11.5));
        let title = div()
            .id(("bot-pr-title", i))
            .min_w_0()
            .truncate()
            .text_size(px(13.))
            .font_weight(FontWeight::MEDIUM)
            .text_color(TEXT)
            .child(pr.title.clone())
            .tooltip(whole(pr.title.clone()));
        let place = div().id(("bot-pr-thread", i)).min_w_0().truncate().text_color(TEXT_3).child(format!("#{} · {of}", pr.number)).tooltip(whole(of.clone()));
        let result = outcome(pr).map(|(ink, said)| div().id(("bot-pr-result", i)).ml_auto().flex_none().text_color(ink).child(said).tooltip(whole(detail(pr))));
        let when = div().ml_auto().flex_none().text_color(TEXT_4).child(ago(pr.opened as i64, now_ms()));
        let body = div()
            .id(("bot-pr", i))
            .flex_1()
            .min_w_0()
            .h(px(48.))
            .pl(px(10.))
            .pr(px(8.))
            .flex()
            .items_center()
            .gap(px(9.))
            .cursor_pointer()
            .child(icon(mark, 16., ink))
            .child(div().flex_1().min_w_0().flex().flex_col().gap(px(2.)).child(line().child(title).child(when)).child(line().child(place).children(result)))
            .on_click(cx.listener(move |this, _: &ClickEvent, window, cx| this.open_thread(&id, window, cx)));
        let out = ui::glyph_frame(("bot-pr-open", i), 24., 24., 7.)
            .child(icon("external", 14., TEXT_4).group_hover(group.clone(), |s| s.text_color(TEXT_2)))
            .tooltip(|window, cx| Tooltip::new(i18n::t("Open on GitHub")).build(window, cx))
            .on_click(move |_, _, cx| cx.open_url(&url));
        div().group(group).flex().items_center().pr(px(6.)).rounded(px(10.)).hover(|s| s.bg(FILL_1)).child(body).child(out)
    }
}
