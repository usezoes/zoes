use super::options::{Choice, Kind, choices, title};
use super::{Menu, Triage, TriageEvent};
use crate::pick_menu::pick_list;
use git::triage::{Filter, ticked, toggle};
use gpui_kit::component::input::Input;
use gpui_kit::prelude::FluentBuilder as _;
use gpui_kit::*;
use theme::*;

impl Triage {
    fn clear_button(&self, cx: &mut Context<Self>) -> Stateful<Div> {
        div()
            .id("triage-filter-clear")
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
            .child(header.child(self.clear_button(cx)))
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
            let count = self.list.terms.iter().filter(|t| !t.not && Kind::of(&t.filter) == Some(kind) && ticked(&self.list.terms, &t.filter)).count();
            ui::menu_pick(("triage-filter-kind", i), icon(kind.icon(), 14., TEXT_2), kind.name(), false)
                .when(count > 0, |d| d.child(div().text_size(px(12.)).text_color(TEXT_3).child(count.to_string())))
                .child(icon("chevron-right", 12., TEXT_3))
                .on_click(cx.listener(move |this, _: &ClickEvent, window, cx| {
                    this.filter_search.update(cx, |s, cx| s.set_value("", window, cx));
                    this.filter_scroll.scroll_to_item(0, ScrollStrategy::Top);
                    this.show_menu(Menu::Filter(Some(kind)), cx);
                }))
        });
        let extra = self.list.terms.iter().enumerate().filter(|(_, t)| t.not || Kind::of(&t.filter).is_none()).map(|(i, term)| {
            let name = i18n::t(term.filter.name());
            let name = if term.not { i18n::tf("{} not", &[name]) } else { name.to_string() };
            let label = format!("{name} · {}", title(&term.filter));
            let term = term.clone();
            ui::menu_pick(("triage-filter-remove", i), icon("x", 12., TEXT_3), &label, false).on_click(cx.listener(move |this, _: &ClickEvent, window, cx| {
                this.list.terms.retain(|t| t != &term);
                this.narrowed(window, cx);
            }))
        });
        div().flex().flex_col().children(kinds).children(extra)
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
