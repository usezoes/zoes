use super::Page;
use super::beside::TOOLS;
use super::chat::{EMOJI_W, QUICK_W};
use super::dialog::Dialog;
use super::folders::folder_mark;
use super::group::Side;
use crate::composer::launch::{access_rows, switch_choices};
use crate::desktop::Desktop;
use crate::models::{effort_label, model_or_default};
use crate::panels::tab_face::panel_icon;
use agents::bots::{Edit, TidyEvery, Verb};
use gpui_kit::prelude::FluentBuilder as _;
use gpui_kit::*;
use std::cell::Cell;
use std::rc::Rc;
use theme::*;
use workspace::Panel;

/// The agents a bot can run on.
pub(crate) const AGENTS: [&str; 2] = ["claude", "codex"];

/// The Bots page's menus, one open at a time.
#[derive(Clone, Debug, PartialEq)]
pub(crate) enum Menu {
    Bot(String),
    /// `Bot` with the folders its "Move to" offers beside it.
    Move(String),
    /// What there is to make, from a right click on the list.
    Add,
    Folder(String),
    Thread(String),
    /// The tools to open beside a chat, from the + after its tabs.
    NewTab,
    /// The same, from the + after the tools' tabs.
    Beside,
    /// The same, as tiles.
    Tools,
    Agent,
    Access,
    Project,
    Tidy,
    Changes,
    /// What a right click on a message of the bot or group `of` offers.
    Message {
        chat: String,
        of: String,
        message: String,
    },
    /// A few emoji for a message of the bot or group `of`.
    React {
        of: String,
        message: String,
    },
    /// All the emoji for it, in the place of `React` or `Message`.
    Emoji {
        of: String,
        message: String,
    },
    /// All the emoji, for the folder in the dialog.
    FolderIcon,
    /// The search of the chat on screen, which ⌘F opens.
    Find,
    /// The dialog's own pickers.
    Pick(Field),
}

#[derive(Clone, Copy, Debug, PartialEq)]
pub(crate) enum Field {
    Computer,
    When,
}

impl Menu {
    /// The menu whose button this one hangs from.
    pub(super) fn home(&self) -> Menu {
        match self {
            Menu::Move(bot) => Menu::Bot(bot.clone()),
            Menu::Emoji { of, message } => Menu::React { of: of.clone(), message: message.clone() },
            menu => menu.clone(),
        }
    }

    fn width(&self) -> f32 {
        match self {
            Menu::Access => 280.,
            Menu::Changes => 300.,
            Menu::Message { .. } | Menu::React { .. } => QUICK_W + 2. * PAD,
            Menu::Emoji { .. } | Menu::FolderIcon => EMOJI_W,
            _ => 220.,
        }
    }
}

const PAD: f32 = 5.;
/// Between a menu and the one that flies out of it.
const GAP: f32 = 4.;
/// How long the flyout stays while the pointer crosses another row on its way there.
const CROSSES: std::time::Duration = std::time::Duration::from_millis(180);

/// The menu that flies out of the one open, and the pointer on its way there.
#[derive(Default)]
pub(super) struct Flyout {
    at: Rc<Cell<Option<Bounds<Pixels>>>>,
    trail: Trail,
    /// Shuts it unless the pointer arrives in time.
    shuts: Option<Task<()>>,
}

/// Where the pointer was some way back, as one move of the mouse is too short to tell where it is going.
#[derive(Default)]
struct Trail {
    from: Point<Pixels>,
    at: Point<Pixels>,
}

impl Trail {
    fn moved(&mut self, to: Point<Pixels>) {
        if (to - self.at).magnitude() >= 8. {
            (self.from, self.at) = (self.at, to);
        }
    }
}

/// Whether the pointer went from `from` to `now` towards the near edge of `menu`.
fn heads_to(menu: Bounds<Pixels>, from: Point<Pixels>, now: Point<Pixels>) -> bool {
    let near = if from.x < menu.left() { menu.left() } else { menu.right() };
    let gone = (now.x - from.x) / (near - from.x);
    let edge = |y: Pixels| from.y + (y - from.y) * gone;
    gone > 0. && (edge(menu.top())..=edge(menu.bottom())).contains(&now.y)
}

