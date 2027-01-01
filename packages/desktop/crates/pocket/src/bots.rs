//! The Bots page: a list of teammates, each with one lasting chat, the threads it starts, and what it remembers.

mod arrival;
mod automate;
mod beside;
mod chat;
mod create;
mod dialog;
mod duplicate;
mod face;
mod find;
mod fold;
mod folders;
mod follow;
mod group;
mod list;
mod logic;
mod memory;
mod menu;
mod model;
mod naming;
mod outbox;
mod page;
mod panel;
mod pictures;
mod prs;
mod settings;
mod tab_row;
mod threads;
mod tidied;
mod tools;
mod work;

use crate::composer::Composer;
use crate::desktop::Desktop;
use crate::desktop::chrome::Screen;
use crate::glide::Glide;
use crate::status::Status;
use agents::bot_chat::Message;
use agents::bots::{Bot, BotEvent, Edit, Memory, Verb};
use agents::{Agents, Summary};
use beside::Half;
pub(crate) use beside::LEAST as BESIDE_LEAST;
use dialog::Dialog;
use gpui_kit::component::input::{InputEvent, InputState, TextareaState};
use gpui_kit::*;
use logic::{Section, Tab, Tabs, ThreadNow, failed_for_good};
pub(crate) use menu::AGENTS;
use menu::Menu;
use std::cell::RefCell;
use std::collections::{HashMap, HashSet};
use std::rc::Rc;
use store::Store;
use workspace::Tab as PaneTab;

/// The page's own keys.
pub(crate) const CONTEXT: &str = "Bots";

/// What the panel beside the chat shows.
#[derive(Clone, Copy, Debug, PartialEq)]
enum Page {
    Threads,
    Memory,
    Automations,
    Tools,
    Settings,
}

pub(crate) struct Bots {
    /// Every bot as a grid, in place of the one on screen.
    all: bool,
    tabs: HashMap<String, Tabs>,
    page: Page,
    /// How far the row of tabs is scrolled.
    strip: ScrollHandle,
    /// How far the panel's list of threads is.
    threads: UniformListScrollHandle,
    /// Whether the panel is open while it lies over the card, which it never starts as.
    over: bool,
    /// The bots made since the app started whose panel, with nothing in it yet, the user has yet to open.
    fresh: HashSet<String>,
    /// How open the panel is, 0 to 1.
    glide: Glide,
    pub(crate) menu: Option<Menu>,
    /// Where the menu was asked for with a right click; `None` hangs it from its button.
    menu_at: Option<Point<Pixels>>,
    flyout: menu::Flyout,
    /// The row or card under the pointer, whose mascot stirs.
    hovered: Option<SharedString>,
    /// The menu of the models the bot on screen can run.
    models: Entity<Composer>,
    pub(crate) dialog: Option<Dialog>,
    fields: Fields,
    /// What `fields.title` holds the name of.
    named: Option<settings::Named>,
    memory: HashMap<String, Memory>,
    tools: tools::ToolsState,
    editing_soul: bool,
    folded: HashSet<Section>,
    /// The long texts shown whole.
    unfolded: HashSet<String>,
    making: Vec<create::Making>,
    /// The threads and the lines to remember that the user asked for and no answer came to yet.
    asked: Vec<chat::Asked>,
    /// The bot just made, on its way from its sheet to its chat.
    arrival: Option<arrival::Arrival>,
    /// Where the sheet draws the mascot, and where a chat nothing was said in does.
    preview: arrival::Place,
    landing: arrival::Place,
    /// The mascot that arrived last, and its bot: it goes on in the chat from where its way there left it.
    landed: Option<(String, Rc<RefCell<face::Actor>>)>,
    talks: chat::Talks,
    work: work::Work,
    prs: prs::Prs,
    made: chat::Made,
    groups: group::Groups,
    naming: naming::Naming,
    beside: beside::Beside,
    find: find::Find,
    emoji: chat::emoji::Emoji,
    previews: chat::preview::Previews,
    going: outbox::Going,
    pictures: Entity<pictures::Pictures>,
}

struct Fields {
    /// A dialog's name.
    name: Entity<InputState>,
    /// A dialog's longer text.
    text: Entity<TextareaState>,
    /// An automation's check.
    check: Entity<TextareaState>,
    /// An automation's time of day.
    time: Entity<InputState>,
    /// The name in the bot's settings.
    title: Entity<InputState>,
    soul: Entity<TextareaState>,
    remember: Entity<InputState>,
}

