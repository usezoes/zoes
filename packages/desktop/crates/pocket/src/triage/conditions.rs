use super::options::{Choice, Kind, choices, title};
use super::{Menu, Triage, TriageEvent};
use crate::pick_menu::pick_list;
use git::triage::{Filter, Term, ticked, toggle};
use gpui_kit::component::input::Input;
use gpui_kit::prelude::FluentBuilder as _;
use gpui_kit::*;
use theme::*;

impl Triage {
    pub(super) fn conditions(&self, cx: &mut Context<Self>) -> Option<Stateful<Div>> {
        if !self.list.filtered() && self.list.off.is_empty() {
            return None;
        }
        let chips: Vec<_> = self.visible_terms().map(|(i, t)| self.chip(i, t, cx)).collect();
        let accounts = (!self.list.off.is_empty()).then(|| {
            div()
                .id("triage-accounts-some")
                .h(px(24.))
                .px(px(8.))
                .flex()
                .flex_none()
                .items_center()
                .gap(px(5.))
                .rounded(px(7.))
                .bg(FILL_2)
                .cursor_pointer()
                .text_color(TEXT)
                .child(icon("github", 12., TEXT_2))
                .child(i18n::tf("{} of {} accounts", &[&(self.accounts.len() - self.list.off.len()).to_string(), &self.accounts.len().to_string()]))
                .child(icon("x", 11., TEXT_2))
                .on_click(cx.listener(|this, _: &ClickEvent, window, cx| this.all_accounts(window, cx)))
        });
        Some(
            div()
                .id("triage-conditions")
                .flex_none()
                .max_h(px(116.))
                .overflow_y_scroll()
                .px(px(14.))
                .mb(px(10.))
                .flex()
                .flex_wrap()
                .items_center()
                .gap(px(5.))
                .text_size(px(12.))
                .children(accounts)
                .children(chips)
                .when(self.list.filtered(), |d| d.child(self.clear_button("triage-reset", cx))),
        )
    }

    fn visible_terms(&self) -> impl Iterator<Item = (usize, &Term)> {
        self.list.terms.iter().enumerate().filter(|(_, t)| t.not || ticked(&self.list.terms, &t.filter))
    }

    fn clear_button(&self, id: &'static str, cx: &mut Context<Self>) -> Stateful<Div> {
        div()
            .id(id)
            .h(px(24.))
            .px(px(7.))
            .flex()
            .flex_none()
            .items_center()
            .rounded(px(7.))
            .text_size(px(12.))
            .text_color(TEXT_2)
            .child(i18n::t("Clear all"))
            .when(!self.list.filtered(), |d| d.opacity(0.45))
            .when(self.list.filtered(), |d| {
                d.cursor_pointer()
                    .hover(|s| s.bg(FILL_2))
                    .active(|s| s.bg(FILL_3))
                    .on_click(cx.listener(|this, _: &ClickEvent, window, cx| this.clear_filters(window, cx)))
            })
    }

    pub(super) fn clear_filters(&mut self, window: &mut Window, cx: &mut Context<Self>) {
        self.list.terms.clear();
        self.narrowed(window, cx);
    }

    fn chip(&self, i: usize, term: &Term, cx: &mut Context<Self>) -> Div {
        let open = self.menu == Some(Menu::Chip(i));
        let name = Kind::of(&term.filter).map_or_else(|| i18n::t(term.filter.name()), Kind::name);
        let name = if term.not { i18n::tf("{} not", &[name]) } else { name.to_string() };
        let face = ui::popover_trigger(
            div()
                .id(("triage-chip", i))
                .h_full()
                .min_w_0()
                .pl(px(7.))
                .flex()
                .items_center()
                .cursor_pointer()
                .active(|s| s.opacity(0.7))
                .child(div().min_w_0().truncate().text_color(TEXT).child(format!("{name} · {}", title(&term.filter)))),
            open,
            cx.listener(move |_, _: &MouseDownEvent, _, cx| cx.emit(TriageEvent::OpenMenu(Menu::Chip(i)))),
        );
        let remove = div()
            .id(("triage-chip-x", i))
            .h_full()
            .pl(px(5.))
            .pr(px(8.))
            .flex()
            .flex_none()
            .items_center()
            .cursor_pointer()
            .opacity(0.7)
            .hover(|s| s.opacity(1.))
            .active(|s| s.opacity(0.5))
            .child(icon("x", 11., TEXT_2))
            .on_click(cx.listener(move |this, _: &ClickEvent, window, cx| this.remove_term(i, window, cx)));
        div()
            .relative()
            .max_w_full()
            .h(px(24.))
            .flex()
            .items_center()
            .rounded(px(7.))
            .bg(FILL_2)
            .child(face)
            .child(remove)
            .when(open, |d| d.child(self.chip_menu(i, term, cx)))
    }

    fn chip_menu(&self, i: usize, term: &Term, cx: &mut Context<Self>) -> Div {
        let swap = ui::menu_pick_text("triage-chip-swap", if term.not { i18n::t("Include instead") } else { i18n::t("Exclude instead") }, false).on_click(
            cx.listener(move |this, _: &ClickEvent, window, cx| {
                if let Some(term) = this.list.terms.get_mut(i) {
                    term.not = !term.not;
                }
                this.menu = None;
                this.narrowed(window, cx);
            }),
        );
        let remove = ui::menu_pick_text("triage-chip-remove", i18n::t("Remove"), false)
            .on_click(cx.listener(move |this, _: &ClickEvent, window, cx| this.remove_term(i, window, cx)));
        ui::dropdown(30., ui::menu_in("triage-chip-in", self.popup("triage-chip-menu", 180., cx).child(swap).child(remove)))
    }

