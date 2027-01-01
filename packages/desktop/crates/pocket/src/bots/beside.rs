//! A bot's or a group's card: its chat, and the tools open with it, which are the code its threads changed, their pull
//! requests, web pages, and files.

use super::logic::bot_session;
use super::menu::Menu;
use super::page::{tab_close, tab_face, top_bar, with_caption};
use super::panel::{CARD_W, GAP, RESPONSE};
use super::tab_row::{Item, RowTab};
use crate::browser::view::BESIDE;
use crate::desktop::chrome::{Column, SEAM, Screen, move_area, seam_handle};
use crate::desktop::{Desktop, caption};
use crate::fs::fs_for;
use crate::git_ui::diff::detail::BOTS_PREVIEW;
use crate::glide::Glide;
use crate::panels::tools::{tool_tile, tools_face, tools_pop};
use crate::panels::{CHAT_MIN_W, TAB_INSET, expand_face};
use crate::slide::Slide;
use crate::util::basename;
use gpui_kit::component::tooltip::Tooltip;
use gpui_kit::prelude::FluentBuilder as _;
use gpui_kit::*;
use std::collections::HashMap;
use std::path::Path;
use std::time::Instant;
use theme::*;
use workspace::Panel;
use workspace::tree::Axis;

/// The narrowest the tools get beside the chat.
pub(crate) const LEAST: f32 = 340.;

#[derive(Clone, Debug, PartialEq)]
pub(super) enum View {
    Changes,
    Prs,
    /// By the browser tab's id.
    Web(u64),
    /// By its path.
    File(SharedString),
}

impl View {
    fn of(panel: Panel) -> Option<Self> {
        match panel {
            Panel::Changes => Some(View::Changes),
            Panel::PullRequest => Some(View::Prs),
            _ => None,
        }
    }
}

/// A pane of the card.
#[derive(Clone, Copy, Debug, Default, PartialEq)]
pub(super) enum Half {
    #[default]
    Chat,
    Tools,
}

/// How the card is shared out.
#[derive(Clone, Copy, Debug, PartialEq)]
enum Shape {
    /// All of it for the tab picked last, the chat's or a tool's.
    Whole(Half),
    /// The tools, this wide, right of the chat.
    Split(f32),
}

impl Shape {
    fn shows(self, half: Half) -> bool {
        match self {
            Shape::Split(_) => true,
            Shape::Whole(h) => h == half,
        }
    }
}

/// The tools open with one chat.
#[derive(Default, Debug)]
pub(super) struct Views {
    pub(super) open: Vec<View>,
    pub(super) at: usize,
    /// The card's tabs as the user last dragged them; empty until then.
    pub(super) order: Vec<Item>,
    /// Whose tab was picked last.
    front: Half,
    /// Whether the user has the tools stand beside the chat.
    split: bool,
}

impl Views {
    pub(super) fn at(&self) -> Option<View> {
        self.open.get(self.at).cloned()
    }

    /// The page a browser's key goes to: the one at hand, else the first opened.
    fn page(&self) -> Option<u64> {
        self.open.get(self.at).into_iter().chain(&self.open).find_map(|v| if let View::Web(id) = v { Some(*id) } else { None })
    }

    /// Shows `view`, opened last if it wasn't.
    fn show(&mut self, view: View) {
        self.at = self.open.iter().position(|v| *v == view).unwrap_or_else(|| {
            self.open.push(view);
            self.open.len() - 1
        });
        self.front = Half::Tools;
    }

    /// Closes `view`; one closed on screen leaves the one before it there, and the last one gives the chat the card.
    fn close(&mut self, view: &View) {
        let Some(i) = self.open.iter().position(|v| v == view) else { return };
        self.open.remove(i);
        if i <= self.at {
            self.at = self.at.saturating_sub(1);
        }
        if self.open.is_empty() {
            *self = Self::default();
        }
    }

