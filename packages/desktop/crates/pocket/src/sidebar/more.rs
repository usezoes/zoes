use super::Sidebar;
use super::aside::{AsideFrame, BOX_PAD, ProjectFrame, SidebarEvent, TreeFrame, rows_height};
use super::fold::{self, Fold};
use crate::desktop::chrome::id;
use gpui_kit::prelude::FluentBuilder as _;
use gpui_kit::*;
use theme::*;

const LINE_H: f32 = 28.;

#[derive(PartialEq)]
pub(crate) struct QuietRows {
    pub(super) open: bool,
    pub(super) rows: Vec<TreeFrame>,
}

impl QuietRows {
    pub(super) fn height(&self) -> f32 {
        LINE_H + if self.open { rows_height(&self.rows) } else { 0. }
    }
}

#[derive(PartialEq)]
pub(crate) enum Shelved {
    Projects(Vec<ProjectFrame>),
    Sessions(Vec<TreeFrame>),
}

/// What is quiet, under the rest of the list.
#[derive(PartialEq)]
pub(crate) struct ShelfFrame {
    pub(super) open: bool,
    /// Whether it holds projects rather than sessions.
    pub(super) by_project: bool,
    pub(super) rows: Option<Shelved>,
}

impl Sidebar {
    pub(super) fn more_rows(&self, p: &ProjectFrame, rf: &AsideFrame, cx: &mut Context<Self>) -> Vec<AnyElement> {
        let Some(quiet) = &p.quiet else { return vec![] };
        let path = p.path.as_str();
        let fold = Fold::Quiet(path.to_string());
        let line = div()
            .id(id(format!("aside-more-quiet:{path}")))
            .h(px(LINE_H))
            .pl(px(16.))
            .flex()
            .items_center()
            .whitespace_nowrap()
            .text_size(px(ui::SIDEBAR_META_TEXT))
            .text_color(if quiet.open { TEXT } else { TEXT_3 })
            .cursor_pointer()
            .hover(|s| s.text_color(TEXT))
            .child(ui::mark_slot(div()).mr(px(7.)))
            .child(i18n::t("Quiet"))
            .on_click(cx.listener(move |_, _: &ClickEvent, _, cx| cx.emit(SidebarEvent::ToggleFold(fold.clone()))));
        let rows: Vec<_> = quiet.rows.iter().map(|r| self.tree_row(r, None, "", rf, cx)).collect();
        let rows = div().flex().flex_col().gap(px(1.)).when(!rows.is_empty(), |d| d.pt(px(1.))).children(rows);
        let opened = fold::springing(id(format!("aside-more-fold-quiet:{path}")), quiet.open, rows_height(&quiet.rows), div().child(rows));
        vec![line.into_any_element(), opened.into_any_element()]
    }

    pub(super) fn shelf(&self, s: &ShelfFrame, rf: &AsideFrame, cx: &mut Context<Self>) -> AnyElement {
        let label = if s.by_project { "Quiet projects" } else { "Quiet" };
        let head = div()
            .id("aside-shelf")
            .h(px(ui::SIDEBAR_ROW_H))
            .px(px(6.))
            .flex()
            .flex_none()
            .items_center()
            .gap(px(6.))
            .cursor_pointer()
            .child(ui::section_label(i18n::t(label)))
            .child(icon(if s.open { "chevron-down" } else { "chevron-right" }, 11., TEXT_4))
            .on_click(cx.listener(|_, _: &ClickEvent, _, cx| cx.emit(SidebarEvent::ToggleFold(Fold::Shelf))));
        let rows: Vec<(AnyElement, f32)> = match &s.rows {
            None => vec![],
            Some(Shelved::Projects(blocks)) => blocks.iter().enumerate().map(|(at, b)| self.project_block(b, at, false, rf, cx)).collect(),
            Some(Shelved::Sessions(rows)) => rows.iter().map(|r| (self.tree_row(r, None, "", rf, cx), r.height())).collect(),
        };
        let height = fold::stacked(rows.iter().map(|r| r.1), 1.);
        let rows = div().px(px(BOX_PAD)).flex().flex_col().gap(px(1.)).children(rows.into_iter().map(|r| r.0));
        div().flex().flex_col().flex_none().child(head).child(fold::springing("aside-shelf-fold", s.open, height, div().child(rows))).into_any_element()
    }
}
