use super::automate::check_waits;
use super::create::{Draft, clipped};
use super::folders::{COLORS, folder_mark, swatches};
use super::group::Making;
use super::logic::{PULL_EVENTS, When};
use super::menu::{Field, Menu};
use super::tools::Form;
use crate::desktop::Desktop;
use crate::desktop::chrome::Overlay;
use crate::spaces::Space;
use agents::automations::Automation;
use agents::bot_tools::{Server, Skill};
use agents::bots::Verb;
use agents::folders::Folder;
use gpui_kit::component::input::{Input, Textarea};
use gpui_kit::component::tooltip::Tooltip;
use gpui_kit::prelude::FluentBuilder as _;
use gpui_kit::*;
use theme::*;

pub(super) const WIDE: f32 = 500.;
const NARROW: f32 = 420.;
pub(super) const NAME_MAX: usize = 40;

#[derive(Clone, Debug, PartialEq)]
pub(crate) enum Dialog {
    New(Draft),
    Automation {
        /// The bot or the group that has it.
        of: String,
        /// The saved one it edits.
        was: Option<Box<Automation>>,
        when: When,
        error: Option<String>,
    },
    Skill {
        bot: String,
        was: Option<Box<Skill>>,
        form: Form,
    },
    Server {
        bot: String,
        was: Option<Box<Server>>,
        /// It is at a web address, rather than a command.
        web: bool,
        form: Form,
    },
    Folder {
        /// The name of the one it edits.
        was: Option<String>,
        color: String,
        icon: String,
        /// The bot that goes into a new one.
        bot: Option<String>,
    },
    Rename(String),
    Delete(String),
    DeleteThread(String),
    Group(Making),
    DeleteGroup(String),
}

impl Desktop {
    pub(super) fn open_bot_dialog(&mut self, dialog: Dialog, window: &mut Window, cx: &mut Context<Self>) {
        let title = |d: &Self, id: &str| d.thread_now(id).map(|t| t.title()).unwrap_or_default();
        let (name, text, hints) = match &dialog {
            Dialog::New(d) => (d.name.clone(), String::new(), ["Name your bot", ""]),
            Dialog::Automation { was, .. } => {
                let (name, text) = was.as_ref().map(|a| (a.name.clone(), a.prompt.clone())).unwrap_or_default();
                (name, text, ["Morning bug digest", "Read the new bug reports and tell me which ones matter"])
            }
            Dialog::Skill { was, .. } => {
                let (name, text) = was.as_ref().map(|s| (s.name.clone(), s.text.clone())).unwrap_or_default();
                (name, text, ["release-notes", "Group the merged pull requests under Added and Fixed"])
            }
            Dialog::Server { was, .. } => (was.as_ref().map(|s| s.name.clone()).unwrap_or_default(), String::new(), ["linear", ""]),
            Dialog::Folder { was, .. } => (was.clone().unwrap_or_default(), String::new(), ["Product", ""]),
            Dialog::Rename(id) => (title(self, id), String::new(), ["", ""]),
            Dialog::Delete(_) | Dialog::DeleteThread(_) | Dialog::DeleteGroup(_) => (String::new(), String::new(), ["", ""]),
            Dialog::Group(_) => (String::new(), String::new(), ["New group chat", ""]),
        };
        let typed = !matches!(dialog, Dialog::Delete(_) | Dialog::DeleteThread(_) | Dialog::DeleteGroup(_));
        self.open(Overlay::Bot, window, cx);
        self.bots.dialog = Some(dialog);
        self.bots.fields.text.update(cx, |s, cx| {
            s.set_placeholder(i18n::t(hints[1]), window, cx);
            s.set_value(text, window, cx);
        });
        self.bots.fields.name.update(cx, |s, cx| {
            s.set_placeholder(i18n::t(hints[0]), window, cx);
            s.set_value(name, window, cx);
            if typed {
                s.focus(window, cx);
            }
        });
        if !typed {
            window.focus(&self.root, cx);
        }
        cx.notify();
    }

    pub(super) fn open_folder_dialog(&mut self, was: Option<String>, bot: Option<String>, window: &mut Window, cx: &mut Context<Self>) {
        let folders = self.agents.bots.folders();
        let (color, icon) = match was.as_ref().and_then(|was| folders.iter().find(|f| f.is(was))) {
            Some(f) => (f.color.clone(), f.icon.clone()),
            None => (COLORS[folders.len() % COLORS.len()].0.into(), String::new()),
        };
        self.open_bot_dialog(Dialog::Folder { was, color, icon, bot }, window, cx);
    }