    /// Splits the card, or gives all of it to `half`.
    fn split(&mut self, half: Half) {
        (self.split, self.front) = (!self.split, half);
    }

    /// How a card `room` wide is shared out, the tools `asked` wide by the user.
    fn shape(&self, room: f32, asked: Option<f32>) -> Shape {
        let most = room - CHAT_MIN_W;
        if !self.split || most < LEAST {
            return Shape::Whole(self.front);
        }
        Shape::Split(asked.unwrap_or(room / 2.).clamp(LEAST, most))
    }
}

/// Whether a card `room` wide has none to spare for the panel to stand beside it.
fn floats(room: f32, split: bool) -> bool {
    room - (CARD_W + GAP) < CHAT_MIN_W + if split { LEAST } else { 0. }
}

/// The chat, as its page draws it.
pub(super) struct ChatPane {
    pub(super) tabs: Vec<RowTab>,
    /// What follows the tabs while no tool's do.
    pub(super) after: Option<AnyElement>,
    /// `None` while a tool has the card.
    pub(super) body: Option<AnyElement>,
    /// The button of the panel beside the card.
    pub(super) panel: Stateful<Div>,
}

pub(super) struct Beside {
    /// By the bot's or the group's id.
    views: HashMap<String, Views>,
    /// The width the card has with no panel beside it, as last drawn.
    room: f32,
    /// How far the tools just split off have grown to their width.
    born: Option<Glide>,
    pub(super) strip: ScrollHandle,
    /// The tab held in a row, or sliding home in it.
    pub(super) drag: Option<(Half, Slide)>,
}

impl Default for Beside {
    fn default() -> Self {
        Self { views: HashMap::new(), room: f32::MAX, born: None, strip: ScrollHandle::new(), drag: None }
    }
}

impl Beside {
    /// Drops what is beside the chats `keep` refuses, and the pages with it.
    pub(super) fn retain(&mut self, keep: impl Fn(&str) -> bool) {
        self.views.retain(|chat, _| keep(chat));
    }
}

impl Desktop {
    /// The bot or the group the Bots page is on.
    pub(crate) fn chat_home(&self) -> Option<String> {
        if self.screen != Screen::Bots || self.bots.all {
            return None;
        }
        self.group_shown().map(|g| g.id.clone()).or_else(|| self.bot_shown().map(|b| b.id.clone()))
    }

    pub(super) fn views(&self) -> Option<&Views> {
        self.bots.beside.views.get(&self.chat_home()?)
    }

    pub(super) fn views_mut(&mut self) -> Option<&mut Views> {
        self.bots.beside.views.get_mut(&self.chat_home()?)
    }

    fn tools_open(&self) -> bool {
        self.views().is_some_and(|v| !v.open.is_empty())
    }

    /// Takes in the room there is, before anything of the page is drawn.
    pub(super) fn measure_bots(&mut self, window: &Window, cx: &App) {
        self.bots.beside.room = f32::from(window.viewport_size().width) - self.lead_width(cx) - 2. * GAP;
    }

    /// Whether the panel would lie over the card, for want of room beside it.
    pub(super) fn panel_floats(&self) -> bool {
        floats(self.bots.beside.room, self.views().is_some_and(|v| v.split))
    }

    /// Whether the panel of the bot or the group on screen is open.
    pub(super) fn side_open(&self) -> bool {
        if self.group_shown().is_some() { self.group_side_open() } else { self.bot_panel_open() }
    }

    fn shape(&self) -> Shape {
        let docked = self.side_open() && !self.panel_floats();
        let room = self.bots.beside.room - if docked { CARD_W + GAP } else { 0. };
        self.views().map_or(Shape::Whole(Half::Chat), |v| v.shape(room, self.widths[Column::Beside as usize]))
    }

    /// Whether the chat is on screen, rather than a tool in its place.
    pub(super) fn chat_shows(&self) -> bool {
        self.shape().shows(Half::Chat)
    }

