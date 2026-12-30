use super::Page;
use super::beside::TOOLS;
use super::chat::PICKER;
use super::dialog::Dialog;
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
    Add,
    Folder(u32),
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
    /// The emoji for a message.
    React {
        /// The bot or group it is of.
        of: String,
        message: String,
    },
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
            menu => menu.clone(),
        }
    }

    fn width(&self) -> f32 {
        match self {
            Menu::Access => 280.,
            Menu::Changes => 300.,
            Menu::React { .. } => PICKER + 2. * PAD,
            _ => 220.,
        }
    }
}

const PAD: f32 = 5.;
/// Between a menu and the one that flies out of it.
const GAP: f32 = 4.;
/// How long the flyout stays while the pointer crosses another row on its way there.
const CROSSES: std::time::Duration = std::time::Duration::from_millis(180);

/// How the menu open turns into another once the pointer is on one of its rows.
#[derive(Debug, PartialEq)]
enum Turn {
    Stay,
    Now,
    /// Once the pointer has settled there, as it may only be crossing the row.
    Settled,
}

impl Turn {
    fn of(open: Option<&Menu>, to: &Menu) -> Self {
        match (open, to) {
            (Some(open), _) if open == to || open.home() != to.home() => Turn::Stay,
            (Some(_), Menu::Move(_)) => Turn::Now,
            (Some(_), _) => Turn::Settled,
            (None, _) => Turn::Stay,
        }
    }
}