impl Bots {
    pub(crate) fn new(store: &Store, window: &mut Window, cx: &mut Context<Desktop>) -> (Self, Vec<Subscription>) {
        let fields = Fields {
            name: cx.new(|cx| InputState::new(window, cx)),
            text: cx.new(|cx| TextareaState::new(window, cx).auto_grow(3, 8)),
            check: cx.new(|cx| TextareaState::new(window, cx).auto_grow(1, 5).placeholder("gh issue list --search 'is:open created:>2026-12-01'")),
            time: cx.new(|cx| InputState::new(window, cx).placeholder(crate::automations::logic::DEFAULT_TIME)),
            title: cx.new(|cx| InputState::new(window, cx)),
            soul: cx.new(|cx| TextareaState::new(window, cx).auto_grow(10, 24)),
            remember: cx.new(|cx| InputState::new(window, cx).placeholder(i18n::t("Add something to remember"))),
        };
        let models = model::picker(window, cx);
        let (groups, group_subs) = group::Groups::new(window, cx);
        let (find, find_sub) = find::Find::new(window, cx);
        let (emoji, emoji_sub) = chat::emoji::Emoji::new(window, cx);
        let (tools, tool_subs) = tools::ToolsState::new(window, cx);
        let copies = store.home().join("host-images");
        let pictures = cx.new(|_| pictures::Pictures::new(copies));
        let mut subs = vec![
            find_sub,
            emoji_sub,
            cx.subscribe_in(&models, window, Desktop::on_bot_models),
            cx.observe(&models, |_, _, cx| cx.notify()),
            cx.subscribe(&models.read(cx).search.clone(), |_, _, _: &InputEvent, cx| cx.notify()),
            cx.subscribe_in(&fields.name, window, |this, _, ev: &InputEvent, window, cx| match ev {
                InputEvent::PressEnter { .. } => this.submit_bot_dialog(window, cx),
                _ => cx.notify(),
            }),
            cx.subscribe(&fields.text, |_, _, _: &InputEvent, cx| cx.notify()),
            cx.subscribe(&fields.check, |_, _, _: &InputEvent, cx| cx.notify()),
            cx.subscribe(&fields.time, |_, _, _: &InputEvent, cx| cx.notify()),
            cx.subscribe_in(&fields.title, window, |this, _, ev: &InputEvent, window, cx| match ev {
                InputEvent::PressEnter { .. } => {
                    this.save_bot_name(cx);
                    window.focus(&this.root, cx);
                }
                InputEvent::Blur => this.save_bot_name(cx),
                _ => {}
            }),
            cx.subscribe_in(&fields.remember, window, |this, _, ev: &InputEvent, window, cx| {
                if let InputEvent::PressEnter { .. } = ev {
                    this.remember(window, cx);
                }
            }),
        ];
        subs.extend(group_subs);
        subs.extend(tool_subs);
        let bots = Self {
            all: false,
            tabs: HashMap::new(),
            page: Page::Threads,
            over: false,
            strip: ScrollHandle::new(),
            threads: UniformListScrollHandle::new(),
            fresh: HashSet::new(),
            glide: Glide::from(if store.bots.side_shut { 0. } else { 1. }).response(panel::RESPONSE),
            menu: None,
            menu_at: None,
            flyout: menu::Flyout::default(),
            hovered: None,
            models,
            dialog: None,
            fields,
            named: None,
            memory: HashMap::new(),
            tools,
            editing_soul: false,
            folded: HashSet::from([Section::Done]),
            unfolded: HashSet::new(),
            making: Vec::new(),
            asked: Vec::new(),
            arrival: None,
            preview: Default::default(),
            landing: Default::default(),
            landed: None,
            talks: HashMap::new(),
            work: work::Work::default(),
            prs: prs::Prs::default(),
            made: chat::Made::default(),
            groups,
            naming: naming::Naming::default(),
            beside: beside::Beside::default(),
            find,
            emoji,
            previews: Default::default(),
            going: outbox::Going::default(),
            pictures,
        };
        (bots, subs)
    }

    pub(crate) fn recolor(&mut self) {
        self.work.recolor();
    }

    /// Whether the user has something typed and not sent in `chat`.
    fn writes_in(&self, chat: &str, cx: &App) -> bool {
        self.talks.get(chat).is_some_and(|t| t.writes(cx))
    }

    pub(crate) fn menu_open(&self, cx: &App) -> bool {
        self.menu.is_some() || self.models.read(cx).draft.menu.is_some()
    }