    /// Whether the tools' tabs follow the chat's in one strip.
    pub(super) fn tabs_joined(&self) -> bool {
        self.tools_open() && matches!(self.shape(), Shape::Whole(_))
    }

    /// Brings the chat back where a tool stood in its place.
    pub(super) fn turn_to_chat(&mut self) {
        if let Some(v) = self.views_mut() {
            v.front = Half::Chat;
        }
    }

    /// The tool on screen, in the chat's place or beside it.
    pub(super) fn view_shown(&self) -> Option<View> {
        self.views()?.at().filter(|_| self.shape().shows(Half::Tools))
    }

    /// The browser tab on screen beside a bot's or a group's chat.
    pub(crate) fn page_beside(&self, cx: &App) -> Option<u64> {
        match self.view_shown().filter(|_| !self.link_covers(cx))? {
            View::Web(id) => Some(id),
            View::Changes | View::Prs | View::File(_) => None,
        }
    }

    /// The file on screen beside a bot's or a group's chat, or in its place.
    pub(crate) fn file_beside(&self) -> Option<&str> {
        let views = self.views().filter(|_| self.shape().shows(Half::Tools))?;
        match views.open.get(views.at)? {
            View::File(path) => Some(path),
            _ => None,
        }
    }

    /// Opens the file at `path` with the chat on screen, once it is seen to be there: a page of this machine in a browser tab.
    pub(super) fn open_file_beside(&mut self, path: String, window: &mut Window, cx: &mut Context<Self>) {
        let Some(home) = self.chat_home() else { return };
        cx.spawn_in(window, async move |this, cx| {
            let (path, there) = cx.background_spawn(async move { (path.clone(), fs_for(&path).is_file(Path::new(&path))) }).await;
            if !there {
                return;
            }
            this.update_in(cx, |this, window, cx| {
                if !(web::IN_APP && chat::is_html(&path) && hosts::split(&path).0.is_none()) {
                    return this.show_view(home, View::File(path.into()), cx);
                }
                let url = web::file_url(&path);
                let shows = |v: &&View| matches!(v, View::Web(id) if this.browsers.tabs.get(id).is_some_and(|b| b.url == url));
                match this.views().and_then(|v| v.open.iter().find(shows)).cloned() {
                    Some(view) => this.show_view(home, view, cx),
                    None => this.open_browser(Some(url), window, cx),
                }
            })
            .ok();
        })
        .detach();
    }

    /// Whether the panel lies over the card, and so over a page in it.
    pub(crate) fn panel_covers_page(&self) -> bool {
        self.chat_home().is_some() && self.panel_floats() && (self.side_open() || self.bots.panel_moving())
    }

    /// Every browser tab beside a chat, on screen or not.
    pub(crate) fn pages_beside(&self) -> impl Iterator<Item = u64> {
        self.bots.beside.views.values().flat_map(|v| &v.open).filter_map(|v| if let View::Web(id) = v { Some(*id) } else { None })
    }

    /// The bot or the group on screen that `agent` works for: in its chat, in a thread of it, or for a session of these.
    pub(crate) fn caller_home(&self, agent: &str) -> Option<String> {
        let home = self.chat_home()?;
        let session = bot_session(&self.agents.list, agent)?;
        let bots = &self.agents.bots;
        let seat = bots.group_of(&session.id);
        let works = match bots.group(&home) {
            Some(g) => {
                let thread = bots.thread_of(&session.id);
                seat.is_some_and(|s| s.id == g.id) || thread.is_some_and(|t| self.group_threads(g).contains(&t.id))
            }
            None => session.bot_id == home && seat.is_none(),
        };
        works.then_some(home)
    }

    fn show_view(&mut self, home: String, view: View, cx: &mut Context<Self>) {
        self.open_view(home, view, Half::Tools, cx);
    }

