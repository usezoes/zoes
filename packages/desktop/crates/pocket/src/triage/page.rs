use super::{Menu, Triage, TriageEvent, loading, logic};
use crate::desktop::chrome::{drag_area, popup_closing, with_caption};
use crate::git_ui::diff::detail as layout;
use git::triage::View;
use gpui_kit::component::input::Input;
use gpui_kit::component::scroll::ScrollableElement as _;
use gpui_kit::component::tooltip::Tooltip;
use gpui_kit::prelude::FluentBuilder as _;
use gpui_kit::*;
use theme::*;

impl Render for Triage {
    fn render(&mut self, window: &mut Window, cx: &mut Context<Self>) -> impl IntoElement {
        if crate::util::language_changed(&mut self.placeholder_locale) {
            self.search.update(cx, |s, cx| s.set_placeholder(i18n::t("Search pull requests"), window, cx));
            self.filter_search.update(cx, |s, cx| s.set_placeholder(i18n::t("Search"), window, cx));
        }
        let page = div().id("triage-page").relative().size_full().min_w_0().flex();
        let set: fn(&mut Self, Option<f32>) = |this, x| this.dragged_width = x;
        match self.list_width() {
            Some(width) => page
                .child(self.list_pane(width, false, window, cx).flex_none().w(px(width)).border_r_1().border_color(SEPARATOR))
                .child(self.detail_pane(true, cx).flex_1())
                .child(layout::list_seam("triage-list-seam", width, set, cx))
                .on_drag_move(layout::on_list_seam("triage-list-seam", set, cx)),
            None if self.reading => page.child(self.detail_pane(false, cx).flex_1()),
            None => page.child(self.list_pane(self.side.page, true, window, cx).flex_1()),
        }
    }
}

impl Triage {
    /// `alone` on a page with no room for the PR beside it.
    fn list_pane(&self, width: f32, alone: bool, window: &Window, cx: &mut Context<Self>) -> Div {
        let body = if self.list.rows.is_empty() { self.nothing(cx).into_any_element() } else { self.rows_view(cx).into_any_element() };
        let bar = self.header(width, cx);
        div()
            .h_full()
            .min_w_0()
            .flex()
            .flex_col()
            .bg(nav_fill())
            .child(if alone { with_caption(bar) } else { bar })
            .child(self.search_bar(window, cx))
            .child(self.views(cx))
            .children(self.conditions(cx))
            .child(body)
    }

    pub(super) fn sidebar_toggle(&self, cx: &mut Context<Self>) -> Option<Stateful<Div>> {
        self.side
            .sidebar_hidden
            .then(|| ui::icon_button("triage-sidebar", "sidebar-expand").on_click(cx.listener(|_, _: &ClickEvent, _, cx| cx.emit(TriageEvent::ToggleSidebar))))
    }

