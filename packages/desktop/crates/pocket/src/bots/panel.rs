use super::Page;
use crate::desktop::chrome::{CARD_RADIUS, drag_area};
use crate::desktop::{Desktop, caption};
use agents::bots::Bot;
use gpui_kit::component::tooltip::Tooltip;
use gpui_kit::prelude::FluentBuilder as _;
use gpui_kit::*;
use std::time::Instant;
use theme::*;

/// The card's own width; the dock around it adds the gap before it.
pub(super) const CARD_W: f32 = 372.;
pub(super) const GAP: f32 = crate::panels::CARD_INSET;
pub(super) const RESPONSE: f32 = 0.42;
const PAGES: [(Page, &str); 5] =
    [(Page::Threads, "Threads"), (Page::Memory, "Memory"), (Page::Automations, "Automations"), (Page::Tools, "Tools"), (Page::Settings, "Settings")];

/// What stands where a list has nothing yet.
pub(super) fn empty(glyph: &str, title: &str, hint: impl Into<SharedString>) -> Div {
    let hint: SharedString = hint.into();
    div()
        .size_full()
        .px(px(24.))
        .flex()
        .flex_col()
        .items_center()
        .justify_center()
        .gap(px(6.))
        .text_center()
        .child(icon(glyph, 20., TEXT_3))
        .child(div().text_size(px(13.)).font_weight(FontWeight::SEMIBOLD).text_color(TEXT).child(i18n::t(title).to_string()))
        .child(div().max_w(px(300.)).text_size(px(13.)).line_height(px(18.)).text_color(TEXT_3).child(i18n::t(&hint).to_string()))
}

/// A titled group of a panel's page.
pub(super) fn group(title: &str, end: Option<AnyElement>, body: impl IntoElement, hint: Option<String>) -> Div {
    div()
        .flex_none()
        .flex()
        .flex_col()
        .gap(px(6.))
        .child(
            div()
                .min_h(px(26.))
                .px(px(4.))
                .flex()
                .items_center()
                .child(div().flex_1().text_size(px(12.)).font_weight(FontWeight::SEMIBOLD).text_color(TEXT_3).child(i18n::t(title).to_string()))
                .children(end),
        )
        .child(body)
        .children(hint.map(|h| div().px(px(4.)).text_size(px(12.)).line_height(px(17.)).text_color(TEXT_3).child(h)))
}

/// An empty box. Its edge is a border: a ring is painted under the whole box, and would show through the fill.
pub(super) fn bare_box() -> Div {
    div().rounded(px(11.)).bg(BOT_CARD).border(px(0.5)).border_color(SEPARATOR_STRONG)
}

/// The box a group's rows sit in, a hairline between them.
pub(super) fn boxed(rows: impl IntoIterator<Item = AnyElement>) -> Div {
    let rows = rows.into_iter().enumerate().map(|(i, row)| div().when(i > 0, |d| d.border_t(px(0.5)).border_color(SEPARATOR)).child(row));
    bare_box().flex().flex_col().children(rows)
}

/// Whether a panel `at` of the way open shows nothing any more.
pub(super) fn gone(at: f32, open: bool) -> bool {
    at * (CARD_W + GAP) < 0.5 && !open
}

/// The panel's card beside the chat's, or over it when it `floats`, `at` of the way open.
pub(super) fn dock(id: &'static str, at: f32, floats: bool, bar: impl IntoElement, body: impl IntoElement) -> Stateful<Div> {
    let card = div()
        .w(px(CARD_W))
        .h_full()
        .flex_none()
        .flex()
        .flex_col()
        .overflow_hidden()
        .map(|d| if floats { d.bg(POPOVER).shadow(vec![ui::shadow(SHADOW, 12., 32.)]) } else { d.when_some(crate::panels::bare_card(), |d, fill| d.bg(fill)) })
        .border_1()
        .border_color(SEPARATOR)
        .rounded(px(CARD_RADIUS))
        .child(bar)
        .child(body);
    let gap = caption::drag_space(drag_area(div().w(px(GAP)).h_full().flex_none()));
    let dock = div().id(id).relative().w(px(at.max(0.) * (CARD_W + GAP))).h_full().flex_none().flex().overflow_hidden().child(gap).child(card);
    dock.when(floats, |d| d.absolute().top_0().right_0().occlude())
}

/// The bar over a panel: `lead`, then the button that shuts it, and the caption buttons when it holds them.
pub(super) fn bar(
    lead: impl IntoIterator<Item = AnyElement>,
    close: &'static str,
    holds_caption: bool,
    shut: impl Fn(&ClickEvent, &mut Window, &mut App) + 'static,
) -> Div {
    let close = ui::icon_button_sized(close, "x", 24., TEXT_2).tooltip(|window, cx| Tooltip::new(i18n::t("Close panel")).build(window, cx)).on_click(shut);
    let caption = holds_caption.then(caption::in_bar).flatten();
    div()
        .h(px(40.))
        .flex_none()
        .flex()
        .items_center()
        .gap(px(2.))
        .pl(px(crate::panels::TAB_INSET))
        .pr(px(6.))
        .border_b_1()
        .border_color(SEPARATOR)
        .children(lead)
        .child(caption::drag_space(div().flex_1().self_stretch()))
        .child(close)
        .children(caption.map(|c| c.self_stretch().mr(px(-6.))))
}