/// How the menu open turns into another once the pointer is on one of its rows.
#[derive(Debug, PartialEq)]
enum Turn {
    Stay,
    Now,
    /// Unless the pointer reaches the flyout first, as it is only crossing the row.
    Soon,
}

impl Turn {
    fn of(open: Option<&Menu>, to: &Menu, crossing: bool) -> Self {
        match (open, to) {
            (Some(open), _) if open == to || open.home() != to.home() => Turn::Stay,
            (Some(Menu::Move(_)), _) if crossing => Turn::Soon,
            (Some(_), _) => Turn::Now,
            (None, _) => Turn::Stay,
        }
    }
}

/// `row` doing `act` once its menu has shut.
pub(super) fn acts(row: Stateful<Div>, act: impl Fn(&mut Desktop, &mut Window, &mut Context<Desktop>) + 'static, cx: &mut Context<Desktop>) -> AnyElement {
    row.on_click(cx.listener(move |this, _: &ClickEvent, window, cx| {
        this.bots.menu = None;
        act(this, window, cx);
        cx.notify();
    }))
    .into_any_element()
}

impl Desktop {
    /// `button` with `menu` hung `top` under it, from its right edge when `right`.
    pub(super) fn hang_bot_menu(&self, menu: Menu, button: Stateful<Div>, top: f32, right: bool, cx: &mut Context<Self>) -> Div {
        let open = self.bots.menu.as_ref().filter(|m| self.bots.menu_at.is_none() && m.home() == menu).cloned();
        let trigger = ui::popover_trigger(
            button,
            open.is_some(),
            cx.listener(move |this, _: &MouseDownEvent, window, cx| {
                this.close_menus(cx);
                (this.bots.menu, this.bots.menu_at) = (Some(menu.clone()), None);
                if menu == Menu::FolderIcon {
                    this.all_emoji(window, cx);
                }
                cx.notify();
            }),
        );
        let drop = open.map(|m| {
            let view = match m {
                Menu::Tools => self.bot_tools_view(cx).on_mouse_down_out(cx.listener(|this, _: &MouseDownEvent, _, cx| {
                    this.bots.menu = None;
                    cx.notify();
                })),
                Menu::React { .. } => self.bot_menu_view(&m, cx).rounded_full(),
                _ => self.bot_menu_view(&m, cx),
            };
            let body = ui::menu_in("bot-menu-in", view);
            match m {
                Menu::Emoji { .. } => over(body, right),
                _ if right => ui::dropdown_right(top, body),
                _ => ui::dropdown(top, body),
            }
        });
        div().relative().min_w_0().child(trigger).children(drop)
    }

    /// Opens `menu` where a right click landed.
    pub(super) fn bot_menu_at(&mut self, menu: Menu, at: Point<Pixels>, cx: &mut Context<Self>) {
        self.close_menus(cx);
        (self.bots.menu, self.bots.menu_at) = (Some(menu), Some(at));
        cx.notify();
    }