    fn header(&self, width: f32, cx: &mut Context<Self>) -> Div {
        let accounts_open = self.menu == Some(Menu::Accounts);
        let accounts = ui::popover_trigger(
            ui::glyph_frame("triage-accounts", 28., 28., 7.)
                .child(icon("github", 18., TEXT))
                .when(accounts_open, |d| d.bg(FILL_3))
                .when(self.accounts_need_a_look(), |d| d.relative().child(ui::dot(6., WAITING).absolute().top(px(3.)).right(px(3.))))
                .tooltip(|window, cx| Tooltip::new(i18n::t("GitHub accounts")).build(window, cx)),
            accounts_open,
            cx.listener(|_, _: &MouseDownEvent, _, cx| cx.emit(TriageEvent::OpenMenu(Menu::Accounts))),
        );
        let open = matches!(self.menu, Some(Menu::Filter(_)));
        let filter = ui::popover_trigger(
            ui::icon_button("triage-filter", "list-filter")
                .when(open || self.list.filtered(), |d| d.bg(FILL_3))
                .when(self.list.filtered(), |d| d.relative().child(ui::dot(5., SUCCESS).absolute().top(px(3.)).right(px(3.))))
                .tooltip(|window, cx| Tooltip::new(i18n::t("Filter")).build(window, cx)),
            open,
            cx.listener(|_, _: &MouseDownEvent, _, cx| cx.emit(TriageEvent::OpenMenu(Menu::Filter(None)))),
        );
        let reload = if self.loading.is_some() {
            div().size(px(28.)).flex().flex_none().items_center().justify_center().child(spinner("triage-reloading", 14., TEXT_2)).into_any_element()
        } else {
            ui::icon_button("triage-reload", "reload")
                .tooltip(|window, cx| Tooltip::new(i18n::t("Reload")).build(window, cx))
                .on_click(cx.listener(|_, _: &ClickEvent, _, cx| cx.emit(TriageEvent::Reload)))
                .into_any_element()
        };
        let controls = div()
            .relative()
            .flex()
            .flex_none()
            .gap(px(3.))
            .ml_auto()
            .child(filter)
            .child(reload)
            .when(open, |d| d.child(self.filter_menu((width - 28.).min(268.), cx)))
            .when(accounts_open, |d| d.child(self.accounts_menu(cx)));
        drag_area(div())
            .h(px(56.))
            .flex_none()
            .pl(px(self.side.pad.max(14.)))
            .pr(px(14.))
            .flex()
            .items_center()
            .gap(px(4.))
            .children(self.sidebar_toggle(cx))
            .child(accounts)
            .child(div().min_w_0().truncate().text_size(px(16.)).font_weight(FontWeight::SEMIBOLD).text_color(TEXT).child(i18n::t("Pull requests")))
            .child(controls)
    }

    fn views(&self, cx: &mut Context<Self>) -> Div {
        let tabs = [View::AllOpen, View::Mine, View::ToReview].into_iter().enumerate().map(|(i, view)| {
            let on = self.list.view == view;
            div()
                .id(("triage-view", i))
                .h(px(28.))
                .flex()
                .flex_1()
                .min_w_0()
                .items_center()
                .justify_center()
                .rounded(px(7.))
                .cursor_pointer()
                .text_size(px(12.))
                .font_weight(FontWeight::MEDIUM)
                .text_color(if on { TEXT } else { TEXT_2 })
                .when(on, |d| d.bg(COMPOSER_SURFACE).shadow(ui::row_shadow()))
                .when(!on, |d| d.hover(|s| s.bg(FILL_1).text_color(TEXT_BODY)))
                .active(|s| s.bg(FILL_3))
                .child(div().truncate().child(i18n::t(view.name())))
                .on_click(cx.listener(move |this, _: &ClickEvent, window, cx| this.show_view(view, window, cx)))
        });
        div().mx(px(14.)).mb(px(12.)).p(px(3.)).flex().flex_none().gap(px(2.)).rounded(px(10.)).bg(FILL_1).children(tabs)
    }

    pub(super) fn popup(&self, id: &'static str, width: f32, cx: &mut Context<Self>) -> Stateful<Div> {
        popup_closing(id, width, cx.listener(|_, _: &MouseDownEvent, _, cx| cx.emit(TriageEvent::CloseMenus)))
    }

    fn search_bar(&self, window: &Window, cx: &mut Context<Self>) -> Stateful<Div> {
        let typed = !self.list.query.trim().is_empty();
        let focused = self.search.focus_handle(cx).is_focused(window);
        let clear = typed.then(|| {
            ui::icon_button_sized("triage-search-clear", "x", 22., TEXT_3)
                .on_click(cx.listener(|this, _: &ClickEvent, window, cx| this.clear_search(window, cx)))
        });
        let ask = self.side.asks.as_ref().filter(|_| typed).map(|asker| self.ask_button("triage-ask-filters", i18n::tf("Ask {}", &[asker.name]), cx));
        div()
            .id("triage-search")
            .flex_none()
            .mx(px(14.))
            .mb(px(10.))
            .min_w_0()
            .h(px(32.))
            .pl(px(10.))
            .pr(px(if typed { 4. } else { 8. }))
            .flex()
            .items_center()
            .gap(px(7.))
            .rounded(px(9.))
            .cursor_text()
            .bg(if focused { SURFACE } else { FILL_2 })
            .border_1()
            .border_color(if focused { ACCENT_RING } else { SEPARATOR })
            .on_click(cx.listener(|this, _: &ClickEvent, window, cx| this.search.update(cx, |s, cx| s.focus(window, cx))))
            .child(icon("search", 14., TEXT_3))
            .child(div().flex_1().min_w_0().text_size(px(13.)).child(Input::new(&self.search).appearance(false).p_0()))
            .children(clear)
            .children(ask)
    }

