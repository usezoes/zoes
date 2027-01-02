use super::card::DragTicket;
use super::logic::{BOARD_PAD_X, COL_GAP, Choice, Col, DropTarget, Phase, PhaseRow, Tab, drag_moved, drop_note, phase_width, restorable, set_away};
use super::parts::col_heading;
use super::{Board, BoardEvent, Menu};
use gpui_kit::component::tooltip::Tooltip;
use gpui_kit::prelude::FluentBuilder as _;
use gpui_kit::*;
use theme::*;

impl Board {
    pub(super) fn add_ticket_button(&self, id: &'static str, cx: &mut Context<Self>) -> Stateful<Div> {
        ui::icon_button_sized(id, "plus", 28., TEXT_2).on_click(cx.listener(|this, _: &ClickEvent, window, cx| this.focus_composer(window, cx)))
    }

    fn status_head(&self, col: Col, row: usize, cx: &mut Context<Self>) -> Stateful<Div> {
        let index = col as usize;
        let open = matches!(self.menu.as_ref(), Some(Menu::Column { col: current, .. }) if *current == col);
        let more = ui::popover_trigger(
            ui::icon_button_sized(("board-column-more", index), "more", 28., TEXT_2),
            open,
            cx.listener(move |_, event: &MouseDownEvent, _, cx| cx.emit(BoardEvent::OpenMenu(Menu::Column { col, at: event.position }))),
        );
        let add = (col == Col::Todo).then(|| self.add_ticket_button("board-todo-add", cx));
        let head = div()
            .id(("board-status", index))
            .w_full()
            .h(px(36.))
            .pl(px(12.))
            .pr(px(8.))
            .flex()
            .items_center()
            .rounded(px(8.))
            .child(col_heading(col, self.columns[index].len(), None, self.layout).gap(px(6.)))
            .child(div().flex_1())
            .children(add)
            .child(more);
        self.status_drop_target(head, DropTarget { col, row: Some(row) }, cx)
    }