    /// Opens `menu` where the right click lands, and not that of what lies under it.
    pub(super) fn opens_menu(menu: Menu, cx: &mut Context<Self>) -> impl Fn(&MouseDownEvent, &mut Window, &mut App) + 'static {
        cx.listener(move |this, e: &MouseDownEvent, _, cx| {
            cx.stop_propagation();
            this.bot_menu_at(menu.clone(), e.position, cx);
        })
    }

    /// The menu a right click opened.
    pub(super) fn bot_context_menu(&self, cx: &mut Context<Self>) -> Option<AnyElement> {
        let (menu, at) = (self.bots.menu.as_ref()?, self.bots.menu_at?);
        let body = ui::menu_in("bot-context-in", self.bot_menu_view(menu, cx));
        Some(deferred(anchored().position(at).snap_to_window_with_margin(px(8.)).child(body)).with_priority(1).into_any_element())
    }

    /// `menu`, beside the one it flies out of when there is one.
    fn bot_menu_view(&self, menu: &Menu, cx: &mut Context<Self>) -> Stateful<Div> {
        if matches!(menu, Menu::Emoji { .. } | Menu::FolderIcon) {
            return self.emoji_view(menu, cx);
        }
        let flown = self.bots.flyout.at.clone();
        let (home, at) = (menu.home(), flown.clone());
        let flyout = (home != *menu).then(|| {
            let panel = menu_panel("bot-flyout", menu, self.menu_rows(menu, None, cx)).on_hover(cx.listener(|this, over: &bool, _, _| {
                if *over {
                    this.bots.flyout.shuts = None;
                }
            }));
            fly_out(home.width(), div().on_children_prepainted(move |drawn, _, _| at.set(drawn.first().copied())).child(panel))
        });
        if flyout.is_none() {
            flown.set(None);
        }
        let rows = self.menu_rows(&home, flyout, cx);
        let follow = cx.listener(|this, e: &MouseMoveEvent, _, _| this.bots.flyout.trail.moved(e.position));
        menu_panel("bot-menu", &home, rows).on_mouse_move(follow).on_mouse_down_out(cx.listener(move |this, e: &MouseDownEvent, _, cx| {
            if !flown.get().is_some_and(|b| b.contains(&e.position)) {
                this.bots.menu = None;
                cx.notify();
            }
        }))
    }

    /// Turns the menu open into `to` while the pointer is on the row this is for.
    fn turns_to(to: Menu, cx: &mut Context<Self>) -> impl Fn(&bool, &mut Window, &mut App) + 'static {
        cx.listener(move |this, over: &bool, window, cx| {
            if !*over {
                return;
            }
            let flyout = &mut this.bots.flyout;
            flyout.shuts = None;
            let crossing = flyout.at.get().is_some_and(|menu| heads_to(menu, flyout.trail.from, window.mouse_position()));
            match Turn::of(this.bots.menu.as_ref(), &to, crossing) {
                Turn::Stay => {}
                Turn::Now => {
                    this.bots.menu = Some(to.clone());
                    cx.notify();
                }
                Turn::Soon => {
                    let to = to.clone();
                    this.bots.flyout.shuts = Some(cx.spawn(async move |this, cx| {
                        cx.background_executor().timer(CROSSES).await;
                        this.update(cx, |this, cx| {
                            if Turn::of(this.bots.menu.as_ref(), &to, false) != Turn::Stay {
                                this.bots.menu = Some(to);
                                cx.notify();
                            }
                        })
                        .ok();
                    }));
                }
            }
        })
    }

    /// `flyout` is what flies out of a bot's menu.
    fn menu_rows(&self, menu: &Menu, flyout: Option<Div>, cx: &mut Context<Self>) -> Vec<AnyElement> {
        match menu {
            Menu::Bot(id) => self.bot_rows(id, flyout, cx),
            Menu::Move(bot) => self.move_rows(bot, cx),
            Menu::Add => {
                let group = self
                    .groups_offered()
                    .then(|| acts(ui::menu_row("group-new", "people", "New group chat", None), |this, window, cx| this.new_bot_group(window, cx), cx));
                let bot = acts(ui::menu_row("bot-new", "bot", "New bot", None), |this, window, cx| this.new_bot(window, cx), cx);
                [bot].into_iter().chain(group).chain([new_folder_row(None, cx)]).collect()
            }
            Menu::Folder(name) => folder_rows(name, cx),
            Menu::Thread(id) => self.thread_rows(id, cx),
            Menu::NewTab | Menu::Beside => tool_rows(cx),
            // Drawn by `bot_tools_view`, `find_over` and `emoji_view`.
            Menu::Tools | Menu::Find | Menu::Emoji { .. } | Menu::FolderIcon => Vec::new(),
            Menu::Agent => self.bot_agent_rows(cx),
            Menu::Access => self.bot_access_rows(cx),
            Menu::Project => self.bot_project_rows(cx),
            Menu::Tidy => self.bot_tidy_rows(cx),
            Menu::Changes => self.bot_changes_rows(cx),
            Menu::Message { chat, of, message } => self.message_rows(chat, of, message, cx),
            Menu::React { of, message } => vec![self.quick_emoji(of, message, cx).into_any_element()],
            Menu::Pick(field) => self.pick_rows(*field, cx),
        }
    }

    /// The menu of a bot, or of a group, which can't be paused.
    fn bot_rows(&self, bot: &str, flyout: Option<Div>, cx: &mut Context<Self>) -> Vec<AnyElement> {
        let paused = self.agents.bots.get(bot).is_some_and(|b| b.paused);
        let is_group = self.agents.bots.group(bot).is_some();
        let own = || bot.to_string();
        let (settings, pause, folder, delete) = (own(), own(), own(), own());
        let home = || Menu::Bot(own());
        let to_folder = ui::menu_row("bot-move", "folder", "Move to", None)
            .when(flyout.is_some(), |d| d.bg(FILL_2))
            .child(icon("chevron-right", 12., TEXT_3))
            .on_hover(Self::turns_to(Menu::Move(own()), cx))
            .on_click(cx.listener(move |this, _: &ClickEvent, _, cx| {
                this.bots.menu = Some(Menu::Move(folder.clone()));
                cx.notify();
            }));
        let settings = acts(
            ui::menu_row("bot-settings", "settings", "Settings", None).on_hover(Self::turns_to(home(), cx)),
            move |this, window, cx| {
                this.open_bot(&settings, window, cx);
                if is_group {
                    this.bots.groups.show(Side::About);
                } else {
                    this.open_bot_page(Page::Settings, cx);
                }
            },
            cx,
        );
        let pause = (!is_group).then(|| {
            acts(
                ui::menu_row("bot-pause", if paused { "play" } else { "status-paused" }, if paused { "Resume" } else { "Pause" }, None)
                    .on_hover(Self::turns_to(home(), cx)),
                move |this, _, cx| this.pause_bot(&pause, cx),
                cx,
            )
        });
        let from = own();
        let duplicate = (!is_group).then(|| {
            acts(
                ui::menu_row("bot-duplicate", "copy", "Duplicate…", None).on_hover(Self::turns_to(home(), cx)),
                move |this, window, cx| this.duplicate_bot(&from, window, cx),
                cx,
            )
        });
        let delete = acts(
            ui::danger_row("bot-delete", "trash", "Delete…").on_hover(Self::turns_to(home(), cx)),
            move |this, window, cx| {
                let dialog = if is_group { Dialog::DeleteGroup(delete.clone()) } else { Dialog::Delete(delete.clone()) };
                this.open_bot_dialog(dialog, window, cx);
            },
            cx,
        );
        let to_folder = div().relative().child(to_folder).children(flyout).into_any_element();
        [settings].into_iter().chain(pause).chain(duplicate).chain([to_folder, ui::menu_divider().into_any_element(), delete]).collect()
    }

    fn move_rows(&self, bot: &str, cx: &mut Context<Self>) -> Vec<AnyElement> {
        let at = self.agents.bots.folder_of(bot);
        let to = |folder: &str| {
            let (bot, folder) = (bot.to_string(), folder.to_string());
            move |this: &mut Self, _: &mut Window, cx: &mut Context<Self>| this.put_in_folder(&bot, &folder, cx)
        };
        let mut rows: Vec<AnyElement> = (self.agents.bots.folders().iter().enumerate())
            .map(|(i, f)| {
                let on = at.is_some_and(|at| at.is(&f.name));
                acts(folder_pick(("bot-folder", i), folder_mark(&f.icon, &f.color, 15.), &f.name, on), to(&f.name), cx)
            })
            .collect();
        rows.push(acts(folder_pick("bot-no-folder", icon("folder", 14., TEXT_2), i18n::t("No folder"), at.is_none()), to(""), cx));
        rows.push(ui::menu_divider().into_any_element());
        rows.push(new_folder_row(Some(bot.to_string()), cx));
        rows
    }

    fn thread_rows(&self, id: &str, cx: &mut Context<Self>) -> Vec<AnyElement> {
        let done = self.agents.bots.thread(id).is_some_and(|t| t.done);
        let own = || id.to_string();
        let (rename, mark, delete) = (own(), own(), own());
        let mut rows = Vec::new();
        rows.push(acts(
            ui::menu_row("thread-rename", "pencil", "Rename…", None),
            move |this, window, cx| this.open_bot_dialog(Dialog::Rename(rename.clone()), window, cx),
            cx,
        ));
        rows.push(acts(
            ui::menu_row("thread-done", if done { "redo" } else { "check" }, if done { "Reopen" } else { "Mark done" }, None),
            move |this, _, cx| this.ask_thread(Verb::ThreadDone { thread_id: mark.clone(), done: !done }, cx),
            cx,
        ));
        rows.push(ui::menu_divider().into_any_element());
        rows.push(acts(
            ui::danger_row("thread-delete", "trash", "Delete…"),
            move |this, window, cx| this.open_bot_dialog(Dialog::DeleteThread(delete.clone()), window, cx),
            cx,
        ));
        rows
    }

    fn bot_agent_rows(&self, cx: &mut Context<Self>) -> Vec<AnyElement> {
        let Some(bot) = self.bot_shown().cloned() else { return Vec::new() };
        let edit = |edit: Edit| {
            let id = bot.id.clone();
            move |this: &mut Self, _: &mut Window, cx: &mut Context<Self>| this.edit_bot(&id, edit.clone(), cx)
        };
        let mut rows = vec![ui::menu_label("Agent").into_any_element()];
        rows.extend(AGENTS.into_iter().map(|p| {
            // The other agent knows neither this one's models nor its efforts.
            let change = Edit { provider: Some(p.into()), model: Some(String::new()), effort: Some(String::new()), ..Edit::default() };
            acts(ui::menu_pick(("bot-agent", p.len()), provider_icon(p, 14., TEXT_2), provider_name(p), bot.provider == p), edit(change), cx)
        }));
        let models: Vec<String> = self.offered_models(&bot.provider).iter().map(|m| m.value.clone()).filter(|m| !m.is_empty()).collect();
        rows.extend([ui::menu_divider().into_any_element(), ui::menu_label("Model").into_any_element()]);
        rows.extend(std::iter::once(String::new()).chain(models).enumerate().map(|(i, m)| {
            let listed = self.listed_model(&bot.provider, &m).map(|l| l.name.clone()).filter(|n| !n.is_empty());
            let label = listed.unwrap_or_else(|| model_or_default(&m));
            acts(ui::menu_pick_text(("bot-model", i), &label, bot.model == m), edit(Edit { model: Some(m), ..Edit::default() }), cx)
        }));
        let efforts = self.launch_efforts(&bot.provider, &bot.model);
        if !efforts.is_empty() {
            rows.extend([ui::menu_divider().into_any_element(), ui::menu_label("Effort").into_any_element()]);
            rows.extend(std::iter::once(String::new()).chain(efforts).enumerate().map(|(i, e)| {
                acts(ui::menu_pick_text(("bot-effort", i), &effort_label(&e), bot.effort == e), edit(Edit { effort: Some(e), ..Edit::default() }), cx)
            }));
        }
        rows
    }

    fn bot_access_rows(&self, cx: &mut Context<Self>) -> Vec<AnyElement> {
        let Some(bot) = self.bot_shown().cloned() else { return Vec::new() };
        let id = bot.id;
        let pick = Rc::new(move |this: &mut Self, access: String, cx: &mut Context<Self>| {
            this.bots.menu = None;
            this.edit_bot(&id, Edit { access: Some(access), ..Edit::default() }, cx);
            cx.notify();
        });
        access_rows("bot-access", switch_choices(), &bot.access, pick, cx)
    }

    /// `None`, then each project on the computer `host`, as `row` picks it.
    pub(super) fn project_choices(
        &self,
        host: Option<&str>,
        at: &str,
        pick: impl Fn(&mut Self, String, &mut Context<Self>) + Clone + 'static,
        cx: &mut Context<Self>,
    ) -> Vec<AnyElement> {
        let mut rows = {
            let pick = pick.clone();
            let row = ui::menu_pick("bot-project-none", icon("minus", 14., TEXT_2), i18n::t("None"), at.is_empty());
            vec![acts(row, move |this, _, cx| pick(this, String::new(), cx), cx)]
        };
        let projects: Vec<String> = self.projects(cx).into_iter().filter(|p| hosts::split(p).0 == host).collect();
        rows.extend(projects.into_iter().enumerate().map(|(i, p)| {
            let pick = pick.clone();
            let row = ui::menu_pick(("bot-project", i), icon("folder", 14., TEXT_2), &self.repo_name(&p), at == p);
            acts(row, move |this, _, cx| pick(this, p.clone(), cx), cx)
        }));
        rows
    }

    fn bot_project_rows(&self, cx: &mut Context<Self>) -> Vec<AnyElement> {
        let Some(bot) = self.bot_shown().cloned() else { return Vec::new() };
        let host = hosts::session::untag(&bot.id).0.map(str::to_string);
        let id = bot.id;
        self.project_choices(
            host.as_deref(),
            &bot.project,
            move |this, project, cx| this.edit_bot(&id, Edit { project: Some(project), ..Edit::default() }, cx),
            cx,
        )
    }

    fn bot_tidy_rows(&self, cx: &mut Context<Self>) -> Vec<AnyElement> {
        let Some(bot) = self.bot_shown().cloned() else { return Vec::new() };
        let pick = |(row, often): (&'static str, TidyEvery)| {
            let id = bot.id.clone();
            let row = ui::menu_pick_text(row, i18n::t(tidy_label(often)), bot.tidy == often);
            acts(row, move |this, _, cx| this.edit_bot(&id, Edit { tidy: Some(often), ..Edit::default() }, cx), cx)
        };
        [("bot-tidy-night", TidyEvery::Night), ("bot-tidy-week", TidyEvery::Week), ("bot-tidy-off", TidyEvery::Off)].map(pick).into()
    }

    fn bot_changes_rows(&self, cx: &mut Context<Self>) -> Vec<AnyElement> {
        let shown = self.changed_thread().map(|t| t.thread.id.clone());
        let threads: Vec<_> = self.threads_beside().into_iter().map(|t| (t.phase, t.thread.id.clone(), t.title())).collect();
        threads
            .into_iter()
            .enumerate()
            .map(|(i, (phase, id, title))| {
                let on = shown.as_ref() == Some(&id);
                let row = ui::menu_pick(("bot-changed", i), super::threads::mark(("bot-changed-mark", i), phase, 14.), &title, on);
                acts(row, move |this, _, cx| this.show_changes_of(&id, cx), cx)
            })
            .collect()
    }
}