    pub(crate) fn close_menus(&mut self, cx: &mut App) {
        self.menu = None;
        self.models.update(cx, |c, cx| c.shut_menu(cx));
    }

    pub(crate) fn shut_dialog(&mut self) {
        self.dialog = None;
        self.tools.shut_form();
    }

    /// Whether the panel holds the caption buttons, at the window's top-right, as `SidePanel::holds_caption`.
    fn holds_caption(&self, open: bool) -> bool {
        open && self.glide.at() >= 1.
    }

    /// Whether the panel, or a group's, is still on its way shut.
    fn panel_moving(&self) -> bool {
        !panel::gone(self.glide.at(), false) || self.groups.side_moving()
    }
}

/// The message `id` of `of`, a group, or a bot's main chat or thread, that a menu is about.
fn menu_message<'a>(agents: &'a Agents, of: &str, id: &str) -> Option<&'a Message> {
    let chats = agents.bots.threads(of).map(|t| t.id.as_str()).chain([of]);
    chats.filter_map(|c| agents.bots.chat(c)).flat_map(|c| &c.messages).find(|m| m.id == id)
}

/// `bot`'s tabs, without those of threads that are gone.
fn tabs_of(bots: &Bots, agents: &Agents, bot: &str) -> Tabs {
    let mut tabs = bots.tabs.get(bot).cloned().unwrap_or_default();
    tabs.retain(|t| !matches!(t, Tab::Thread(id) if agents.bots.thread(id).is_none()));
    tabs
}

impl Desktop {
    /// The bot on screen: the last one opened, else the first listed. `None` while a group is.
    fn bot_shown(&self) -> Option<&Bot> {
        if self.group_shown().is_some() {
            return None;
        }
        let at = self.store.bots.at.as_deref().and_then(|id| self.agents.bots.get(id));
        at.or_else(|| self.bots_listed().into_iter().next())
    }

    /// The bots in the order the list shows them, before it sorts them into folders.
    fn bots_listed(&self) -> Vec<&Bot> {
        self.store.bots.sorted(self.agents.bots.iter().collect(), |b| &b.id)
    }

    fn bot_online(&self, bot: &Bot) -> bool {
        self.machine_reach(hosts::session::untag(&bot.id).0) == project::start::Reach::Online
    }

