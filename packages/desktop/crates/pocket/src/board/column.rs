use super::card::DragTicket;
use super::logic::{Choice, Col, FOLDED_COL_W, Slot, Tab, col_note, drag_moved, drop_note, set_away};
use super::parts::{col_heading, status_glyph};
use super::{Board, BoardEvent, Menu};
use agents::tickets::Status;
use gpui_kit::component::tooltip::Tooltip;
use gpui_kit::prelude::FluentBuilder as _;
use gpui_kit::*;
use theme::*;
use ui::empty_hint;

const COL_RADIUS: f32 = 14.;

impl Board {
    pub(super) fn add_ticket_button(&self, id: &'static str, cx: &mut Context<Self>) -> Stateful<Div> {
        ui::icon_button_sized(id, "plus", 28., TEXT_2).on_click(cx.listener(|this, _: &ClickEvent, window, cx| this.focus_composer(window, cx)))
    }

    fn column_head(&self, col: Col, compact: bool, cx: &mut Context<Self>) -> Div {
        let taken = if col == Col::Queued { self.busy } else { 0 };
        let note = if compact { None } else { col_note(col, false, taken, self.tickets.limit) };
        let open = matches!(self.menu.as_ref(), Some(Menu::Column { col: current, .. }) if *current == col);
        let more = ui::popover_trigger(
            ui::icon_button_sized(("board-column-more", col as usize), "more", 28., TEXT_2),
            open,
            cx.listener(move |_, event: &MouseDownEvent, _, cx| cx.emit(BoardEvent::OpenMenu(Menu::Column { col, at: event.position }))),
        );
        let add = (col == Col::Todo).then(|| self.add_ticket_button("board-todo-add", cx));
        div()
            .h(px(36.))
            .flex_none()
            .pl(px(12.))
            .pr(px(6.))
            .flex()
            .items_center()
            .child(col_heading(col, self.columns[col as usize].len(), note, self.layout).when(compact, |d| d.gap(px(4.))))
            .child(div().flex_1())
            .children(add)
            .child(more)
    }

    pub(super) fn column_menu(&self, cx: &mut Context<Self>) -> Option<impl IntoElement> {
        let &Menu::Column { col, at } = self.menu.as_ref()? else { return None };
        let fold = ui::menu_row("board-column-collapse", "fold", "Collapse column", None).on_click(cx.listener(move |this, _: &ClickEvent, _, cx| {
            this.collapsed[col as usize] = true;
            cx.emit(BoardEvent::CloseMenus);
            cx.emit(BoardEvent::Changed);
        }));
        let hide = ui::menu_row("board-column-hide", "minus", "Hide column", None).on_click(cx.listener(move |this, _: &ClickEvent, _, cx| {
            set_away(col, true, &mut this.tucked, &mut this.show_closed);
            this.toast(i18n::tf("Hid {} · find it under Hidden columns", &[i18n::t(col.name())]), Vec::new(), cx);
            cx.emit(BoardEvent::CloseMenus);
            cx.emit(BoardEvent::Changed);
        }));
        let filter = ui::menu_row("board-column-filter", "filter", "Filter by this status", None).on_click(cx.listener(move |this, _: &ClickEvent, _, cx| {
            this.tab = Tab::All;
            this.filters.status = Choice { values: vec![col], not: false };
            cx.emit(BoardEvent::CloseMenus);
            cx.emit(BoardEvent::Filtered);
        }));
        Some(
            deferred(
                anchored()
                    .position(at)
                    .snap_to_window_with_margin(px(8.))
                    .child(ui::menu_in("board-column-menu-in", self.popup("board-column-menu", 220., cx).child(fold).child(hide).child(filter))),
            )
            .with_priority(2),
        )
    }