    /// Opens `view` with the chat of `home`, all of the card going to `front` unless it is split.
    fn open_view(&mut self, home: String, view: View, front: Half, cx: &mut Context<Self>) {
        let views = self.bots.beside.views.entry(home).or_default();
        views.show(view);
        views.front = front;
        self.reveal_tab(Half::Tools);
        self.uncover_card(cx);
    }

    /// Shuts what lay over the card before it was shared out anew: a panel, and the search of a chat no longer on screen.
    fn uncover_card(&mut self, cx: &mut Context<Self>) {
        self.bots.over = false;
        if self.panel_floats() {
            self.bots.groups.shut_side();
        }
        if !self.chat_shows() && self.bots.menu == Some(Menu::Find) {
            self.bots.menu = None;
        }
        cx.notify();
    }

    /// Whether the user is writing in the chat on screen, or searching it.
    pub(crate) fn busy_in_chat(&self, cx: &App) -> bool {
        self.chat_shows() && (self.bots.menu == Some(Menu::Find) || self.bot_body_chat().is_some_and(|chat| self.bots.writes_in(&chat, cx)))
    }

    /// Opens browser tab `id` with the chat of `home`: in its place, unless an agent opened it while the user is busy there.
    pub(crate) fn hold_page(&mut self, home: String, id: u64, cx: &mut Context<Self>) {
        let agents = self.browsers.tabs.get(&id).is_some_and(|b| b.controlled.get());
        let front = if agents && self.busy_in_chat(cx) { Half::Chat } else { Half::Tools };
        self.open_view(home, View::Web(id), front, cx);
    }

    /// Shows the code of `thread`, of the chat on screen, or for `None` that of the thread last shown there.
    pub(super) fn show_code(&mut self, thread: Option<&str>, cx: &mut Context<Self>) {
        let Some(home) = self.chat_home() else { return };
        if let Some(thread) = thread {
            self.show_changes_of(thread, cx);
        }
        self.show_view(home, View::Changes, cx);
    }

    /// Shows the panel as the chat just picked has it, at once.
    pub(super) fn snap_panel(&mut self) {
        self.bots.beside.born = None;
        self.bots.glide = Glide::from(if self.bot_panel_open() { 1. } else { 0. }).response(RESPONSE);
    }

    /// Opens the tool `panel` with the chat on screen: a browser anew, any other where it already is.
    pub(super) fn open_bot_tool(&mut self, panel: Panel, window: &mut Window, cx: &mut Context<Self>) {
        match (View::of(panel), self.chat_home()) {
            (Some(view), Some(home)) => self.show_view(home, view, cx),
            _ => self.open_browser(None, window, cx),
        }
    }

    /// A tool's key, which shuts its tab once that is on screen but leaves a browser open; false away from a chat.
    pub(crate) fn toggle_bot_tool(&mut self, panel: Panel, window: &mut Window, cx: &mut Context<Self>) -> bool {
        let Some(home) = self.chat_home() else { return false };
        if self.overlay.is_some() {
            return true;
        }
        match (View::of(panel), self.views().and_then(Views::page)) {
            (Some(view), _) if self.view_shown().as_ref() == Some(&view) => self.close_view(&view, window, cx),
            (Some(_), _) => self.open_bot_tool(panel, window, cx),
            (None, Some(id)) if panel == Panel::Browser => {
                self.show_view(home, View::Web(id), cx);
                self.focus_web_tab(id, window, cx);
            }
            (None, None) if panel == Panel::Browser => self.open_bot_tool(panel, window, cx),
            (None, _) => {}
        }
        true
    }