    /// The bot's threads, the one that moved last first.
    fn bot_threads(&self, bot: &Bot) -> Vec<ThreadNow<'_>> {
        let online = self.bot_online(bot);
        let mut threads: Vec<ThreadNow> = self
            .agents
            .bots
            .iter()
            .find(|b| b.id == bot.id)
            .map_or(Vec::new(), |b| self.agents.bots.threads(&b.id).map(|t| ThreadNow::new(t, self.agents.get(&t.agent_id), online)).collect());
        threads.sort_by_key(|t| std::cmp::Reverse(t.moved_at()));
        threads
    }

    fn thread_now(&self, id: &str) -> Option<ThreadNow<'_>> {
        let thread = self.agents.bots.thread(id)?;
        let online = self.agents.bots.get(&thread.bot_id).is_some_and(|b| self.bot_online(b));
        Some(ThreadNow::new(thread, self.agents.get(&thread.agent_id), online))
    }

    /// Whether a bot waits for the user, for the dot on the page's button.
    pub(crate) fn bots_wait(&self) -> bool {
        self.agents.bots.iter().any(|b| {
            let chat = self.agents.get(&b.agent_id).filter(|_| self.bot_online(b)).and_then(Status::of);
            chat == Some(Status::NeedsYou) || failed_for_good(chat, b.limited_until) || self.bot_threads(b).iter().any(|t| t.phase.wants_you())
        }) || self.agents.bots.groups().any(|g| self.group_waits(g))
    }

    /// The chat the page's body shows: a bot's main chat by the bot's id, a thread or a group by its own.
    pub(crate) fn bot_body_chat(&self) -> Option<String> {
        if let Some(g) = self.group_shown().filter(|_| !self.bots.all) {
            return Some(g.id.clone());
        }
        let bot = self.bot_shown().filter(|_| !self.bots.all)?;
        match tabs_of(&self.bots, &self.agents, &bot.id).at() {
            Tab::Chat => Some(bot.id.clone()),
            Tab::Thread(id) => Some(id.clone()),
        }
    }

    /// The session behind `chat`, a bot or a thread.
    pub(crate) fn chat_session(&self, chat: &str) -> Option<&Summary> {
        let bots = &self.agents.bots;
        self.agents.get(bots.thread(chat).map(|t| &t.agent_id).or_else(|| bots.get(chat).map(|b| &b.agent_id))?)
    }

    /// The terminals of the sessions whose chats the Bots page shows.
    pub(crate) fn bots_terms(&self) -> Vec<String> {
        if !self.chat_shows() {
            return Vec::new();
        }
        if let Some(g) = self.group_shown().filter(|_| !self.bots.all) {
            return self.group_seats(g).map(|(_, a)| a.terminal_id.clone()).collect();
        }
        self.bot_body_chat().and_then(|c| self.chat_session(&c)).map(|a| a.terminal_id.clone()).into_iter().collect()
    }

    /// Gives the keys to `chat`, or to the page for `None`.
    fn focus_bot_chat(&mut self, chat: Option<&str>, window: &mut Window, cx: &mut Context<Self>) {
        self.terminal.focused = None;
        self.release_page(cx);
        match chat {
            Some(chat) => self.talk(chat, window, cx).focus(window, cx),
            None => window.focus(&self.root, cx),
        }
        cx.notify();
    }

    /// Brings the tab on screen into its row, and gives its chat the keys.
    fn focus_bot_body(&mut self, window: &mut Window, cx: &mut Context<Self>) {
        // What it found is of the chat that was here.
        if self.bots.menu == Some(menu::Menu::Find) {
            self.bots.menu = None;
        }
        self.reveal_tab(Half::Chat);
        let chat = self.bot_body_chat();
        self.focus_bot_chat(chat.as_deref(), window, cx);
    }

    pub(crate) fn open_bots(&mut self, window: &mut Window, cx: &mut Context<Self>) {
        self.close_menus(cx);
        self.new_form.update(cx, |f, cx| f.set_shown(false, cx));
        self.screen = Screen::Bots;
        self.bots.hovered = None;
        self.focus_bot_body(window, cx);
    }

    /// Back to the sessions, with the keys in the pane they show rather than in a chat left behind on another page.
    pub(crate) fn go_home(&mut self, window: &mut Window, cx: &mut Context<Self>) {
        self.screen = Screen::Sessions;
        self.leave_bots(window, cx);
        cx.notify();
    }

    /// Gives the keys back to the pane the sessions show, which the Bots page took them from.
    pub(crate) fn leave_bots(&mut self, window: &mut Window, cx: &mut Context<Self>) {
        if self.terminal.focused.is_some() {
            return;
        }
        match self.pane_tab(self.focused_pane(cx), cx) {
            Some(PaneTab::Term(t)) => self.focus_chat_or_terminal(t, window, cx),
            _ => window.focus(&self.root, cx),
        }
    }

    pub(crate) fn leave_unoffered_bots(&mut self) {
        if self.screen == Screen::Bots && !self.agents.bots_offered() {
            self.screen = Screen::Sessions;
        }
    }

    /// Shows `bot`, or the group of that id, in place of the one on screen.
    fn pick_bot(&mut self, bot: &str) {
        self.bots.all = false;
        let panel = self.bot_panel_open();
        if self.store.bots.at.as_deref() != Some(bot) {
            self.bots.editing_soul = false;
            self.bots.groups.leave();
            self.store.bots.at = Some(bot.to_string());
        }
        if self.bot_panel_open() != panel {
            self.snap_panel();
        }
        self.ask_panel();
    }

    /// Asks for what the panel's page shows, when that isn't sent on its own.
    fn ask_panel(&self) {
        self.ask_facts();
        match self.bots.page {
            Page::Memory => self.ask_memory(),
            Page::Tools => self.ask_tools(),
            Page::Threads | Page::Automations | Page::Settings => {}
        }
    }

    fn open_bot(&mut self, bot: &str, window: &mut Window, cx: &mut Context<Self>) {
        self.pick_bot(bot);
        self.save_soon(cx);
        self.focus_bot_body(window, cx);
    }

    fn open_bot_tab(&mut self, tab: Tab, window: &mut Window, cx: &mut Context<Self>) {
        let Some(bot) = self.bot_shown().map(|b| b.id.clone()) else { return };
        if let Tab::Thread(id) = &tab {
            self.show_changes_of(id, cx);
        }
        self.bots.tabs.entry(bot).or_default().open(tab);
        self.turn_to_chat();
        self.focus_bot_body(window, cx);
    }

    fn close_bot_tab(&mut self, tab: &Tab, window: &mut Window, cx: &mut Context<Self>) {
        let Some(bot) = self.bot_shown().map(|b| b.id.clone()) else { return };
        self.bots.tabs.entry(bot).or_default().close(tab);
        self.focus_bot_body(window, cx);
    }

    /// Goes to the next or the previous tab; false away from a bot.
    pub(crate) fn step_bot_tab(&mut self, by: isize, window: &mut Window, cx: &mut Context<Self>) -> bool {
        let Some(bot) = self.bot_shown().filter(|_| self.screen == Screen::Bots && !self.bots.all).map(|b| b.id.clone()) else { return false };
        self.bots.tabs.entry(bot).or_default().step(by);
        if let Some(thread) = self.bot_body_chat().filter(|chat| self.agents.bots.thread(chat).is_some()) {
            self.show_changes_of(&thread, cx);
        }
        self.turn_to_chat();
        self.focus_bot_body(window, cx);
        true
    }

    /// Shows the bot that `thread` is of, which a group's chat isn't.
    fn pick_bot_of(&mut self, thread: &str) {
        if let Some(bot) = self.agents.bots.thread(thread).map(|t| t.bot_id.clone()) {
            self.pick_bot(&bot);
        }
    }

    /// Shows a bot's thread in a tab of its own, which a panel lying over it leaves to it.
    fn open_thread(&mut self, thread: &str, window: &mut Window, cx: &mut Context<Self>) {
        self.pick_bot_of(thread);
        self.bots.over = false;
        self.open_bot_tab(Tab::Thread(thread.to_string()), window, cx);
    }

    fn bot_panel_open(&self) -> bool {
        if self.panel_floats() {
            return self.bots.over;
        }
        !self.store.bots.side_shut && !self.bot_shown().is_some_and(|b| self.bots.fresh.contains(&b.id))
    }

    fn show_bot_panel(&mut self, open: bool, cx: &mut Context<Self>) {
        if let Some(bot) = self.bot_shown().filter(|_| open).map(|b| b.id.clone()) {
            self.bots.fresh.remove(&bot);
        }
        if self.panel_floats() {
            self.bots.over = open;
        } else {
            self.store.bots.side_shut = !open;
            self.save_soon(cx);
        }
        cx.notify();
    }

    fn open_bot_page(&mut self, page: Page, cx: &mut Context<Self>) {
        self.bots.page = page;
        self.ask_panel();
        self.show_bot_panel(true, cx);
    }

    /// Opens the Bots page on session `id`: the one behind a bot's main chat or a thread, or one they delegated to.
    /// False for any other session.
    pub(crate) fn open_bot_session(&mut self, id: &str, window: &mut Window, cx: &mut Context<Self>) -> bool {
        let Some(session) = logic::bot_session(&self.agents.list, id) else { return false };
        let Some(bot) = self.agents.bots.get(&session.bot_id).cloned() else { return false };
        let thread = self.agents.bots.thread_of(&session.id).map(|t| t.id.clone());
        let group = self.agents.bots.group_of(&session.id).map(|g| g.id.clone());
        self.close_menus(cx);
        self.new_form.update(cx, |f, cx| f.set_shown(false, cx));
        self.screen = Screen::Bots;
        self.bots.hovered = None;
        self.pick_bot(group.as_ref().unwrap_or(&bot.id));
        match thread {
            Some(thread) => self.open_thread(&thread, window, cx),
            None if group.is_some() => {
                self.turn_to_chat();
                self.focus_bot_body(window, cx);
            }
            None => self.open_bot_tab(Tab::Chat, window, cx),
        }
        self.save_soon(cx);
        true
    }

    /// Esc on the page: shuts what is open over it, else stops the turn of the chat being typed in.
    pub(crate) fn escape_bots(&mut self, window: &mut Window, cx: &mut Context<Self>) -> bool {
        let was = std::mem::take(&mut self.bots.editing_soul)
            || std::mem::take(&mut self.bots.all)
            || self.leave_typed_talk(window, cx)
            || self.group_shown().is_some() && self.bots.groups.shut_side();
        cx.notify();
        was
    }

    /// Sends `verb` for `bot`, saying so when its computer can't be reached.
    fn ask_bot(&self, bot: &str, verb: Verb, cx: &mut Context<Self>) -> bool {
        self.asked(bot, self.outbox.bot(bot, verb), cx)
    }

    /// Whether what was asked of the bot or group `id` was `sent`, saying so when its computer can't be reached.
    fn asked(&self, id: &str, sent: bool, cx: &mut Context<Self>) -> bool {
        if !sent {
            let host = hosts::session::untag(id).0.map(|h| self.host_name(h)).unwrap_or_default();
            self.fail(i18n::tf("{} is offline", &[&host]), cx);
        }
        sent
    }

    fn edit_bot(&self, bot: &str, edit: Edit, cx: &mut Context<Self>) {
        self.ask_bot(bot, Verb::Update(edit), cx);
    }

    fn pause_bot(&mut self, bot: &str, cx: &mut Context<Self>) {
        let Some(b) = self.agents.bots.get(bot).cloned() else { return };
        if self.ask_bot(bot, Verb::Pause { paused: !b.paused }, cx) {
            self.tell(if b.paused { i18n::tf("{} is back", &[&b.name]) } else { i18n::tf("{} is paused", &[&b.name]) }, cx);
        }
    }

    fn delete_bot(&mut self, bot: &str, cx: &mut Context<Self>) {
        if self.ask_bot(bot, Verb::Delete {}, cx) {
            self.store.bots.forget(bot);
            self.bots.tabs.remove(bot);
            self.bots.memory.remove(bot);
            self.bots.tools.forget(bot);
            self.bots.talks.remove(bot);
            self.bots.beside.retain(|chat| chat != bot);
            self.store.save();
        }
    }

    pub(crate) fn on_bot(&mut self, ev: BotEvent, window: &mut Window, cx: &mut Context<Self>) {
        if matches!(ev, BotEvent::List { .. } | BotEvent::Groups(_)) {
            let bots = &self.agents.bots;
            self.bots.beside.retain(|chat| bots.get(chat).is_some() || bots.group(chat).is_some());
            self.chats_listed(cx);
            self.open_asked_thread(window, cx);
        }
        match ev {
            BotEvent::Created { bot, .. } => self.bot_created(&bot, cx),
            BotEvent::CreateFailed { bot, reason } => self.bot_not_created(&bot, reason, window, cx),
            BotEvent::Failed(reason) => self.fail(reason, cx),
            BotEvent::Refused { of, reason } => {
                self.give_back_asked(&of, window, cx);
                self.fail(reason, cx);
            }
            BotEvent::Remembered(bot) => self.bot_remembered(&bot, cx),
            BotEvent::Memory { bot, memory } => _ = self.bots.memory.insert(bot, memory),
            BotEvent::MemoryChanged(bot) => {
                if self.bots.page == Page::Memory && self.bot_shown().is_some_and(|b| b.id == bot) {
                    self.ask_memory();
                }
            }
            BotEvent::Facts { group, facts } => self.bots.groups.hold_facts(group, facts),
            BotEvent::FactsChanged(group) => self.facts_changed(&group),
            BotEvent::Tools { bot, tools } => self.bots.tools.hold(bot, *tools),
            BotEvent::ToolsChanged(bot) => {
                if self.bots.page == Page::Tools && self.bot_shown().is_some_and(|b| b.id == bot) {
                    self.ask_tools();
                }
            }
            BotEvent::ToolSaved { bot, name, failed } => self.tool_saved(&bot, &name, failed, window, cx),
            BotEvent::ServerTested { bot, server, tools } => self.bots.tools.tested(&bot, &server, tools),
            BotEvent::Tidied { bot, failed } => match failed {
                Some(reason) => self.fail(reason, cx),
                None => {
                    let name = self.agents.bots.get(&bot).map(|b| b.name.clone()).unwrap_or_default();
                    self.tell(i18n::tf("{} tidied its memory", &[&name]), cx);
                }
            },
            // A new link lists them again, and what changed while there was none is in no other event.
            BotEvent::List { .. } => self.ask_panel(),
            BotEvent::Groups(_) => self.group_made(window, cx),
            BotEvent::Folders { source, .. } => self.hand_over_folders(&source),
            BotEvent::GroupNotCreated { group, reason } => self.group_not_made(&group, reason, cx),
            BotEvent::Sent(message) => self.settle_held(&message, None, cx),
            BotEvent::Unsent { message, reason } => self.settle_held(&message, Some(&reason), cx),
            BotEvent::Found { search, messages, older } => self.found(search, messages, older, cx),
            BotEvent::Waiting(_)
            | BotEvent::Chat { .. }
            | BotEvent::Said { .. }
            | BotEvent::Doing { .. }
            | BotEvent::GroupSaid { .. }
            | BotEvent::GroupDoing { .. }
            | BotEvent::FollowUps { .. } => {}
        }
        cx.notify();
    }
}