    pub(super) fn board_column(&self, col: Col, width: f32, cx: &mut Context<Self>) -> Stateful<Div> {
        if self.collapsed[col as usize] {
            return self.folded_column(col, cx);
        }
        let column = self.open_column(col, width, cx);
        let lifted = self.drag.map(|d| d.from);
        let message = self.drag.filter(|d| d.over == Some(col)).and_then(|d| drop_note(d.from, col)).map(|(ok, text)| drop_message(ok, text));
        column
            .relative()
            .when_some(lifted, |d, from| match drop_note(from, col) {
                Some((true, _)) => d.shadow(vec![ui::ring(ACCENT_RING, 1.)]),
                Some((false, _)) => d.opacity(0.55),
                None => d,
            })
            .drag_over::<DragTicket>(move |s, d, _, _| match drop_note(d.from, col) {
                Some((true, _)) => s.bg(Hsla::from(SURFACE_SOLID).blend(ACCENT_TINT.into())).shadow(vec![ui::ring(TEXT_3, 1.5)]),
                Some((false, _)) => s
                    .opacity(1.)
                    .bg(Hsla::from(SURFACE_SOLID).blend(Hsla::from(FAILED).opacity(0.1)))
                    .shadow(vec![ui::ring(Hsla::from(FAILED).opacity(0.45), 1.)]),
                None => s,
            })
            .on_drag_move(cx.listener(move |this, e: &DragMoveEvent<DragTicket>, _, cx| {
                // DragMoveEvent includes the part of a column clipped by the ticket preview.
                let inside = e.bounds.contains(&e.event.position)
                    && this.columns_scroll.bounds().contains(&e.event.position)
                    && !matches!(this.menu, Some(Menu::HiddenColumns { .. }));
                if let Some(drag) = drag_moved(this.drag, e.drag(cx).from, col, inside) {
                    this.drag = Some(drag);
                    cx.notify();
                }
            }))
            .on_drop(cx.listener(move |this, d: &DragTicket, _, cx| {
                this.drag = None;
                this.drop_ticket(&d.id, d.from, col, None, cx)
            }))
            .children(message)
    }

    fn folded_column(&self, col: Col, cx: &mut Context<Self>) -> Stateful<Div> {
        let name = i18n::t(col.name());
        div()
            .id(("board-folded-column", col as usize))
            .w(px(FOLDED_COL_W))
            .h_full()
            .flex_none()
            .pt(px(12.))
            .px(px(4.))
            .flex()
            .flex_col()
            .items_center()
            .gap(px(10.))
            .rounded(px(COL_RADIUS))
            .bg(FILL_1)
            .hover(|s| s.bg(FILL_2))
            .cursor_pointer()
            .tooltip(move |window, cx| Tooltip::new(name).build(window, cx))
            .child(status_glyph(col, Status::None))
            .child(div().text_size(px(12.)).text_color(TEXT_3).child(self.columns[col as usize].len().to_string()))
            .child(div().w_full().text_center().text_size(px(10.5)).line_height(px(14.)).font_weight(FontWeight::SEMIBOLD).text_color(TEXT_2).child(name))
            .on_click(cx.listener(move |this, _: &ClickEvent, _, cx| {
                this.collapsed[col as usize] = false;
                cx.emit(BoardEvent::Changed);
            }))
    }

    fn open_column(&self, col: Col, width: f32, cx: &mut Context<Self>) -> Stateful<Div> {
        let compact = width < 264.;
        let empty = self.columns[col as usize].is_empty().then(|| empty_hint(col.hint()).when(compact, |d| d.px(px(8.)).py(px(8.))));
        let cards = list(
            self.lists[col as usize].clone(),
            cx.processor(move |this, ix, _, cx| {
                let index = this.columns[col as usize].get(ix).copied();
                if let Some(index) = index {
                    return this.ticket_card(Slot { col, pos: ix, index }, cx);
                }
                div()
                    .px(px(14.))
                    .py(px(6.))
                    .text_size(px(12.))
                    .text_color(TEXT_3)
                    .child(i18n::tf("{} of {} working. The next one starts when a slot frees.", &[&this.busy.to_string(), &this.tickets.limit.to_string()]))
                    .into_any_element()
            }),
        )
        .flex_1()
        .w_full()
        // Room for a selected card's ring, which the list would clip at its top.
        .pt(px(2.));
        div()
            .id(("board-col", col as usize))
            .w(px(width))
            .h_full()
            .flex()
            .flex_none()
            .flex_col()
            .rounded(px(COL_RADIUS))
            .bg(FILL_1)
            .child(self.column_head(col, compact, cx))
            .children(empty)
            .child(cards)
    }
}

/// Said at a column's foot while a ticket hovers it.
fn drop_message(ok: bool, text: &'static str) -> Div {
    let body = div()
        .px(px(10.))
        .py(px(8.))
        .flex()
        .items_center()
        .gap(px(6.))
        .rounded(px(10.))
        .bg(POPOVER)
        .shadow(vec![ui::ring(SEPARATOR_STRONG, 0.5), ui::shadow(SHADOW, 4., 12.)])
        .text_size(px(12.))
        .font_weight(FontWeight::MEDIUM)
        .text_color(if ok { TEXT } else { FAILED_TEXT });
    let label = div().flex_1().min_w_0().line_height(px(16.));
    let body = if ok {
        body.child(label.child(text))
    } else {
        body.child(icon("x", 12., FAILED_TEXT)).child(label.child(i18n::tf("Can’t drop here · {}", &[text])))
    };
    div().absolute().left(px(8.)).right(px(8.)).bottom(px(8.)).child(body)
}