/// `row` doing `act` once its menu has shut.
fn acts(row: Stateful<Div>, act: impl Fn(&mut Desktop, &mut Window, &mut Context<Desktop>) + 'static, cx: &mut Context<Desktop>) -> AnyElement {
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
            cx.listener(move |this, _: &MouseDownEvent, _, cx| {
                this.close_menus(cx);
                (this.bots.menu, this.bots.menu_at) = (Some(menu.clone()), None);
                cx.notify();
            }),
        );
        let drop = open.map(|m| {
            let view = match m {
                Menu::Tools => self.bot_tools_view(cx).on_mouse_down_out(cx.listener(|this, _: &MouseDownEvent, _, cx| {
                    this.bots.menu = None;
                    cx.notify();
                })),
                _ => self.bot_menu_view(&m, cx),
            };
            let body = ui::menu_in("bot-menu-in", view);
            if right { ui::dropdown_right(top, body) } else { ui::dropdown(top, body) }
        });
        div().relative().min_w_0().child(trigger).children(drop)
    }

    /// Opens `menu` where a right click landed.
    pub(super) fn bot_menu_at(&mut self, menu: Menu, at: Point<Pixels>, cx: &mut Context<Self>) {
        self.close_menus(cx);
        (self.bots.menu, self.bots.menu_at) = (Some(menu), Some(at));
        cx.notify();
    }

    /// The menu a right click opened.
    pub(super) fn bot_context_menu(&self, cx: &mut Context<Self>) -> Option<AnyElement> {
        let (menu, at) = (self.bots.menu.as_ref()?, self.bots.menu_at?);
        let body = ui::menu_in("bot-context-in", self.bot_menu_view(menu, cx));
        Some(deferred(anchored().position(at).snap_to_window_with_margin(px(8.)).child(body)).with_priority(1).into_any_element())
    }

    /// `menu`, beside the one it flies out of when there is one.
    fn bot_menu_view(&self, menu: &Menu, cx: &mut Context<Self>) -> Stateful<Div> {
        let flown: Rc<Cell<Option<Bounds<Pixels>>>> = Rc::default();
        let (home, at) = (menu.home(), flown.clone());
        let flyout = (home != *menu).then(|| {
            let panel = menu_panel("bot-flyout", menu, self.menu_rows(menu, None, cx)).on_hover(cx.listener(|this, over: &bool, _, _| {
                if *over {
                    this.bots.flyout = None;
                }
            }));
            fly_out(home.width(), div().on_children_prepainted(move |drawn, _, _| at.set(drawn.first().copied())).child(panel))
        });
        let rows = self.menu_rows(&home, flyout, cx);
        menu_panel("bot-menu", &home, rows).on_mouse_down_out(cx.listener(move |this, e: &MouseDownEvent, _, cx| {
            if !flown.get().is_some_and(|b| b.contains(&e.position)) {
                this.bots.menu = None;
                cx.notify();
            }
        }))
    }

    /// Turns the menu open into `to` while the pointer is on the row this is for.
    fn turns_to(to: Menu, cx: &mut Context<Self>) -> impl Fn(&bool, &mut Window, &mut App) + 'static {
        cx.listener(move |this, over: &bool, _, cx| {
            if !*over {
                return;
            }
            this.bots.flyout = None;
            match Turn::of(this.bots.menu.as_ref(), &to) {
                Turn::Stay => {}
                Turn::Now => {
                    this.bots.menu = Some(to.clone());
                    cx.notify();
                }
                Turn::Settled => {
                    let to = to.clone();
                    this.bots.flyout = Some(cx.spawn(async move |this, cx| {
                        cx.background_executor().timer(CROSSES).await;
                        this.update(cx, |this, cx| {
                            if Turn::of(this.bots.menu.as_ref(), &to) != Turn::Stay {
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
            Menu::Folder(id) => folder_rows(*id, cx),
            Menu::Thread(id) => self.thread_rows(id, cx),
            Menu::NewTab | Menu::Beside => tool_rows(cx),
            // Drawn by `bot_tools_view` and `find_over`.
            Menu::Tools | Menu::Find => Vec::new(),
            Menu::Agent => self.bot_agent_rows(cx),
            Menu::Access => self.bot_access_rows(cx),
            Menu::Project => self.bot_project_rows(cx),
            Menu::Tidy => self.bot_tidy_rows(cx),
            Menu::Changes => self.bot_changes_rows(cx),
            Menu::React { of, message } => self.reaction_rows(of, message, cx),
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
        let duplicate = (!is_group && self.duplicates(bot)).then(|| {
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
        let at = self.store.bots.folder_of(bot);
        let to = |folder: Option<u32>| {
            let bot = bot.to_string();
            move |this: &mut Self, _: &mut Window, cx: &mut Context<Self>| {
                this.store.bots.put(&bot, folder);
                this.save_soon(cx);
            }
        };
        let mut rows: Vec<AnyElement> = self
            .store
            .bots
            .folders
            .iter()
            .map(|f| acts(folder_pick(("bot-folder", f.id as usize), rgba(f.color), &f.name, at == Some(f.id)), to(Some(f.id)), cx))
            .collect();
        rows.push(acts(folder_pick("bot-no-folder", TEXT_2, i18n::t("No folder"), at.is_none()), to(None), cx));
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
fn folder_pick(id: impl Into<ElementId>, color: impl Into<Hsla>, name: &str, on: bool) -> Stateful<Div> {
    let lead = if on { icon("check", 14., TEXT) } else { icon("folder", 14., color) };
    ui::menu_pick(id, lead, name, false)
}

fn folder_rows(id: u32, cx: &mut Context<Desktop>) -> Vec<AnyElement> {
    vec![
        acts(ui::menu_row("folder-edit", "pencil", "Rename and color…", None), move |this, window, cx| this.open_folder_dialog(Some(id), None, window, cx), cx),
        acts(
            ui::danger_row("folder-delete", "trash", "Delete folder"),
            move |this, _, cx| {
                this.store.bots.delete_folder(id);
                this.save_soon(cx);
                this.tell(i18n::t("Folder deleted. Its bots stay"), cx);
            },
            cx,
        ),
    ]
}

/// A ⋯ button shown while `group` is hovered, or its menu is `open`.
pub(super) fn more_button(id: impl Into<ElementId>, group: SharedString, open: bool) -> Stateful<Div> {
    ui::icon_button_sized(id, "more", 24., TEXT_2).when(open, |d| d.bg(FILL_3)).when(!open, |d| d.invisible().group_hover(group, |s| s.visible()))
}

#[cfg(test)]
mod tests {
    use super::{Menu, Turn};

    #[test]
    fn move_to_flies_out_at_once_and_shuts_only_when_the_pointer_settles_on_another_row() {
        let (home, flown) = (Menu::Bot("a".into()), Menu::Move("a".into()));
        assert_eq!(Turn::of(Some(&home), &flown), Turn::Now);
        assert_eq!(Turn::of(Some(&flown), &flown), Turn::Stay);
        assert_eq!(Turn::of(Some(&flown), &home), Turn::Settled);
        assert_eq!(Turn::of(Some(&home), &home), Turn::Stay);
    }

    #[test]
    fn a_menu_that_shut_or_gave_way_to_another_is_left_alone() {
        let home = Menu::Bot("a".into());
        assert_eq!(Turn::of(None, &home), Turn::Stay);
        assert_eq!(Turn::of(Some(&Menu::Move("b".into())), &home), Turn::Stay);
        assert_eq!(Turn::of(Some(&Menu::Add), &home), Turn::Stay);
    }
}