    /// Splits the card between the chat and its tools, or gives all of it to the one in use; false away from a chat.
    pub(crate) fn zoom_bot_pane(&mut self, window: &Window, cx: &mut Context<Self>) -> bool {
        if self.chat_home().is_none() {
            return false;
        }
        let page = self.page_beside(cx).is_some() && self.browsers.focus.contains_focused(window, cx);
        let box_has_keys = self.bot_body_chat().and_then(|c| self.bots.talks.get(&c)).is_some_and(|t| t.input.read(cx).focus_handle(cx).is_focused(window));
        let front = match self.views() {
            Some(_) if page => Half::Tools,
            Some(v) if !(box_has_keys && v.split) => v.front,
            _ => Half::Chat,
        };
        self.split_card(front, cx);
        true
    }

    fn split_card(&mut self, half: Half, cx: &mut Context<Self>) {
        let Some(v) = self.views_mut().filter(|v| !v.open.is_empty()) else { return };
        v.split(half);
        self.reveal_tab(Half::Tools);
        self.bots.beside.born = self.views().is_some_and(|v| v.split).then(|| Glide::from(0.).response(RESPONSE));
        self.uncover_card(cx);
    }

    fn close_view(&mut self, view: &View, window: &mut Window, cx: &mut Context<Self>) {
        let Some(v) = self.views_mut() else { return };
        v.close(view);
        let keys = !self.chat_shows() || self.browsers.focus.contains_focused(window, cx);
        match self.page_beside(cx).filter(|_| keys) {
            Some(next) => self.focus_web_tab(next, window, cx),
            None => self.focus_bot_body(window, cx),
        }
        cx.notify();
    }

    /// Closes the tool that has the whole card, or the page beside the chat while it has the keys; false when there is neither.
    pub(crate) fn close_shown_view(&mut self, window: &mut Window, cx: &mut Context<Self>) -> bool {
        let keys = self.browsers.focus.contains_focused(window, cx);
        let Some(view) = self.view_shown().filter(|v| !self.chat_shows() || keys && matches!(v, View::Web(_))) else { return false };
        self.close_view(&view, window, cx);
        true
    }

    /// The Tools menu, in the card's top-right corner.
    fn bot_tools(&self, cx: &mut Context<Self>) -> Div {
        let open = self.bots.menu == Some(Menu::Tools);
        self.hang_bot_menu(Menu::Tools, tools_face(open), 30., true, cx).flex_none()
    }

    pub(super) fn bot_tools_view(&self, cx: &mut Context<Self>) -> Stateful<Div> {
        let open = |panel| View::of(panel).is_some_and(|v| self.views().is_some_and(|views| views.open.contains(&v)));
        let tiles = TOOLS.map(|(panel, label)| {
            tool_tile(panel, i18n::t(label), open(panel), cx).on_click(cx.listener(move |this, _: &ClickEvent, window, cx| {
                this.bots.menu = None;
                this.open_bot_tool(panel, window, cx);
                cx.notify();
            }))
        });
        tools_pop(tiles.into())
    }

