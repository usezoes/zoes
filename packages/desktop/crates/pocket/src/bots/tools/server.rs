use super::skill::name_line;
use super::{Form, Tested, adds, note, nothing};
use crate::bots::dialog::{Dialog, WIDE, field, footer};
use crate::bots::fold::Fold;
use crate::bots::page::small;
use crate::bots::panel::{boxed, group};
use crate::desktop::Desktop;
use agents::bot_tools::{Server, ServerDraft, ServerValue};
use agents::bots::{Bot, Verb};
use gpui_kit::component::input::{Input, InputEvent, InputState};
use gpui_kit::component::tooltip::Tooltip;
use gpui_kit::prelude::FluentBuilder as _;
use gpui_kit::*;
use theme::*;

pub(super) struct ValueRow {
    name: Entity<InputState>,
    value: Entity<InputState>,
    secret: bool,
    _changed: [Subscription; 2],
}

impl ValueRow {
    fn new(v: &ServerValue, window: &mut Window, cx: &mut Context<Desktop>) -> Self {
        let name = cx.new(|cx| InputState::new(window, cx).placeholder(i18n::t("Name")).default_value(v.name.clone()));
        let hint = if v.secret && !v.name.is_empty() { "Kept. Type to replace it" } else { "Value" };
        let value = cx.new(|cx| InputState::new(window, cx).placeholder(i18n::t(hint)).masked(v.secret).default_value(v.value.clone()));
        let changed = [&name, &value].map(|field| cx.subscribe(field, |_, _, _: &InputEvent, cx| cx.notify()));
        Self { name, value, secret: v.secret, _changed: changed }
    }

    fn read(&self, cx: &App) -> ServerValue {
        ServerValue { name: self.name.read(cx).value().trim().into(), value: self.value.read(cx).value().trim().into(), secret: self.secret }
    }
}

pub(super) struct Side {
    pub(super) place: Entity<InputState>,
    pub(super) rows: Vec<ValueRow>,
}

impl Side {
    pub(super) fn new(place: Entity<InputState>) -> Self {
        Self { place, rows: Vec::new() }
    }

    fn fill(&mut self, place: String, values: &[ServerValue], window: &mut Window, cx: &mut Context<Desktop>) {
        self.rows = values.iter().map(|v| ValueRow::new(v, window, cx)).collect();
        self.place.update(cx, |s, cx| s.set_value(place, window, cx));
    }
}

fn values_of(was: Option<&Server>, web: bool) -> Vec<ServerValue> {
    let had = was.map(|s| if web { s.headers.clone() } else { s.env.clone() }).unwrap_or_default();
    if had.is_empty() { vec![blank()] } else { had }
}

/// Most of what a server is given is a key.
fn blank() -> ServerValue {
    ServerValue { secret: true, ..ServerValue::default() }
}

impl Desktop {
    pub(super) fn servers_group(&self, bot: &Bot, servers: &[Server], cx: &mut Context<Self>) -> Div {
        let new = adds("bot-server-new", "New server").on_click(cx.listener(|this, _: &ClickEvent, window, cx| this.open_server_dialog(None, window, cx)));
        let rows: Vec<AnyElement> = servers.iter().enumerate().map(|(i, s)| self.server_row(i, bot, s, cx)).collect();
        let hint = if bot.access == "full" {
            i18n::tf("Only {} has these. It has full access, so it uses their tools without asking.", &[&bot.name])
        } else {
            i18n::tf("Only {} has these. It asks before it uses one of their tools, until you allow that tool for good.", &[&bot.name])
        };
        let body = if rows.is_empty() { nothing("No servers yet") } else { boxed(rows) };
        group("MCP servers", Some(new.into_any_element()), body, Some(hint))
    }

    fn server_row(&self, i: usize, bot: &Bot, s: &Server, cx: &mut Context<Self>) -> AnyElement {
        let tested = self.bots.tools.given.tested(&bot.id, &s.name);
        let running = tested == Some(&Tested::Running);
        let (id, name, open) = (bot.id.clone(), s.name.clone(), s.name.clone());
        let test = small(("bot-server-test", i), ui::Variant::Secondary, i18n::t(if running { "Testing…" } else { "Test" }))
            .when(running, |b| b.opacity(0.5))
            .on_click(cx.listener(move |this, _: &ClickEvent, _, cx| {
                let running = this.bots.tools.given.tested(&id, &name) == Some(&Tested::Running);
                if !running && this.ask_bot(&id, Verb::TestServer { name: name.clone() }, cx) {
                    this.bots.tools.given.test(&id, &name, Tested::Running);
                    cx.notify();
                }
            }));
        let body = div()
            .id(("bot-server", i))
            .flex_1()
            .min_w_0()
            .pl(px(12.))
            .py(px(9.))
            .flex()
            .items_center()
            .gap(px(11.))
            .cursor_pointer()
            .child(icon(if s.url.is_empty() { "terminal" } else { "globe" }, 15., TEXT_2))
            .child(
                div()
                    .flex_1()
                    .min_w_0()
                    .flex()
                    .flex_col()
                    .gap(px(2.))
                    .child(name_line(s.name.clone()))
                    .child(div().truncate().text_size(px(11.5)).text_color(TEXT_3).child(s.place())),
            )
            .on_click(cx.listener(move |this, _: &ClickEvent, window, cx| this.open_server_dialog(Some(&open), window, cx)));
        let came = match tested {
            None | Some(Tested::Running) => None,
            Some(Tested::Failed(reason)) => Some(note(FAILED_TEXT, reason.clone())),
            Some(Tested::Lists(tools)) => {
                let count =
                    if tools.len() == 1 { i18n::t("Works, with 1 tool").to_string() } else { i18n::tf("Works, with {} tools", &[&tools.len().to_string()]) };
                let names = tools.iter().map(|t| t.name.as_str()).collect::<Vec<_>>().join(", ");
                let fold = Fold { id: format!("server-{}-{}", bot.id, s.name), text: &names, cols: 48, line: 17., ink: TEXT_2 };
                let names = self.folded(fold, note(TEXT_3, names.clone()), cx);
                Some(div().flex().flex_col().gap(px(2.)).child(note(SUCCESS_TEXT, count)).child(names))
            }
        };
        let row = div().pr(px(8.)).flex().items_center().gap(px(8.)).child(body).child(test);
        div().flex().flex_col().child(row).children(came.map(|c| c.pl(px(38.)).pr(px(12.)).pb(px(10.)))).into_any_element()
    }