fn tool_rows(cx: &mut Context<Desktop>) -> Vec<AnyElement> {
    let row = |(panel, label): (Panel, &'static str)| {
        let key = crate::settings::hint(&crate::actions::TogglePanel(panel.key()), cx);
        let row = ui::menu_row(("bot-tool", panel.key() as usize), panel_icon(panel), label, key.as_deref());
        acts(row, move |this, window, cx| this.open_bot_tool(panel, window, cx), cx)
    };
    TOOLS.map(row).into()
}

/// How often a bot tidies its memory, by its `tidy`.
pub(super) fn tidy_label(often: TidyEvery) -> &'static str {
    match often {
        TidyEvery::Night => "Every night",
        TidyEvery::Week => "Every week",
        TidyEvery::Off => "Off",
    }
}

fn menu_panel(id: &'static str, menu: &Menu, rows: Vec<AnyElement>) -> Stateful<Div> {
    ui::pop(div().id(id))
        .occlude()
        .flex_none()
        .w(px(menu.width()))
        .max_h(px(440.))
        .overflow_y_scroll()
        .p(px(PAD))
        .flex()
        .flex_col()
        .text_color(TEXT)
        .children(rows)
}

/// `menu` over the button it hangs from, from its right edge when `right`.
fn over(menu: impl IntoElement, right: bool) -> Div {
    let anchor = if right { Anchor::BottomRight } else { Anchor::BottomLeft };
    let menu = deferred(anchored().anchor(anchor).snap_to_window_with_margin(px(8.)).child(menu)).with_priority(1);
    div().absolute().top(px(-4.)).map(|d| if right { d.right_0() } else { d.left_0() }).child(menu)
}

