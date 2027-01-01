use super::beside::ChatPane;
use super::face::{Looks, face};
use super::logic::{Phase, Tab, Tabs};
use super::menu::Menu;
use super::tab_row::{Item, RowTab};
use super::threads::mark;
use crate::desktop::chrome::drag_area;
use crate::desktop::{Desktop, caption};
use crate::panels::strip::close_over;
use agents::bots::Bot;
use gpui_kit::prelude::FluentBuilder as _;
use gpui_kit::*;
use theme::*;

const TAB_MAX: f32 = 240.;
pub(super) const BAR_H: f32 = 40.;
/// A thread's tab narrows down to this before the row scrolls.
const TAB_MIN: f32 = 128.;

impl Desktop {
    /// The Bots page: one bot's chat with the tools open beside it, and its panel.
    pub(crate) fn bots_page(&mut self, window: &mut Window, cx: &mut Context<Self>) -> Div {
        if let Some(group) = self.group_shown().filter(|_| !self.bots.all).cloned() {
            return self.group_page(&group, window, cx);
        }
        self.name_bot_field(window, cx);
        self.measure_bots(window, cx);
        let bot = self.bot_shown().filter(|_| !self.bots.all).cloned();
        let Some(bot) = bot else {
            let (strip, body) = match self.bots.all {
                true => (self.bots_bar(Some("All bots"), cx), self.bots_grid(cx).into_any_element()),
                false => (self.bots_bar(None, cx), self.no_bots(cx)),
            };
            return crate::panels::shell([div().size_full().min_w_0().flex().flex_col().child(strip).child(body).into_any_element()], None);
        };
        let tabs = super::tabs_of(&self.bots, &self.agents, &bot.id);
        // Before the card, whose strip holds the caption buttons only when the panel doesn't.
        let panel = self.bot_panel(&bot, window, cx);
        let shows = self.chat_shows();
        let chat = ChatPane {
            tabs: self.bot_tabs(&bot, &tabs, shows, cx),
            after: Some(self.tool_plus(Menu::NewTab, "bot-new-tab", cx)),
            body: shows.then(|| self.bot_body(&bot, tabs.at(), window, cx)),
            panel: self.bot_panel_toggle(cx),
        };
        crate::panels::shell([self.chat_card(chat, window, cx)], panel)
    }

    fn bots_bar(&self, title: Option<&'static str>, cx: &mut Context<Self>) -> Div {
        let (pad, toggle) = self.bar_start(6., cx);
        let bar = top_bar(pad)
            .children(toggle)
            .children(title.map(|t| div().px(px(10.)).text_size(px(13.)).font_weight(FontWeight::MEDIUM).child(i18n::t(t))))
            .child(caption::drag_space(div().flex_1().self_stretch()));
        with_caption(bar)
    }

    fn no_bots(&self, cx: &mut Context<Self>) -> AnyElement {
        let new = ui::button("bots-first", ui::Variant::Primary, Some("plus"), i18n::t("New bot"))
            .mt(px(10.))
            .on_click(cx.listener(|this, _: &ClickEvent, window, cx| this.new_bot(window, cx)));
        div()
            .flex_1()
            .flex()
            .flex_col()
            .items_center()
            .justify_center()
            .gap(px(8.))
            .text_center()
            .child(face(Looks::nth(0), 84.))
            .child(div().mt(px(6.)).text_size(px(16.)).font_weight(FontWeight::SEMIBOLD).child(i18n::t("Make your first bot")))
            .child(
                div()
                    .max_w(px(360.))
                    .text_size(px(13.))
                    .line_height(px(19.))
                    .text_color(TEXT_3)
                    .child(i18n::t("Give it a job. You talk to it in one chat, and it starts a thread for each piece of work.")),
            )
            .child(new)
            .into_any_element()
    }

    /// The bot's tabs, the one it is at lit while the chat's pane `shows`.
    fn bot_tabs(&self, bot: &Bot, tabs: &Tabs, shows: bool, cx: &mut Context<Self>) -> Vec<RowTab> {
        let tab = |(i, t): (usize, &Tab)| RowTab {
            item: Item::Chat(t.clone()),
            least: (*t != Tab::Chat).then_some(TAB_MIN),
            face: self.bot_tab(i, t, shows && t == tabs.at(), bot, cx),
        };
        tabs.iter().enumerate().map(tab).collect()
    }