    /// A chat's card: `chat` or one of its tools under the tabs of both, or the two side by side.
    pub(super) fn chat_card(&mut self, chat: ChatPane, window: &mut Window, cx: &mut Context<Self>) -> AnyElement {
        let shape = self.shape();
        let still = cx.reduce_motion() || self.capturing;
        let grown = self.bots.beside.born.as_mut().map(|g| (g.tick(1., Instant::now(), still), g.at()));
        match grown {
            Some((true, _)) => window.request_animation_frame(),
            _ => self.bots.beside.born = None,
        }
        let grown = grown.filter(|(moving, _)| *moving).map_or(1., |(_, at)| at.clamp(0., 1.));
        let ChatPane { tabs, after, body, panel } = chat;
        let find = body.is_some().then(|| self.find_over(cx)).flatten();
        let tool = shape.shows(Half::Tools).then(|| self.tool_body(window, cx));
        let pane = |strip: Div, body: Option<AnyElement>| div().relative().size_full().min_w_0().flex().flex_col().child(strip).children(body);
        let wide = match shape {
            Shape::Split(wide) => wide,
            Shape::Whole(half) => {
                let (tools, after, button) = if self.tools_open() {
                    (self.tool_tabs(half == Half::Tools, cx), Some(self.beside_plus(cx)), self.split_button(cx))
                } else {
                    (Vec::new(), after, None)
                };
                let row = self.tab_row(Half::Chat, tabs.into_iter().chain(tools).collect(), window, cx);
                let strip = self.pane_strip(true, row, after, button, Some(panel), cx);
                return pane(strip, body.or(tool)).children(find).into_any_element();
            }
        };
        let whole = Some(self.whole_button(Half::Chat, cx));
        let row = self.tab_row(Half::Chat, tabs, window, cx);
        let strip = self.pane_strip(true, row, after, whole, None, cx);
        let left = div().flex_1().h_full().min_w_0().child(pane(strip, body).children(find));
        let tabs = self.tool_tabs(true, cx);
        let (row, plus) = (self.tab_row(Half::Tools, tabs, window, cx), Some(self.beside_plus(cx)));
        let whole = Some(self.whole_button(Half::Tools, cx));
        let strip = self.pane_strip(false, row, plus, whole, Some(panel), cx);
        // At its full width as it grows, so what is in it is laid out once.
        let inner = div().w(px(wide - 1.)).h_full().flex_none().child(pane(strip, tool));
        // The deferred handle paints above whatever lies over the card, so it would steal its clicks.
        let seam = (grown >= 1. && self.overlay.is_none() && !self.panel_covers_page()).then(|| {
            let grip = seam_handle("resize-beside", Axis::Row, |this: &mut Self, cx| this.reset_width(Column::Beside, cx), cx).left(px(-SEAM / 2.));
            deferred(grip.on_drag(Column::Beside, |_, _, _, cx| {
                cx.stop_propagation();
                cx.new(|_| EmptyView)
            }))
        });
        let right = div().relative().w(px(wide * grown)).h_full().flex_none().border_l_1().border_color(SEPARATOR);
        let right = right.child(div().size_full().flex().overflow_hidden().child(inner)).children(seam);
        div()
            .size_full()
            .flex()
            .child(left)
            .child(right)
            .on_drag_move(cx.listener(|this, e: &DragMoveEvent<Column>, _, cx| {
                if *e.drag(cx) == Column::Beside {
                    this.drag_edge(Column::Beside, f32::from(e.bounds.right() - e.event.position.x), cx);
                }
            }))
            .into_any_element()
    }

    /// The button that puts the tools beside the chat; none where there is no room.
    fn split_button(&self, cx: &mut Context<Self>) -> Option<Stateful<Div>> {
        if self.bots.beside.room < CHAT_MIN_W + LEAST {
            return None;
        }
        let button = ui::icon_button_sized("bot-split", "split-right", 24., TEXT_2)
            .tooltip(|window, cx| Tooltip::new(i18n::t("Split right")).build(window, cx))
            .on_click(cx.listener(|this, _: &ClickEvent, window, cx| {
                this.zoom_bot_pane(window, cx);
            }));
        Some(button)
    }

    /// The button that gives `half` the whole card.
    fn whole_button(&self, half: Half, cx: &mut Context<Self>) -> Stateful<Div> {
        expand_face(half as usize as _, false).on_click(cx.listener(move |this, _: &ClickEvent, _, cx| this.split_card(half, cx)))
    }

    /// The strip over a pane: its `row` of tabs and what comes `after` it, then the `button` that shares out the card, and in the card's top-right corner the Tools menu and the
    /// button of its `panel`.
    fn pane_strip(
        &self,
        first: bool,
        row: AnyElement,
        after: Option<AnyElement>,
        button: Option<Stateful<Div>>,
        panel: Option<Stateful<Div>>,
        cx: &mut Context<Self>,
    ) -> Div {
        let (pad, toggle) = if first { self.bar_start(TAB_INSET, cx) } else { (TAB_INSET, None) };
        let space = caption::drag_space(move_area(div().flex_1().min_w(px(16.)).self_stretch()));
        let bar = top_bar(pad).children(toggle).child(row).children(after).child(space).children(button);
        match panel {
            Some(panel) => with_caption(bar.child(self.bot_tools(cx)).child(panel)),
            None => bar,
        }
    }