/// `menu` beside the menu `width` wide whose row this is in, on the side with room. That menu stays where it is.
fn fly_out(width: f32, menu: Div) -> Div {
    let beside = Bounds::new(point(px(-PAD), px(-PAD)), size(px(width), px(ui::MENU_ROW_H)));
    let menu = anchored()
        .position_mode(AnchoredPositionMode::Local)
        .attach(beside, Anchor::TopRight)
        .offset(point(px(GAP), px(0.)))
        .snap_to_window_with_margin(px(8.))
        .child(menu);
    div().absolute().top_0().left_0().child(deferred(menu).with_priority(2))
}

/// Makes a folder, with `bot` in it when there is one.
fn new_folder_row(bot: Option<String>, cx: &mut Context<Desktop>) -> AnyElement {
    let row = ui::menu_row("bot-new-folder", "folder-plus", "New folder…", None);
    acts(row, move |this, window, cx| this.open_folder_dialog(None, bot.clone(), window, cx), cx)
}

/// A folder to put a bot in, with a check in its icon's place when the bot is there.
fn folder_pick(id: impl Into<ElementId>, mark: impl IntoElement, name: &str, on: bool) -> Stateful<Div> {
    let lead = if on { icon("check", 14., TEXT).into_any_element() } else { mark.into_any_element() };
    ui::menu_pick(id, lead, name, false)
}