    fn bot_tab(&self, i: usize, tab: &Tab, on: bool, bot: &Bot, cx: &mut Context<Self>) -> Stateful<Div> {
        let ink = if on { TEXT } else { TEXT_2 };
        let glyph = |name: &str| icon(name, 14., ink).into_any_element();
        let (lead, label, state) = match tab {
            Tab::Chat => (face(Looks::of(bot), 16.).into_any_element(), bot.name.clone(), None),
            Tab::Thread(id) => {
                let now = self.thread_now(id);
                let phase = now.map(|t| t.phase).filter(|p| !matches!(p, Phase::Idle | Phase::Done));
                (glyph("conversation"), now.map(|t| t.title()).unwrap_or_default(), phase.map(|p| mark(("bot-tab-mark", i), p, 14.)))
            }
        };
        let (open, close, middle) = (tab.clone(), tab.clone(), tab.clone());
        let shuts = *tab != Tab::Chat;
        let shut = shuts.then(|| {
            tab_close(("bot-tab-close", i)).on_click(cx.listener(move |this, _: &ClickEvent, window, cx| {
                cx.stop_propagation();
                this.close_bot_tab(&close, window, cx);
            }))
        });
        tab_face(("bot-tab", i), on, lead, label, state, shut)
            .map(|d| match tab.clone() {
                Tab::Thread(id) => {
                    let menu = cx.listener(move |this, e: &MouseDownEvent, _, cx| this.bot_menu_at(Menu::Thread(id.clone()), e.position, cx));
                    d.on_mouse_down(MouseButton::Right, menu)
                }
                Tab::Chat => d,
            })
            .on_click(cx.listener(move |this, _: &ClickEvent, window, cx| this.open_bot_tab(open.clone(), window, cx)))
            .on_mouse_down(MouseButton::Middle, cx.listener(move |this, _: &MouseDownEvent, window, cx| this.close_bot_tab(&middle, window, cx)))
    }

    fn bot_body(&mut self, bot: &Bot, tab: &Tab, window: &mut Window, cx: &mut Context<Self>) -> AnyElement {
        match tab {
            Tab::Chat => self.bot_talk(bot, "", window, cx).into_any_element(),
            Tab::Thread(id) => self.thread_view(id, bot, window, cx).into_any_element(),
        }
    }
}

/// What shuts a tab, shown by `tab_face` under the pointer.
pub(super) fn tab_close(id: impl Into<ElementId>) -> Stateful<Div> {
    ui::control(div().id(id))
        .size(px(18.))
        .flex()
        .flex_none()
        .items_center()
        .justify_center()
        .rounded(px(5.))
        .hover(|s| s.bg(FILL_3))
        .child(icon("x", 11., TEXT_3))
}

/// A tab in the strip over a chat, or over the tools beside it: `on` screen, with `state` after its label.
pub(super) fn tab_face(
    id: impl Into<ElementId>,
    on: bool,
    lead: AnyElement,
    label: String,
    state: Option<AnyElement>,
    shut: Option<Stateful<Div>>,
) -> Stateful<Div> {
    let shut = shut.map(|b| close_over(b, if on { FILL_3 } else { FILL_1 }).invisible().group_hover("bot-tab", |s| s.visible()));
    ui::control(div().id(id))
        .group("bot-tab")
        .relative()
        .h(px(28.))
        .max_w(px(TAB_MAX))
        .px(px(8.))
        .flex()
        .items_center()
        .gap(px(6.))
        .rounded(px(7.))
        .cursor_pointer()
        .text_size(px(13.))
        .font_weight(FontWeight::MEDIUM)
        .when(on, |d| d.bg(FILL_3).text_color(TEXT))
        .when(!on, |d| d.text_color(TEXT_2).hover(|s| s.bg(FILL_1).text_color(TEXT_BODY)))
        .child(lead)
        .child(div().flex_1().min_w_0().truncate().child(label))
        .children(state)
        .children(shut)
}

/// The bar over a chat, `pad` from the left.
pub(super) fn top_bar(pad: f32) -> Div {
    drag_area(div()).h(px(BAR_H)).flex_none().pl(px(pad)).pr(px(6.)).flex().items_center().gap(px(2.)).border_b_1().border_color(SEPARATOR)
}

/// `bar` ending in the caption buttons where it holds them.
pub(super) fn with_caption(bar: Div) -> Div {
    match caption::in_bar() {
        Some(buttons) => bar.pr_0().child(buttons.self_stretch()),
        None => bar,
    }
}

/// A button the size a panel's rows take.
pub(super) fn small(id: impl Into<ElementId>, v: ui::Variant, label: impl IntoElement) -> Stateful<Div> {
    ui::button(id, v, None, label).h(px(28.)).rounded(px(14.)).text_size(px(12.5))
}