    fn remove_term(&mut self, i: usize, window: &mut Window, cx: &mut Context<Self>) {
        if let Some(term) = self.list.terms.get(i) {
            if !term.not && term.filter == Filter::Draft {
                self.list.terms = toggle(&self.list.terms, Filter::Draft);
            } else {
                self.list.terms.remove(i);
            }
        }
        self.menu = None;
        self.narrowed(window, cx);
    }

    fn pick_filter(&mut self, filter: Filter, window: &mut Window, cx: &mut Context<Self>) {
        self.list.terms = toggle(&self.list.terms, filter);
        self.narrowed(window, cx);
    }

    pub(super) fn filter_menu(&self, width: f32, cx: &mut Context<Self>) -> Div {
        let page = match self.menu {
            Some(Menu::Filter(kind)) => kind,
            _ => return div(),
        };
        let header = div().h(px(32.)).flex().items_center().text_color(TEXT).text_size(px(13.));
        let header = match page {
            Some(kind) => header.child(
                ui::menu_pick("triage-filter-back", icon("back", 13., TEXT_2), kind.name(), false)
                    .flex_1()
                    .font_weight(FontWeight::MEDIUM)
                    .on_click(cx.listener(|this, _: &ClickEvent, _, cx| this.show_menu(Menu::Filter(None), cx))),
            ),
            None => header.child(div().flex_1().pl(px(10.)).font_weight(FontWeight::SEMIBOLD).child(i18n::t("Filters"))),
        };
        let n = self.list.rows.len();
        let done = ui::button("triage-filter-done", ui::Variant::Primary, None, i18n::t("Done"))
            .shadow(Vec::new())
            .h(px(28.))
            .rounded(px(8.))
            .on_click(cx.listener(|_, _: &ClickEvent, _, cx| cx.emit(TriageEvent::CloseMenus)));
        let footer = div()
            .pl(px(10.))
            .flex()
            .items_center()
            .justify_between()
            .text_size(px(12.))
            .text_color(TEXT_3)
            .child(i18n::tf(if n == 1 { "{} result" } else { "{} results" }, &[&n.to_string()]))
            .child(done);
        let popup = self
            .popup("triage-filter-menu", width, cx)
            .child(header.child(self.clear_button("triage-filter-clear", cx)))
            .child(ui::menu_divider())
            .child(match page {
                Some(kind) => self.filter_page(kind, cx),
                None => self.filter_kinds(cx),
            })
            .child(ui::menu_divider())
            .child(footer);
        ui::dropdown_right(34., ui::menu_in("triage-filter-in", popup))
    }

    fn filter_kinds(&self, cx: &mut Context<Self>) -> Div {
        let kinds = Kind::ALL.into_iter().enumerate().map(|(i, kind)| {
            let count = self.visible_terms().filter(|(_, t)| Kind::of(&t.filter) == Some(kind)).count();
            ui::menu_pick(("triage-filter-kind", i), icon(kind.icon(), 14., TEXT_2), kind.name(), false)
                .when(count > 0, |d| d.child(div().text_size(px(12.)).text_color(TEXT_3).child(count.to_string())))
                .child(icon("chevron-right", 12., TEXT_3))
                .on_click(cx.listener(move |this, _: &ClickEvent, window, cx| {
                    this.filter_search.update(cx, |s, cx| s.set_value("", window, cx));
                    this.filter_scroll.scroll_to_item(0, ScrollStrategy::Top);
                    this.show_menu(Menu::Filter(Some(kind)), cx);
                }))
        });
        div().flex().flex_col().children(kinds)
    }

    fn filter_page(&self, kind: Kind, cx: &mut Context<Self>) -> Div {
        let mut options = choices(kind, &self.list);
        let search = (options.len() > 5).then(|| {
            let query = self.filter_search.read(cx).value().trim().to_lowercase();
            if !query.is_empty() {
                options.retain(|o| title(&o.filter).to_lowercase().contains(&query));
            }
            div().px(px(10.)).py(px(5.)).mb(px(6.)).rounded(px(8.)).bg(FILL_2).text_size(px(13.)).child(Input::new(&self.filter_search).appearance(false).p_0())
        });
        let page = div().flex().flex_col().children(search);
        if options.is_empty() {
            return page.child(div().p(px(12.)).text_center().text_size(px(13.)).text_color(TEXT_2).child(i18n::t("No matches")));
        }
        let count = options.len();
        let frame = div().h(px(ui::MENU_ROW_H * count.min(10) as f32));
        let line = move |this: &mut Self, i: usize, cx: &mut Context<Self>| this.choice(i, &options[i], cx);
        page.child(pick_list("triage-choices", count, &self.filter_scroll, frame, |l| l.size_full(), line, cx))
    }

    fn choice(&self, i: usize, choice: &Choice, cx: &mut Context<Self>) -> Stateful<Div> {
        let id = ("triage-choice", i);
        let filter = choice.filter.clone();
        let text = title(&filter);
        let on = ticked(&self.list.terms, &filter);
        let row = match &filter {
            Filter::Author(_) => ui::menu_pick(id, self.pr.read(cx).face(&text, 16.), &text, on),
            Filter::Label(_) => ui::menu_pick(id, ui::dot(8., TEXT_3).when_some(choice.color, |d, c| d.bg(rgb(c))), &text, on),
            Filter::Repo(_) => ui::menu_pick(id, icon("folder", 14., TEXT_2), &text, on),
            _ => ui::menu_pick_text(id, &text, on),
        };
        row.w_full().when(on, |d| d.bg(FILL_2)).on_click(cx.listener(move |this, _: &ClickEvent, window, cx| this.pick_filter(filter.clone(), window, cx)))
    }
}