fn folder_rows(name: &str, cx: &mut Context<Desktop>) -> Vec<AnyElement> {
    let (edit, delete) = (name.to_string(), name.to_string());
    let open = move |this: &mut Desktop, window: &mut Window, cx: &mut Context<Desktop>| this.open_folder_dialog(Some(edit.clone()), None, window, cx);
    vec![
        acts(ui::menu_row("folder-edit", "pencil", "Name, icon and color…", None), open, cx),
        acts(ui::danger_row("folder-delete", "trash", "Delete folder"), move |this, _, cx| this.delete_folder(&delete, cx), cx),
    ]
}

/// A ⋯ button shown while `group` is hovered, or its menu is `open`.
pub(super) fn more_button(id: impl Into<ElementId>, group: SharedString, open: bool) -> Stateful<Div> {
    ui::icon_button_sized(id, "more", 24., TEXT_2).when(open, |d| d.bg(FILL_3)).when(!open, |d| d.invisible().group_hover(group, |s| s.visible()))
}

#[cfg(test)]
mod tests {
    use super::{Menu, Trail, Turn, heads_to};
    use gpui_kit::{Bounds, Pixels, Point, point, px, size};

    #[test]
    fn move_to_flies_out_and_shuts_at_once_unless_the_pointer_is_on_its_way_there() {
        let (home, flown) = (Menu::Bot("a".into()), Menu::Move("a".into()));
        assert_eq!(Turn::of(Some(&home), &flown, false), Turn::Now);
        assert_eq!(Turn::of(Some(&flown), &flown, false), Turn::Stay);
        assert_eq!(Turn::of(Some(&flown), &home, false), Turn::Now);
        assert_eq!(Turn::of(Some(&flown), &home, true), Turn::Soon);
        assert_eq!(Turn::of(Some(&home), &home, true), Turn::Stay);
    }