    /// Has `change` set the emoji and the color of the folder in the dialog.
    pub(super) fn set_folder(&mut self, change: impl FnOnce(&mut String, &mut String)) {
        if let Some(Dialog::Folder { icon, color, .. }) = &mut self.bots.dialog {
            change(icon, color);
        }
    }

    /// Whether the dialog's button would do anything as it stands.
    fn bot_dialog_ready(&self, cx: &App) -> bool {
        let filled = |s: &str| !s.trim().is_empty();
        let (name, text) = (self.bots.fields.name.read(cx).value(), self.bots.fields.text.read(cx).value());
        match &self.bots.dialog {
            Some(Dialog::Automation { .. }) => filled(&text),
            Some(Dialog::New(_) | Dialog::Folder { .. } | Dialog::Rename(_)) => filled(&name),
            Some(Dialog::Skill { was, form, .. }) => form.saving.is_none() && self.skill_ready(was.as_deref(), cx),
            Some(Dialog::Server { was, web, form, .. }) => form.saving.is_none() && self.server_ready(was.as_deref(), *web, cx),
            Some(Dialog::Group(g)) => g.ready(),
            Some(Dialog::Delete(_) | Dialog::DeleteThread(_) | Dialog::DeleteGroup(_)) => true,
            None => false,
        }
    }

    pub(super) fn submit_bot_dialog(&mut self, window: &mut Window, cx: &mut Context<Self>) {
        let Some(dialog) = self.bots.dialog.clone().filter(|_| self.bot_dialog_ready(cx)) else { return };
        let name = clipped(&self.bots.fields.name.read(cx).value());
        match dialog {
            Dialog::New(d) => return self.create_bot(d, name, window, cx),
            Dialog::Automation { of, was, when, .. } => {
                if let Err(reason) = self.save_bot_automation(&of, was.as_deref(), &when, cx) {
                    if let Some(Dialog::Automation { error, .. }) = &mut self.bots.dialog {
                        *error = Some(reason);
                    }
                    return cx.notify();
                }
            }
            Dialog::Skill { bot, was, .. } => return self.save_skill(&bot, was.as_deref(), cx),
            Dialog::Server { bot, was, web, .. } => return self.save_server(&bot, was.as_deref(), web, cx),
            Dialog::Folder { was, color, icon, bot } => {
                self.save_folder_as(was, Folder { name, color, icon, members: Vec::new() }, bot.as_deref(), cx);
            }
            Dialog::Rename(id) => {
                self.ask_thread(Verb::ThreadRename { thread_id: id, title: name }, cx);
            }
            Dialog::Group(g) => return self.make_group(g, name, cx),
            Dialog::DeleteGroup(id) => self.delete_group(&id, cx),
            Dialog::Delete(bot) => self.delete_bot(&bot, cx),
            Dialog::DeleteThread(id) => {
                self.ask_thread(Verb::ThreadDelete { thread_id: id }, cx);
            }
        }
        self.close_overlay(window, cx);
    }

    /// The menu of the dialog's `field`.
    pub(super) fn pick_rows(&self, field: Field, cx: &mut Context<Self>) -> Vec<AnyElement> {
        let Some(dialog) = self.bots.dialog.clone() else { return Vec::new() };
        let set = |row: Stateful<Div>, set: Box<dyn Fn(&mut Dialog)>, cx: &mut Context<Self>| {
            row.on_click(cx.listener(move |this, _: &ClickEvent, _, cx| {
                this.bots.menu = None;
                this.bots.dialog.iter_mut().for_each(&set);
                cx.notify();
            }))
            .into_any_element()
        };
        match (dialog, field) {
            (Dialog::New(d), Field::Computer) => self
                .bot_computers()
                .into_iter()
                .enumerate()
                .map(|(i, host)| {
                    let space = Space::on(host.as_deref());
                    let row = ui::menu_pick(("bot-computer", i), icon(self.space_glyph(&space), 14., TEXT_2), &self.space_name(&space), d.host == host);
                    let pick = move |dialog: &mut Dialog| {
                        if let Dialog::New(d) = dialog {
                            d.host = host.clone();
                        }
                    };
                    set(row, Box::new(pick), cx)
                })
                .collect(),
            (Dialog::Automation { of, when, .. }, Field::When) => {
                let group = self.agents.bots.group(&of).is_some();
                let kept = matches!(when, When::Kept(_)).then(|| when.clone());
                kept.into_iter()
                    .chain(When::offered(group))
                    .enumerate()
                    .map(|(i, w)| {
                        let row = ui::menu_pick_text(("bot-when", i), i18n::t(&w.label()), w.same_row(&when));
                        let pick = move |dialog: &mut Dialog| {
                            if let Dialog::Automation { when, .. } = dialog {
                                *when = w.clone();
                            }
                        };
                        set(row, Box::new(pick), cx)
                    })
                    .collect()
            }
            _ => Vec::new(),
        }
    }