    fn open_server_dialog(&mut self, name: Option<&str>, window: &mut Window, cx: &mut Context<Self>) {
        let Some(bot) = self.bot_shown().map(|b| b.id.clone()) else { return };
        let was = name.and_then(|name| self.bots.tools.of(&bot)?.server(name)).cloned();
        let web = was.as_ref().is_none_or(|s| !s.url.is_empty());
        self.open_bot_dialog(Dialog::Server { bot, was: was.clone().map(Box::new), web, form: Form::default() }, window, cx);
        self.bots.tools.allowed = was.as_ref().map(|s| s.allowed.clone()).unwrap_or_default();
        let place = was.as_ref().map(Server::place).unwrap_or_default();
        let (at, with) = if web { (place, String::new()) } else { (String::new(), place) };
        self.bots.tools.web.fill(at, &values_of(was.as_ref(), true), window, cx);
        self.bots.tools.run.fill(with, &values_of(was.as_ref(), false), window, cx);
    }

    pub(in crate::bots) fn save_server(&mut self, bot: &str, was: Option<&Server>, web: bool, cx: &mut Context<Self>) {
        let typed = self.bots.fields.name.read(cx).value().trim().to_string();
        let name = was.map_or(typed, |s| s.name.clone());
        let (tools, side) = (&self.bots.tools, self.bots.tools.side(web));
        let taken = was.is_none() && tools.of(bot).is_some_and(|t| t.server(&name).is_some());
        let draft = ServerDraft {
            name: name.clone(),
            web,
            place: side.place.read(cx).value().to_string(),
            values: side.rows.iter().map(|r| r.read(cx)).collect(),
            allowed: tools.allowed.clone(),
        };
        let made = if taken { Err("It has a server of this name already") } else { draft.server() };
        if made.is_ok() {
            self.bots.tools.given.untest(bot, &name);
        }
        self.save_tool(bot, &name, made.map(|server| Verb::Server { server }).map_err(|e| i18n::t(e).to_string()), cx);
    }

    pub(in crate::bots) fn server_ready(&self, was: Option<&Server>, web: bool, cx: &App) -> bool {
        let named = was.is_some() || !self.bots.fields.name.read(cx).value().trim().is_empty();
        named && !self.bots.tools.side(web).place.read(cx).value().trim().is_empty()
    }

