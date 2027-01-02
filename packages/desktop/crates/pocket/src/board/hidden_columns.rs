use super::card::DragTicket;
use super::logic::{Col, hidden_cols, restorable, set_away};
use super::parts::status_glyph;
use super::{Board, BoardEvent, Layout, Menu};
use agents::tickets::Status;
use gpui_kit::prelude::FluentBuilder as _;
use gpui_kit::*;
use theme::*;

impl Board {
    fn hidden_row(&self, col: Col, cx: &mut Context<Self>) -> Stateful<Div> {
        let n = self.columns[col as usize].len();
        div()
            .id(("board-hidden", col as usize))
            .h(px(30.))
            .flex_none()
            .px(px(8.))
            .flex()
            .items_center()
            .gap(px(8.))
            .rounded(px(7.))
            .text_size(px(12.5))
            .text_color(TEXT_2)
            .when(restorable(col, &self.tucked), |d| {
                d.cursor_pointer().hover(|s| s.bg(FILL_2)).on_click(cx.listener(move |this, _: &ClickEvent, _, cx| {
                    set_away(col, false, &mut this.tucked, &mut this.show_closed);
                    cx.emit(BoardEvent::CloseMenus);
                    cx.emit(BoardEvent::Changed);
                    cx.notify();
                }))
            })
            .drag_over::<DragTicket>(move |s, d, _, _| if col.takes(d.from) { s.bg(FILL_3) } else { s })
            .on_drop(cx.listener(move |this, d: &DragTicket, _, cx| {
                cx.emit(BoardEvent::CloseMenus);
                this.drop_ticket(&d.id, d.from, col, None, cx);
                if col.takes(d.from) && this.tucked[col as usize] {
                    set_away(col, false, &mut this.tucked, &mut this.show_closed);
                    cx.emit(BoardEvent::Changed);
                }
            }))
            .child(status_glyph(col, Status::None))
            .child(div().flex_1().min_w_0().truncate().child(i18n::t(col.name())))
            .child(div().text_size(px(11.5)).text_color(TEXT_4).child(n.to_string()))
    }

    pub(super) fn hidden_columns_button(&self, width: f32, cx: &mut Context<Self>) -> Option<Div> {
        if self.layout != Layout::Board || self.rows.is_empty() {
            return None;
        }
        let grouped = self.groups.active();
        let dragged = self.drag.as_ref().map(|d| d.from);
        let cols = hidden_cols(&self.away, &self.tucked, dragged);
        let takes_drop = dragged.is_some_and(|from| cols.iter().any(|c| c.takes(from)));
        let count = if grouped { self.hidden_group_count() } else { cols.len() };
        if count == 0 {
            return None;
        }
        let open = matches!(self.menu, Some(Menu::HiddenColumns { .. }));
        let label = i18n::t("Hidden columns");
        let button = div()
            .id("board-hidden-columns")
            .h(px(24.))
            .px(px(8.))
            .flex()
            .flex_none()
            .items_center()
            .gap(px(6.))
            .rounded(px(12.))
            .cursor_pointer()
            .text_size(px(12.))
            .text_color(TEXT_2)
            .whitespace_nowrap()
            .when(open, |d| d.bg(FILL_3))
            .when(takes_drop, |d| d.shadow(vec![ui::ring(ACCENT_RING, 1.)]))
            .hover(|s| s.bg(FILL_2))
            .child(icon("eye-off", 13., TEXT_2))
            .when(width >= 560., |d| d.child(label))
            .when(width < 560., |d| d.tooltip(move |window, cx| gpui_kit::component::tooltip::Tooltip::new(label).build(window, cx)))
            .child(div().text_color(TEXT_3).child(count.to_string()))
            .when(!grouped, |d| {
                d.on_drag_move(cx.listener(|this, e: &DragMoveEvent<DragTicket>, _, cx| {
                    if e.bounds.contains(&e.event.position) && !matches!(this.menu, Some(Menu::HiddenColumns { .. })) {
                        this.show(Menu::HiddenColumns { drag_trigger: Some(e.bounds) }, cx);
                    }
                }))
            });
        let button = ui::popover_trigger(
            button,
            open,
            cx.listener(|_, _: &MouseDownEvent, _, cx| {
                cx.emit(BoardEvent::OpenMenu(Menu::HiddenColumns { drag_trigger: None }));
            }),
        );
        let menu = open.then(|| {
            let rows = if grouped { self.hidden_group_rows(cx) } else { cols.iter().map(|&col| self.hidden_row(col, cx)).collect() };
            let popup = self.popup("board-hidden-menu", 220., cx).max_h(px(320.)).overflow_y_scroll().children(rows).on_drag_move(cx.listener(
                |this, e: &DragMoveEvent<DragTicket>, _, cx| {
                    // A hover-opened menu only stays open over the button or its drop targets.
                    if let Some(Menu::HiddenColumns { drag_trigger: Some(trigger) }) = this.menu
                        && !trigger.contains(&e.event.position)
                        && !e.bounds.contains(&e.event.position)
                    {
                        this.menu = None;
                        cx.notify();
                    }
                },
            ));
            ui::dropdown_right(24., popup)
        });
        Some(div().relative().flex_none().child(button).children(menu))
    }
}