    fn ask_button(&self, id: &'static str, label: String, cx: &mut Context<Self>) -> Stateful<Div> {
        let waiting = self.asking.is_some();
        div()
            .id(id)
            .h(px(22.))
            .px(px(7.))
            .flex()
            .flex_none()
            .items_center()
            .gap(px(5.))
            .rounded(px(11.))
            .bg(FILL_2)
            .text_size(px(12.))
            .text_color(TEXT_2)
            .map(|d| if waiting { d.child(spinner("triage-asking", 12., TEXT_3)) } else { d.child(icon("sparkle", 12., TEXT_3)) })
            .child(label)
            .when(!waiting, |d| {
                d.cursor_pointer()
                    .hover(|s| s.bg(FILL_3))
                    .active(|s| s.bg(FILL_4))
                    .on_click(cx.listener(|this, _: &ClickEvent, window, cx| this.ask_filters(window, cx)))
            })
    }

    fn rows_view(&self, cx: &mut Context<Self>) -> Div {
        let rows = list(self.rows.clone(), cx.processor(|this, ix, _, cx| this.row(ix, cx))).size_full();
        div().relative().flex_1().min_h_0().child(rows).vertical_scrollbar(&self.rows)
    }

    fn nothing(&self, cx: &mut Context<Self>) -> Div {
        if self.loaded.is_none() {
            return loading::rows();
        }
        let on: Vec<&str> = self.accounts.iter().map(|a| a.login.as_str()).filter(|login| !self.list.off.contains(*login)).collect();
        let query = self.list.query.trim();
        // A filter over nothing read isn't why the list is empty.
        let unfiltered = self.list.unread() || (query.is_empty() && !self.list.filtered());
        let (title, act) = match () {
            _ if on.is_empty() && !self.accounts.is_empty() => {
                let on = self
                    .act("triage-accounts-on", i18n::t("Turn all on"))
                    .on_click(cx.listener(|this, _: &ClickEvent, window, cx| this.all_accounts(window, cx)));
                (i18n::t("Every account is off").to_string(), Some(on))
            }
            _ if unfiltered && on.iter().all(|login| self.refused_login(login)) => return self.signed_out(cx),
            _ if unfiltered && on.iter().all(|login| self.failures.contains_key(*login)) => {
                let retry = self.act("triage-retry", i18n::t("Try again")).on_click(cx.listener(|_, _: &ClickEvent, _, cx| cx.emit(TriageEvent::Reload)));
                (i18n::t("Couldn't read your pull requests").to_string(), Some(retry))
            }
            _ if !query.is_empty() => {
                let ask = self.side.asks.as_ref().map(|a| self.ask_button("triage-ask-empty", i18n::tf("Ask {}", &[a.name]), cx).h(px(28.)).px(px(10.)));
                (i18n::tf("No title has “{}”", &[query]), ask)
            }
            _ if self.list.filtered() => {
                let clear =
                    self.act("triage-clear", i18n::t("Clear filters")).on_click(cx.listener(|this, _: &ClickEvent, window, cx| this.clear_filters(window, cx)));
                (i18n::t("No pull requests match").to_string(), Some(clear))
            }
            _ => (logic::none_in(self.list.view).to_string(), None),
        };
        div()
            .flex_1()
            .min_h_0()
            .px(px(20.))
            .flex()
            .flex_col()
            .items_center()
            .justify_center()
            .gap(px(12.))
            .text_size(px(13.))
            .text_color(TEXT_2)
            .child(div().max_w_full().truncate().child(title))
            .children(act)
    }

    pub(super) fn act(&self, id: &'static str, label: &'static str) -> Stateful<Div> {
        ui::button(id, ui::Variant::Secondary, None, label).h(px(28.)).rounded(px(8.))
    }
}