    fn at(x: f32, y: f32) -> Point<Pixels> {
        point(px(x), px(y))
    }

    #[test]
    fn only_a_pointer_going_sideways_into_its_height_heads_to_the_flyout() {
        let (right, left) = (Bounds::new(at(224., 95.), size(px(220.), px(80.))), Bounds::new(at(-224., 95.), size(px(220.), px(80.))));
        let from = at(110., 115.);
        assert!(heads_to(right, from, at(120., 119.)) && heads_to(left, from, at(100., 119.)));
        assert!(!heads_to(right, from, at(111., 127.)), "down to the next row");
        assert!(!heads_to(right, from, at(110., 127.)), "straight down");
        assert!(!heads_to(right, from, at(100., 119.)) && !heads_to(left, from, at(120., 119.)), "away from it");
    }

    #[test]
    fn the_way_of_the_pointer_is_told_from_some_way_back() {
        let mut trail = Trail::default();
        for x in 0..=17 {
            trail.moved(at(x as f32, 0.));
        }
        assert_eq!((trail.from, trail.at), (at(8., 0.), at(16., 0.)));
    }

    #[test]
    fn a_menu_that_shut_or_gave_way_to_another_is_left_alone() {
        let home = Menu::Bot("a".into());
        assert_eq!(Turn::of(None, &home, false), Turn::Stay);
        assert_eq!(Turn::of(Some(&Menu::Move("b".into())), &home, false), Turn::Stay);
        assert_eq!(Turn::of(Some(&Menu::Add), &home, false), Turn::Stay);
    }
}