    fn picker(&self, field: Field, lead: impl IntoElement, shown: String, cx: &mut Context<Self>) -> Div {
        self.hang_bot_menu(Menu::Pick(field), pick_box(field, lead, shown), 42., false, cx).w_full()
    }

    pub(super) fn name_box(&self) -> Div {
        ui::field_box().child(div().flex_1().min_w_0().child(Input::new(&self.bots.fields.name).appearance(false).p_0().text_size(px(13.5))))
    }

    pub(super) fn text_box(&self) -> Div {
        let field = Textarea::new(&self.bots.fields.text).appearance(false).text_size(px(13.5)).line_height(px(20.));
        ui::field_box().h_auto().min_h(px(76.)).px(px(2.)).py(px(2.)).items_start().child(div().flex_1().min_w_0().child(field))
    }

    fn check_box(&self) -> Div {
        let field = Textarea::new(&self.bots.fields.check).appearance(false).font_family(MONO).text_size(px(12.5)).line_height(px(19.));
        ui::field_box().h_auto().px(px(2.)).py(px(1.)).items_start().child(div().flex_1().min_w_0().child(field))
    }

    pub(super) fn dialog_close(&self, cx: &mut Context<Self>) -> Stateful<Div> {
        ui::icon_button("bot-dialog-close", "x").on_click(cx.listener(|this, _: &ClickEvent, window, cx| this.close_overlay(window, cx)))
    }

    /// Cancel, and the button that does what the dialog is for.
    pub(super) fn dialog_buttons(&self, label: &str, variant: ui::Variant, cx: &mut Context<Self>) -> [Stateful<Div>; 2] {
        let cancel = ui::button("bot-dialog-cancel", ui::Variant::Ghost, None, i18n::t("Cancel"))
            .on_click(cx.listener(|this, _: &ClickEvent, window, cx| this.close_overlay(window, cx)));
        let go = ui::button("bot-dialog-go", variant, None, i18n::t(label).to_string())
            .when(!self.bot_dialog_ready(cx), |b| b.opacity(0.4))
            .on_click(cx.listener(|this, _: &ClickEvent, window, cx| this.submit_bot_dialog(window, cx)));
        [cancel, go]
    }