    fn tool_body(&mut self, window: &mut Window, cx: &mut Context<Self>) -> AnyElement {
        match self.views().and_then(Views::at) {
            Some(View::Changes) => self.changes_beside(cx),
            Some(View::Prs) => self.prs_beside(cx),
            Some(View::Web(id)) => self.browser_view(BESIDE, id, window, cx).into_any_element(),
            Some(View::File(path)) => {
                let view = self.previewed(BOTS_PREVIEW, path.to_string(), cx);
                div().flex_1().min_h_0().min_w_0().flex().flex_col().child(view).into_any_element()
            }
            None => div().flex_1().into_any_element(),
        }
    }

    /// The tabs of the tools, the one they are at lit while they are `shown`.
    fn tool_tabs(&self, shown: bool, cx: &mut Context<Self>) -> Vec<RowTab> {
        let views = self.views();
        let at = views.and_then(Views::at).filter(|_| shown);
        let tabs = views.into_iter().flat_map(|v| v.open.clone()).enumerate().map(|(i, view)| {
            let on = at.as_ref() == Some(&view);
            let ink = if on { TEXT } else { TEXT_2 };
            let (lead, label, state) = match &view {
                View::Changes => {
                    let totals = self.chat_home().and_then(|home| self.bots.work.totals(&home)).filter(|(added, removed)| added + removed > 0);
                    (
                        icon("branch", 14., ink).into_any_element(),
                        i18n::t("Changes").to_string(),
                        totals.map(|(added, removed)| ui::diffstat(added, removed).into_any_element()),
                    )
                }
                View::Prs => (icon("pull-request", 14., ink).into_any_element(), i18n::t("Pull requests").to_string(), None),
                View::Web(id) => {
                    let page = self.browsers.tabs.get(id).filter(|b| !b.url.is_empty());
                    (icon("globe", 14., ink).into_any_element(), page.map_or_else(|| i18n::t("New tab").to_string(), |b| b.label().to_string()), None)
                }
                View::File(path) => (file_icon(path, false, false, 14.).into_any_element(), basename(path).to_string(), None),
            };
            let (item, closed, dropped) = (Item::Tool(view.clone()), view.clone(), view.clone());
            let shut = tab_close(("beside-tab-close", i)).on_click(cx.listener(move |this, _: &ClickEvent, window, cx| {
                cx.stop_propagation();
                this.close_view(&closed, window, cx);
            }));
            let face = tab_face(("beside-tab", i), on, lead, label, state, Some(shut))
                .on_click(cx.listener(move |this, _: &ClickEvent, window, cx| this.go_to_tool(view.clone(), window, cx)))
                .on_mouse_down(MouseButton::Middle, cx.listener(move |this, _: &MouseDownEvent, window, cx| this.close_view(&dropped, window, cx)));
            RowTab { item, least: None, face }
        });
        tabs.collect()
    }

    /// Goes to the open tool `view`.
    pub(super) fn go_to_tool(&mut self, view: View, window: &mut Window, cx: &mut Context<Self>) {
        let Some(home) = self.chat_home() else { return };
        self.show_view(home, view.clone(), cx);
        if let View::Web(id) = view {
            self.focus_web_tab(id, window, cx);
        }
    }

    fn beside_plus(&self, cx: &mut Context<Self>) -> AnyElement {
        self.tool_plus(Menu::Beside, "beside-new", cx)
    }