    pub(super) fn column_menu(&self, cx: &mut Context<Self>) -> Option<impl IntoElement> {
        let &Menu::Column { col, at } = self.menu.as_ref()? else { return None };
        let collapsed = self.collapsed[col as usize];
        let fold = ui::menu_row(
            "board-column-collapse",
            if collapsed { "chevron-down" } else { "fold" },
            if collapsed { "Expand section" } else { "Collapse section" },
            None,
        )
        .on_click(cx.listener(move |this, _: &ClickEvent, _, cx| {
            this.collapsed[col as usize] = !collapsed;
            cx.emit(BoardEvent::CloseMenus);
            cx.emit(BoardEvent::Changed);
        }));
        let hide = ui::menu_row("board-column-hide", "minus", "Hide status", None).on_click(cx.listener(move |this, _: &ClickEvent, _, cx| {
            set_away(col, true, &mut this.tucked, &mut this.show_closed);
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

    pub(super) fn board_status_columns(&self, viewport_width: f32, window: &Window, cx: &mut Context<Self>) -> Stateful<Div> {
        let width = phase_width(viewport_width, self.tab);
        let phases = if self.tab == Tab::Todo { &Phase::ALL[..1] } else { &Phase::ALL };
        div()
            .id("board-columns")
            .flex_1()
            .min_h_0()
            .overflow_x_scroll()
            .track_scroll(&self.columns_scroll)
            .px(px(BOARD_PAD_X))
            .pt(px(2.))
            .pb(px(16.))
            .flex()
            .gap(px(COL_GAP))
            .on_drag_move(cx.listener(|this, e: &DragMoveEvent<DragTicket>, _, cx| {
                if let Some(mut drag) = this.drag
                    && drag.over.is_some_and(|target| !this.drop_target_contains(target, &e.event.position))
                {
                    drag.over = None;
                    this.drag = Some(drag);
                    cx.notify();
                }
            }))
            .children(phases.iter().map(|&phase| self.phase_column(phase, width, window, cx)))
    }

    fn phase_column(&self, phase: Phase, width: f32, window: &Window, cx: &mut Context<Self>) -> Div {
        let index = phase as usize;
        let rows = list(
            self.phase_lists[index].clone(),
            cx.processor(move |this, ix, _, cx| match this.phase_rows[index].get(ix).copied() {
                Some(PhaseRow::Head(col)) => this.status_head(col, ix, cx).into_any_element(),
                Some(PhaseRow::Ticket(slot)) => {
                    let card = div().id(("board-status-card-drop", slot.index)).w_full().child(this.ticket_card(slot, cx));
                    let target = DropTarget { col: slot.col, row: Some(ix) };
                    this.status_drop_target(card, target, cx).into_any_element()
                }
                Some(PhaseRow::QueueNote) => div()
                    .px(px(14.))
                    .py(px(8.))
                    .text_size(px(12.))
                    .text_color(TEXT_3)
                    .child(i18n::tf("{} of {} working. The next one starts when a slot frees.", &[&this.busy.to_string(), &this.tickets.limit.to_string()]))
                    .into_any_element(),
                None => div().into_any_element(),
            }),
        )
        .flex_1()
        .w_full()
        .pt(px(2.));
        let message = self
            .drag
            .and_then(|d| {
                let target = d.over.filter(|target| target.col.phase() == phase && self.drop_target_contains(*target, &window.mouse_position()))?;
                drop_note(d.from, target.col)
            })
            .map(|(ok, text)| drop_message(ok, text));
        div()
            .relative()
            .w(px(width))
            .h_full()
            .flex_none()
            .flex()
            .flex_col()
            .rounded(px(14.))
            .bg(FILL_1)
            .child(
                div()
                    .h(px(38.))
                    .flex_none()
                    .px(px(12.))
                    .flex()
                    .items_center()
                    .text_size(px(14.))
                    .font_weight(FontWeight::SEMIBOLD)
                    .text_color(TEXT)
                    .child(i18n::t(phase.name())),
            )
            .child(rows)
            .children(self.hidden_statuses(phase, cx))
            .children(message)
    }

    fn hidden_statuses(&self, phase: Phase, cx: &mut Context<Self>) -> Option<Div> {
        let hidden: Vec<_> = self.away.iter().copied().filter(|col| col.phase() == phase).collect();
        if hidden.is_empty() {
            return None;
        }
        let icon = div()
            .id(("board-hidden-statuses", phase as usize))
            .flex_none()
            .child(icon("eye-off", 13., TEXT_3))
            .tooltip(|window, cx| Tooltip::new(i18n::t("Hidden statuses")).build(window, cx));
        Some(div().min_h(px(32.)).flex_none().px(px(8.)).py(px(4.)).flex().flex_wrap().items_center().gap(px(3.)).child(icon).children(hidden.into_iter().map(
            |col| {
                let label = div()
                    .id(("board-hidden-status", col as usize))
                    .px(px(4.))
                    .py(px(2.))
                    .rounded(px(5.))
                    .text_size(px(11.))
                    .text_color(TEXT_3)
                    .whitespace_nowrap()
                    .child(i18n::t(col.name()))
                    .when(restorable(col, &self.tucked), |d| {
                        d.cursor_pointer().hover(|s| s.bg(FILL_2).text_color(TEXT)).on_click(cx.listener(move |this, _: &ClickEvent, _, cx| {
                            set_away(col, false, &mut this.tucked, &mut this.show_closed);
                            cx.emit(BoardEvent::Changed);
                        }))
                    });
                self.status_drop_target(label, DropTarget { col, row: None }, cx)
            },
        )))
    }

    fn drop_target_contains(&self, target: DropTarget, point: &Point<Pixels>) -> bool {
        self.columns_scroll.bounds().contains(point)
            && target.row.is_none_or(|row| {
                let list = &self.phase_lists[target.col.phase() as usize];
                list.viewport_bounds().contains(point) && list.bounds_for_item(row).is_some_and(|bounds| bounds.contains(point))
            })
    }

    fn status_drop_target(&self, element: Stateful<Div>, target: DropTarget, cx: &mut Context<Self>) -> Stateful<Div> {
        let col = target.col;
        element
            .when(self.drag.is_some_and(|d| col.takes(d.from)), |d| d.bg(ACCENT_TINT))
            .drag_over::<DragTicket>(move |s, d, _, _| match drop_note(d.from, col) {
                Some((true, _)) => s.bg(ACCENT_TINT).shadow(vec![ui::ring(ACCENT_RING, 1.)]),
                Some((false, _)) => s.bg(Hsla::from(FAILED).opacity(0.1)),
                None => s,
            })
            .on_drag_move(cx.listener(move |this, e: &DragMoveEvent<DragTicket>, _, cx| {
                let point = &e.event.position;
                let visible = target.row.is_none() || this.phase_lists[col.phase() as usize].viewport_bounds().contains(point);
                let inside = visible && e.bounds.contains(point) && this.columns_scroll.bounds().contains(point);
                if let Some(drag) = drag_moved(this.drag, e.drag(cx).from, target, inside) {
                    this.drag = Some(drag);
                    cx.notify();
                }
            }))
            .on_drop(cx.listener(move |this, d: &DragTicket, _, cx| {
                this.drag = None;
                this.drop_ticket(&d.id, d.from, col, None, cx);
                if target.row.is_none() && col.takes(d.from) && this.tucked[col as usize] {
                    set_away(col, false, &mut this.tucked, &mut this.show_closed);
                    cx.emit(BoardEvent::Changed);
                }
            }))
    }
}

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
    div().absolute().left(px(8.)).right(px(8.)).bottom(px(40.)).child(body)
}