    pub(crate) fn bot_dialog_view(&mut self, cx: &mut Context<Self>) -> Div {
        let Some(dialog) = self.bots.dialog.clone() else { return div() };
        let ready = self.bot_dialog_ready(cx);
        let failed = |error: Option<String>| error.map(|e| div().text_size(px(12.5)).line_height(px(18.)).text_color(FAILED_TEXT).child(e).into_any_element());
        match dialog {
            Dialog::New(d) => self.new_bot_view(&d, ready, cx),
            Dialog::Automation { of, was, when, error } => {
                let picker = self.picker(Field::When, icon(when.icon(), 14., TEXT_2), i18n::t(&when.label()).to_string(), cx);
                let time = when.takes_time().then(|| {
                    let field = Input::new(&self.bots.fields.time).appearance(false).p_0().text_size(px(13.5));
                    ui::field_box().w(px(96.)).flex_none().child(div().flex_1().child(field))
                });
                let bot = self.agents.bots.get(&of);
                let name = bot.map(|b| b.name.clone()).or_else(|| self.agents.bots.group(&of).map(|g| self.group_name(g))).unwrap_or_default();
                let hint = i18n::tf("For {}. You can also just ask for it in the chat.", &[&name]);
                let mut body = Vec::new();
                if was.is_none() {
                    body.push(div().mt(px(-10.)).text_size(px(12.5)).text_color(TEXT_3).child(hint).into_any_element());
                }
                body.extend([
                    field("Name", self.name_box()).into_any_element(),
                    field("When", div().flex().gap(px(8.)).child(picker.flex_1().min_w_0()).children(time))
                        .children(self.when_details(&when, was.as_deref(), cx))
                        .into_any_element(),
                    field("Do", self.text_box()).into_any_element(),
                ]);
                if let Some(bot) = bot.filter(|_| when.clocked()) {
                    let note = match was.as_deref() {
                        Some(a) if check_waits(a, &bot.access) => (i18n::tf("{} wrote this. It runs once you save it.", &[&name]), WAITING),
                        _ => (i18n::t("A command to run first. When it prints nothing, there is nothing new and the run is skipped.").into(), TEXT_3),
                    };
                    let help = div().text_size(px(12.)).line_height(px(17.)).text_color(note.1).child(note.0);
                    body.push(field("Check first", self.check_box()).child(help).into_any_element());
                }
                body.extend(was.as_ref().and_then(|a| self.automation_runs(&a.id, cx)).map(|r| field("Last runs", r).into_any_element()));
                body.extend(failed(error));
                let extra = was.as_ref().map(|a| self.automation_actions(&of, &a.id, cx));
                body.push(footer(extra, self.dialog_buttons(if was.is_some() { "Save" } else { "Turn on" }, ui::Variant::Primary, cx)));
                ui::modal(if was.is_some() { "Edit automation" } else { "New automation" }, WIDE, 90., self.dialog_close(cx), body)
            }
            Dialog::Skill { bot, was, form } => self.skill_dialog(&bot, was.as_deref(), &form, cx),
            Dialog::Server { bot, was, web, form } => self.server_dialog(&bot, was.as_deref(), web, &form, cx),
            Dialog::Folder { was, color, icon, .. } => {
                let mark = div()
                    .id("folder-icon")
                    .size(px(38.))
                    .flex()
                    .items_center()
                    .justify_center()
                    .rounded(px(11.))
                    .cursor_pointer()
                    .bg(FILL_2)
                    .hover(|d| d.bg(FILL_3))
                    .child(folder_mark(&icon, &color, 20.))
                    .tooltip(|window, cx| Tooltip::new(i18n::t("Choose an icon")).build(window, cx));
                let mark = self.hang_bot_menu(Menu::FolderIcon, mark, 42., false, cx).flex_none();
                let name = div().flex().gap(px(8.)).child(mark).child(self.name_box().flex_1().min_w_0());
                let body = vec![
                    field("Name", name).into_any_element(),
                    swatches(&color, cx).into_any_element(),
                    footer(None, self.dialog_buttons(if was.is_some() { "Save" } else { "Create" }, ui::Variant::Primary, cx)),
                ];
                ui::modal(if was.is_some() { "Folder" } else { "New folder" }, NARROW, 120., self.dialog_close(cx), body)
            }
            Dialog::Rename(_) => {
                let body = vec![self.name_box().into_any_element(), footer(None, self.dialog_buttons("Rename", ui::Variant::Primary, cx))];
                ui::modal("Rename thread", NARROW, 120., self.dialog_close(cx), body)
            }
            Dialog::Delete(id) => {
                let name = self.agents.bots.get(&id).map(|b| b.name.clone()).unwrap_or_default();
                let text = i18n::t("Its chat, threads, memory and automations go. Branches and pull requests stay.");
                ui::dialog(&i18n::tf("Delete {}?", &[&name]), [warning(text)], self.dialog_buttons("Delete", ui::Variant::Danger, cx))
            }
            Dialog::Group(g) => self.new_group_view(&g, cx),
            Dialog::DeleteGroup(id) => {
                let name = self.agents.bots.group(&id).map(|g| self.group_name(g)).unwrap_or_default();
                let text = i18n::t("Its chat goes, and the work going on in it stops. The bots stay.");
                ui::dialog(&i18n::tf("Delete {}?", &[&name]), [warning(text)], self.dialog_buttons("Delete", ui::Variant::Danger, cx))
            }
            Dialog::DeleteThread(_) => ui::dialog(
                "Delete this thread?",
                [warning(i18n::t("Its chat goes. Its branch and pull request stay."))],
                self.dialog_buttons("Delete", ui::Variant::Danger, cx),
            ),
        }
    }