    pub(in crate::bots) fn server_dialog(&self, bot: &str, was: Option<&Server>, web: bool, form: &Form, cx: &mut Context<Self>) -> Div {
        let kinds =
            [(true, "Web address"), (false, "Command")].map(|(value, label)| ui::Segment { icon: None, value, label: i18n::t(label).into(), badge: None });
        let pick = |this: &mut Self, to: bool, cx: &mut Context<Self>| {
            if let Some(Dialog::Server { web, form, .. }) = &mut this.bots.dialog {
                (*web, form.error) = (to, None);
            }
            cx.notify();
        };
        let kind = ui::segmented(kinds.into(), web, false, true, pick, cx);
        let place = Input::new(&self.bots.tools.side(web).place).appearance(false).p_0().text_size(px(13.)).font_family(MONO);
        let place = ui::field_box().child(div().flex_1().min_w_0().child(place));
        let place = div().flex().flex_col().gap(px(10.)).child(kind).child(place);
        let rows = self.bots.tools.side(web).rows.iter().enumerate().map(|(i, row)| value_row(web, i, row, cx)).collect::<Vec<_>>();
        let more = small("server-value-new", ui::Variant::Ghost, i18n::t(if web { "Add a header" } else { "Add a variable" })).on_click(cx.listener(
            move |this, _: &ClickEvent, window, cx| {
                this.bots.tools.side_mut(web).rows.push(ValueRow::new(&blank(), window, cx));
                cx.notify();
            },
        ));
        let values = div().flex().flex_col().gap(px(8.)).children(rows).child(div().flex().child(more));
        let kept = note(TEXT_3, i18n::t("Secrets stay on the bot's computer. They are never shown again.").to_string());
        let mut parts = Vec::new();
        if was.is_none() {
            parts.push(field("Name", self.name_box()));
        }
        parts.push(field("Where it is", place));
        parts.push(field(if web { "Headers" } else { "Environment" }, values).child(kept));
        if !self.bots.tools.allowed.is_empty() {
            let allowed = self.bots.tools.allowed.iter().enumerate().map(|(i, tool)| allowed_chip(i, tool, cx));
            parts.push(field("Allowed without asking", div().flex().flex_wrap().gap(px(6.)).children(allowed)));
        }
        // The list of values can be longer than the window is high. A field's ring is drawn just outside of it.
        let parts = div().id("bot-server-form").flex_1().min_h_0().mx(px(-4.)).p(px(4.)).overflow_y_scroll().flex().flex_col().gap(px(16.)).children(parts);
        let mut body = vec![parts.into_any_element()];
        body.extend(form.error.clone().map(|e| note(FAILED_TEXT, e).into_any_element()));
        let delete = was.map(|s| {
            let (bot, name) = (bot.to_string(), s.name.clone());
            div().child(ui::button("bot-server-delete", ui::Variant::Ghost, None, i18n::t("Delete")).on_click(cx.listener(
                move |this, _: &ClickEvent, window, cx| {
                    if this.ask_bot(&bot, Verb::DeleteServer { name: name.clone() }, cx) {
                        this.close_overlay(window, cx);
                    }
                },
            )))
        });
        body.push(footer(delete, self.dialog_buttons(if was.is_some() { "Save" } else { "Add" }, ui::Variant::Primary, cx)));
        ui::modal(was.map_or("New server", |s| s.name.as_str()), WIDE, 90., self.dialog_close(cx), body)
    }
}

fn value_row(web: bool, i: usize, row: &ValueRow, cx: &mut Context<Desktop>) -> Div {
    let input = |state: &Entity<InputState>| div().flex_1().min_w_0().child(Input::new(state).appearance(false).p_0().text_size(px(13.)));
    let secret = row.secret;
    let lock = ui::icon_button_sized(("server-value-secret", i), if secret { "lock" } else { "eye" }, 24., if secret { TEXT } else { TEXT_3 })
        .tooltip(move |window, cx| Tooltip::new(i18n::t(if secret { "Secret" } else { "Not secret" })).build(window, cx))
        .on_click(cx.listener(move |this, _: &ClickEvent, window, cx| {
            let Some(row) = this.bots.tools.side_mut(web).rows.get_mut(i) else { return };
            row.secret = !row.secret;
            let secret = row.secret;
            row.value.update(cx, |s, cx| {
                s.set_masked(secret, window, cx);
                s.set_placeholder(i18n::t("Value"), window, cx);
            });
            cx.notify();
        }));
    let remove = ui::icon_button_sized(("server-value-remove", i), "x", 24., TEXT_3)
        .tooltip(|window, cx| Tooltip::new(i18n::t("Remove")).build(window, cx))
        .on_click(cx.listener(move |this, _: &ClickEvent, _, cx| {
            this.bots.tools.side_mut(web).rows.remove(i);
            cx.notify();
        }));
    div()
        .flex()
        .items_center()
        .gap(px(8.))
        .child(ui::field_box().w(px(150.)).flex_none().child(input(&row.name)))
        .child(ui::field_box().flex_1().min_w_0().pr(px(6.)).child(input(&row.value)).child(lock))
        .child(remove)
}

fn allowed_chip(i: usize, tool: &str, cx: &mut Context<Desktop>) -> Div {
    let remove = ui::icon_button_sized(("server-allowed-remove", i), "x", 20., TEXT_3)
        .tooltip(|window, cx| Tooltip::new(i18n::t("Ask again")).build(window, cx))
        .on_click(cx.listener(move |this, _: &ClickEvent, _, cx| {
            this.bots.tools.allowed.remove(i);
            cx.notify();
        }));
    let name = div().min_w_0().truncate().font_family(MONO).text_size(px(12.)).text_color(TEXT_BODY).child(tool.to_string());
    div().max_w_full().h(px(26.)).pl(px(10.)).pr(px(3.)).flex().items_center().gap(px(4.)).rounded(px(13.)).bg(FILL_2).child(name).child(remove)
}

#[cfg(test)]
mod tests {
    use super::{Server, ServerValue, blank, values_of};

    #[test]
    fn a_form_starts_with_the_values_of_its_kind_or_an_empty_secret() {
        let team = ServerValue { name: "X-Team".into(), value: "core".into(), secret: false };
        let s = Server { url: "https://x".into(), headers: vec![team.clone()], ..Server::default() };
        assert_eq!(values_of(Some(&s), true), [team]);
        assert_eq!(values_of(Some(&s), false), [blank()]);
        assert_eq!(values_of(None, true), [blank()]);
        assert!(blank().secret);
    }
}
