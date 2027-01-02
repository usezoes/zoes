use super::{Board, BoardEvent, Layout, Menu};
use gpui_kit::component::tooltip::Tooltip;
use gpui_kit::prelude::FluentBuilder as _;
use gpui_kit::*;
use theme::*;

impl Board {
    pub(super) fn hidden_columns_button(&self, width: f32, cx: &mut Context<Self>) -> Option<Div> {
        if self.layout != Layout::Board || self.rows.is_empty() || !self.groups.active() {
            return None;
        }
        let count = self.hidden_group_count();
        if count == 0 {
            return None;
        }
        let open = matches!(self.menu, Some(Menu::HiddenColumns));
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
            .hover(|s| s.bg(FILL_2))
            .child(icon("eye-off", 13., TEXT_2))
            .when(width >= 560., |d| d.child(label))
            .when(width < 560., |d| d.tooltip(move |window, cx| Tooltip::new(label).build(window, cx)))
            .child(div().text_color(TEXT_3).child(count.to_string()));
        let button = ui::popover_trigger(button, open, cx.listener(|_, _: &MouseDownEvent, _, cx| cx.emit(BoardEvent::OpenMenu(Menu::HiddenColumns))));
        let menu = open.then(|| {
            let rows = self.hidden_group_rows(cx);
            let popup = self.popup("board-hidden-menu", 220., cx).max_h(px(320.)).overflow_y_scroll().children(rows);
            ui::dropdown_right(24., popup)
        });
        Some(div().relative().flex_none().child(button).children(menu))
    }
}