    /// What starts an automation that no clock does: what on a pull request, or the webhook's address.
    fn when_details(&self, when: &When, was: Option<&Automation>, cx: &mut Context<Self>) -> Option<Div> {
        let note = |text: &str| div().text_size(px(12.)).line_height(px(17.)).text_color(TEXT_3).child(i18n::t(text).to_string());
        match when {
            When::Pulls(on) => {
                let events = PULL_EVENTS.iter().zip(*on).enumerate().map(|(i, ((_, text), on))| {
                    div()
                        .id(("bot-pull-event", i))
                        .flex()
                        .items_center()
                        .gap(px(7.))
                        .cursor_pointer()
                        .text_size(px(13.))
                        .child(ui::checkbox(on))
                        .child(i18n::t(text).to_string())
                        .on_click(cx.listener(move |this, _: &ClickEvent, _, cx| {
                            if let Some(Dialog::Automation { when: When::Pulls(on), .. }) = &mut this.bots.dialog {
                                on[i] = !on[i];
                            }
                            cx.notify();
                        }))
                });
                let events = div().flex().flex_wrap().gap_x(px(16.)).gap_y(px(8.)).children(events);
                Some(
                    div()
                        .mt(px(3.))
                        .flex()
                        .flex_col()
                        .gap(px(8.))
                        .child(events)
                        .child(note("On pull requests of its threads. What the bot does there itself doesn't start it.")),
                )
            }
            When::Webhook => Some(match was.map(|a| a.webhook_url.clone()).filter(|url| !url.is_empty()) {
                Some(url) => {
                    let copied = url.clone();
                    let copy = ui::icon_button("bot-webhook-copy", "copy")
                        .on_click(cx.listener(move |_, _: &ClickEvent, _, cx| cx.write_to_clipboard(ClipboardItem::new_string(copied.clone()))));
                    let address = div().flex_1().min_w_0().truncate().font_family(MONO).text_size(px(12.)).child(url);
                    div()
                        .flex()
                        .flex_col()
                        .gap(px(7.))
                        .child(ui::field_box().pr(px(4.)).child(address).child(copy))
                        .child(note("A POST to this address starts it. It works on the bot's computer only."))
                }
                None => div().child(note("Its address is here once you turn it on.")),
            }),
            _ => None,
        }
    }

    fn automation_actions(&self, of: &str, id: &str, cx: &mut Context<Self>) -> Div {
        let act = |run: bool| {
            let (of, id) = (of.to_string(), id.to_string());
            move |this: &mut Self, _: &ClickEvent, window: &mut Window, cx: &mut Context<Self>| {
                if let Some(outbox) = this.outbox.of_agent(&of) {
                    if run { outbox.automation_run(&id) } else { outbox.automation_delete(&id) }
                }
                this.close_overlay(window, cx);
            }
        };
        let delete = ui::button("bot-auto-delete", ui::Variant::Ghost, None, i18n::t("Delete")).on_click(cx.listener(act(false)));
        let run = ui::button("bot-auto-run", ui::Variant::Ghost, Some("play"), i18n::t("Run now")).on_click(cx.listener(act(true)));
        div().flex().gap(px(4.)).child(delete).child(run)
    }
}

/// The button of the picker of `field`, saying what is picked.
pub(super) fn pick_box(field: Field, lead: impl IntoElement, shown: String) -> Stateful<Div> {
    ui::field_box()
        .id(SharedString::from(format!("bot-pick-{field:?}")))
        .w_full()
        .cursor_pointer()
        .text_size(px(13.))
        .child(lead)
        .child(div().flex_1().min_w_0().truncate().child(shown))
        .child(icon("chevron-down", 13., TEXT_3))
}

pub(super) fn field(label: &str, body: impl IntoElement) -> Div {
    div().flex().flex_col().gap(px(7.)).child(ui::field_label(i18n::t(label).to_string())).child(body)
}

pub(super) fn footer(extra: Option<Div>, buttons: [Stateful<Div>; 2]) -> AnyElement {
    div().pt(px(4.)).flex().items_center().children(extra).child(div().flex_1()).child(div().flex().gap(px(8.)).children(buttons)).into_any_element()
}

fn warning(text: &str) -> AnyElement {
    div().text_size(px(13.)).line_height(px(19.)).text_color(TEXT_2).child(text.to_string()).into_any_element()
}