/// The caller adds the label.
pub(super) fn tab(id: &'static str, on: bool) -> Stateful<Div> {
    div()
        .id(id)
        .h(px(28.))
        .px(px(9.))
        .flex()
        .items_center()
        .rounded(px(8.))
        .cursor_pointer()
        .whitespace_nowrap()
        .text_size(px(13.))
        .font_weight(FontWeight::MEDIUM)
        .map(|d| if on { d.bg(FILL_2).text_color(TEXT) } else { d.text_color(TEXT_3).hover(|s| s.bg(FILL_1).text_color(TEXT_BODY)) })
}

/// The button in a card's top-right corner for the panel beside it.
pub(super) fn panel_toggle(id: &'static str, open: bool) -> Stateful<Div> {
    ui::icon_button_sized(id, "sidebar-right", 24., if open { TEXT } else { TEXT_2 })
        .when(open, |d| d.bg(FILL_2))
        .tooltip(move |window, cx| Tooltip::new(i18n::t(if open { "Hide panel" } else { "Show panel" })).build(window, cx))
}

impl Desktop {
    /// The button of a bot's panel.
    pub(super) fn bot_panel_toggle(&self, cx: &mut Context<Self>) -> Stateful<Div> {
        panel_toggle("bot-panel-toggle", self.bot_panel_open()).on_click(cx.listener(|this, _: &ClickEvent, window, cx| this.toggle_bot_panel(window, cx)))
    }

    /// The card beside the chat, springing open and shut; nothing once it is shut.
    pub(super) fn bot_panel(&mut self, bot: &Bot, window: &mut Window, cx: &mut Context<Self>) -> Option<AnyElement> {
        let (open, floats) = (self.bot_panel_open(), self.panel_floats());
        if self.bots.glide.tick(if open { 1. } else { 0. }, Instant::now(), cx.reduce_motion() || self.capturing) {
            window.request_animation_frame();
        }
        let at = self.bots.glide.at();
        if gone(at, open) {
            return None;
        }
        let bar = self.panel_bar(cx);
        let page = match self.bots.page {
            // A list that scrolls itself: a bot's threads only grow in number.
            Page::Threads => None,
            Page::Memory => Some(self.bot_memory_page(bot, cx)),
            Page::Automations => Some(self.bot_automations_page(bot, cx)),
            Page::Tools => Some(self.bot_tools_page(bot, cx)),
            Page::Settings => Some(self.bot_settings_page(bot, window, cx)),
        };
        let body = match page {
            None => div().flex_1().min_h_0().child(self.bot_threads_page(bot, cx)).into_any_element(),
            Some(page) => div()
                .id(SharedString::from(format!("bot-panel-{}-{:?}", bot.id, self.bots.page)))
                .flex_1()
                .min_h_0()
                .overflow_y_scroll()
                .pt(px(12.))
                .px(px(12.))
                .pb(px(20.))
                .flex()
                .flex_col()
                .child(page)
                .into_any_element(),
        };
        Some(dock("bot-panel", at, floats, bar, body).into_any_element())
    }

    fn panel_bar(&self, cx: &mut Context<Self>) -> Div {
        let tabs: Vec<_> = PAGES.into_iter().map(|(page, label)| self.panel_tab(page, label, cx).into_any_element()).collect();
        let shut = cx.listener(|this, _: &ClickEvent, window, cx| this.toggle_bot_panel(window, cx));
        bar(tabs, "bot-panel-close", self.bots.holds_caption(self.bot_panel_open()), shut)
    }

    fn panel_tab(&self, page: Page, label: &'static str, cx: &mut Context<Self>) -> Stateful<Div> {
        let on = page == self.bots.page;
        tab(label, on)
            .map(|d| match page {
                // Five names don't fit the panel's width.
                Page::Settings => {
                    d.child(icon("settings", 15., if on { TEXT } else { TEXT_3 })).tooltip(move |window, cx| Tooltip::new(i18n::t(label)).build(window, cx))
                }
                _ => d.child(i18n::t(label)),
            })
            .on_click(cx.listener(move |this, _: &ClickEvent, _, cx| this.open_bot_page(page, cx)))
    }

    pub(super) fn toggle_bot_panel(&mut self, window: &mut Window, cx: &mut Context<Self>) {
        let shut = self.bot_panel_open();
        self.show_bot_panel(!shut, cx);
        if shut {
            self.focus_bot_body(window, cx);
        }
    }
}