    /// A + whose `menu` lists the tools to open beside the chat.
    pub(super) fn tool_plus(&self, menu: Menu, id: &'static str, cx: &mut Context<Self>) -> AnyElement {
        let open = self.bots.menu.as_ref() == Some(&menu);
        let plus = ui::icon_button_sized(id, "plus", 24., TEXT_2)
            .when(open, |d| d.bg(FILL_3))
            .when(!open, |d| d.tooltip(|window, cx| Tooltip::new(i18n::t("Open a tab")).build(window, cx)));
        self.hang_bot_menu(menu, plus, 30., false, cx).flex_none().ml(px(2.)).into_any_element()
    }
}

/// What a chat's Tools menu opens.
pub(super) const TOOLS: [(Panel, &str); 3] = [(Panel::Browser, "Browser"), (Panel::Changes, "Changes"), (Panel::PullRequest, "Pull requests")];

#[cfg(test)]
mod tests {
    use super::{CARD_W, CHAT_MIN_W, GAP, Half, LEAST, Shape, View, Views, floats};

    fn with(views: &[View]) -> Views {
        let mut v = Views::default();
        views.iter().for_each(|view| v.show(view.clone()));
        v
    }

    #[test]
    fn a_tool_opens_once_and_a_closed_one_leaves_the_one_before_it_until_the_last_gives_the_chat_the_card() {
        let mut v = with(&[View::Changes, View::Web(1), View::Web(2), View::Changes]);
        assert_eq!((v.open.len(), v.at()), (3, Some(View::Changes)));
        v.show(View::Web(2));
        v.close(&View::Changes);
        assert_eq!(v.at(), Some(View::Web(2)), "one closed before it leaves the one on screen");
        v.close(&View::Web(2));
        assert_eq!(v.at(), Some(View::Web(1)));
        v.close(&View::Web(9));
        v.split(Half::Tools);
        v.close(&View::Web(1));
        assert_eq!((v.at(), v.shape(1200., None)), (None, Shape::Whole(Half::Chat)));
    }

    #[test]
    fn the_browsers_key_goes_to_the_page_at_hand_before_the_first_one() {
        let mut v = with(&[View::Web(1), View::Web(2)]);
        assert_eq!(v.page(), Some(2));
        v.show(View::Changes);
        assert_eq!((v.page(), with(&[View::Prs]).page()), (Some(1), None));
    }

    #[test]
    fn the_tab_picked_last_has_the_whole_card_until_the_user_splits_it() {
        let mut v = with(&[View::Changes]);
        assert_eq!(v.shape(1200., None), Shape::Whole(Half::Tools));
        v.front = Half::Chat;
        assert_eq!(v.shape(1200., None), Shape::Whole(Half::Chat));
        v.split(Half::Chat);
        assert_eq!(v.shape(1200., None), Shape::Split(600.));
        v.split(Half::Tools);
        assert_eq!(v.shape(1200., None), Shape::Whole(Half::Tools));
    }

    #[test]
    fn split_off_the_tools_take_half_the_card_until_dragged_and_leave_the_chat_its_least_width() {
        let mut v = with(&[View::Changes]);
        v.split(Half::Tools);
        let shape = |asked| v.shape(1200., asked);
        assert_eq!([shape(Some(10.)), shape(Some(2000.))], [Shape::Split(LEAST), Shape::Split(1200. - CHAT_MIN_W)]);
        let tight = CHAT_MIN_W + LEAST;
        assert_eq!([v.shape(tight, None), v.shape(tight - 1., None)], [Shape::Split(LEAST), Shape::Whole(Half::Tools)]);
    }

    #[test]
    fn the_panel_stands_beside_the_card_only_while_every_pane_keeps_its_least_width() {
        let fits = CHAT_MIN_W + CARD_W + GAP;
        assert_eq!([floats(fits, false), floats(fits - 1., false)], [false, true]);
        assert_eq!([floats(fits + LEAST, true), floats(fits + LEAST - 1., true)], [false, true]);
    }
}
