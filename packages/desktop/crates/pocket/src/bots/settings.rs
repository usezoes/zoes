use super::dialog::Dialog;
use super::face::{Looks, face};
use super::menu::{Menu, tidy_label};
use super::page::small;
use super::panel::{boxed, group};
use crate::automations::logic::stamp;
use crate::composer::launch::access_shown;
use crate::desktop::Desktop;
use crate::models::{effort_label, model_or_default};
use crate::util::now_ms;
use agents::bots::{Bot, Edit, Verb};
use chrono::Local;
use gpui_kit::component::input::Input;
use gpui_kit::prelude::FluentBuilder as _;
use gpui_kit::*;
use theme::*;

const NAME_MAX: usize = 40;

/// The bot the name field was filled for.
pub(super) struct Named {
    id: String,
    /// The name it had then.
    name: String,
    /// The name last asked for from here, or `name`.
    saved: String,
}

impl Desktop {
    /// Puts the bot on screen's name in its settings' field. This draw can come before the field hears that it lost
    /// focus, so what was typed there stays until it is saved.
    pub(super) fn name_bot_field(&mut self, window: &mut Window, cx: &mut Context<Self>) {
        let Some((id, name)) = self.bot_shown().map(|b| (b.id.clone(), b.name.clone())) else { return };
        let field = self.bots.fields.title.clone();
        match &self.bots.named {
            Some(n) if n.id == id && (n.name == name || field.read(cx).focus_handle(cx).is_focused(window)) => return,
            Some(n) if n.id != id => self.save_bot_name(cx),
            _ => {}
        }
        field.update(cx, |s, cx| s.set_value(name.clone(), window, cx));
        self.bots.named = Some(Named { id, saved: name.clone(), name });
    }

    /// Saves the name typed for the bot the field is of, which may be off screen by now.
    pub(super) fn save_bot_name(&mut self, cx: &mut Context<Self>) {
        let typed = self.bots.fields.title.read(cx).value();
        let Some(named) = &self.bots.named else { return };
        if let Some(name) = renamed(&named.saved, &typed) {
            let id = named.id.clone();
            if self.ask_bot(&id, Verb::Update(Edit { name: Some(name.clone()), ..Edit::default() }), cx)
                && let Some(named) = &mut self.bots.named
            {
                named.saved = name;
            }
        } else if typed.trim().is_empty() {
            self.bots.named = None;
        }
        cx.notify();
    }

    /// The model the bot runs, or its agent's name where none is picked.
    pub(super) fn bot_model_name(&self, bot: &Bot) -> String {
        if bot.model.is_empty() {
            return self.agent_name(&bot.provider).to_string();
        }
        let listed = self.listed_model(&bot.provider, &bot.model).map(|m| m.name.clone()).filter(|n| !n.is_empty());
        listed.unwrap_or_else(|| model_or_default(&bot.model))
    }

    /// "Claude Code, Opus 5.5, High": the agent, and the model and effort where they are picked.
    pub(super) fn bot_runs_on(&self, bot: &Bot) -> String {
        let model = (!bot.model.is_empty()).then(|| self.bot_model_name(bot));
        let effort = (!bot.effort.is_empty()).then(|| effort_label(&bot.effort));
        [Some(self.agent_name(&bot.provider)), model, effort].into_iter().flatten().collect::<Vec<_>>().join(", ")
    }

    pub(super) fn bot_settings_page(&mut self, bot: &Bot, window: &mut Window, cx: &mut Context<Self>) -> AnyElement {
        self.load_models_of(&bot.provider, cx);
        let naming = self.bots.fields.title.read(cx).focus_handle(cx).is_focused(window);
        let name = Input::new(&self.bots.fields.title).appearance(false).p_0().text_size(px(17.));
        let who = div().flex().items_center().gap(px(14.)).child(face(Looks::of(bot), 56.)).child(
            div()
                .flex_1()
                .min_w_0()
                .h(px(32.))
                .px(px(8.))
                .flex()
                .items_center()
                .rounded(px(8.))
                .font_weight(FontWeight::SEMIBOLD)
                .when(naming, |d| d.bg(FILL_1))
                .when(!naming, |d| d.hover(|s| s.bg(FILL_1)))
                .child(name),
        );
        let project = if bot.project.is_empty() { i18n::t("None").to_string() } else { self.repo_name(&bot.project) };
        let runs = boxed([
            self.menu_line(Menu::Agent, provider_icon(&bot.provider, 15., TEXT_2), "Agent", self.bot_runs_on(bot), cx),
            self.menu_line(Menu::Access, icon("shield", 15., TEXT_2), "Access", access_shown(&bot.access, "").to_string(), cx),
            self.menu_line(Menu::Project, icon("folder", 15., TEXT_2), "Project", project, cx),
            line(icon("laptop", 15., TEXT_2), "Computer", Some("Fixed once a bot is made")).child(value(self.bot_host_name(&bot.id))).into_any_element(),
        ]);
        let tells = boxed([
            self.toggle_line("When it needs me", None, bot, bot.notify_needs, |on| Edit { notify_needs: Some(on), ..Edit::default() }, cx),
            self.toggle_line("When a thread is done", None, bot, bot.notify_done, |on| Edit { notify_done: Some(on), ..Edit::default() }, cx),
        ]);
        let steers = self.toggle_line(
            "Read my messages right away",
            Some("Off, they wait until it is done"),
            bot,
            !bot.queue,
            |on| Edit { queue: Some(!on), ..Edit::default() },
            cx,
        );
        let looked = (bot.check_in && bot.checked_at > 0).then(|| i18n::tf("Last looked {}", &[&stamp(bot.checked_at, now_ms(), &Local)]));
        let alone = boxed([
            self.menu_line(Menu::Tidy, icon("moon", 15., TEXT_2), "Tidy memory", i18n::t(tidy_label(bot.tidy)).to_string(), cx),
            self.toggle_line(
                "Follow-ups",
                Some("Brings up what you promised or wait for"),
                bot,
                bot.follow_ups,
                |on| Edit { follow_ups: Some(on), ..Edit::default() },
                cx,
            ),
            self.toggle_line(
                "Check in during the day",
                Some(looked.as_deref().unwrap_or("Looks every 4 hours for what needs you")),
                bot,
                bot.check_in,
                |on| Edit { check_in: Some(on), ..Edit::default() },
                cx,
            ),
        ]);
        let costs = i18n::t("A check-in uses tokens on a quiet day too.").to_string();
        let (pause_id, delete_id) = (bot.id.clone(), bot.id.clone());
        let pause = small("bot-settings-pause", ui::Variant::Secondary, i18n::t(if bot.paused { "Resume" } else { "Pause" }))
            .on_click(cx.listener(move |this, _: &ClickEvent, _, cx| this.pause_bot(&pause_id, cx)));
        let delete = small("bot-settings-delete", ui::Variant::Secondary, i18n::t("Delete bot"))
            .text_color(FAILED_TEXT)
            .on_click(cx.listener(move |this, _: &ClickEvent, window, cx| this.open_bot_dialog(Dialog::Delete(delete_id.clone()), window, cx)));
        div()
            .flex()
            .flex_col()
            .gap(px(16.))
            .child(who)
            .child(group("Runs on", None, runs, None))
            .child(group("While it works", None, boxed([steers]), None))
            .child(group("On its own", None, alone, Some(costs)))
            .child(group("Tell me", None, tells, None))
            .child(div().flex().gap(px(8.)).child(pause).child(delete))
            .into_any_element()
    }

    fn menu_line(&self, menu: Menu, lead: impl IntoElement, title: &'static str, shown: String, cx: &mut Context<Self>) -> AnyElement {
        let open = self.bots.menu.as_ref() == Some(&menu);
        let button = line(lead, title, None)
            .id(title)
            .w_full()
            .cursor_pointer()
            .rounded(px(11.))
            .when(open, |d| d.bg(FILL_1))
            .hover(|s| s.bg(FILL_1))
            .child(value(shown))
            .child(icon("chevron-down", 13., TEXT_3));
        self.hang_bot_menu(menu, button, 42., true, cx).w_full().into_any_element()
    }

    fn toggle_line(&self, title: &'static str, hint: Option<&str>, bot: &Bot, on: bool, edit: fn(bool) -> Edit, cx: &mut Context<Self>) -> AnyElement {
        let id = bot.id.clone();
        toggles(title, hint, on).on_click(cx.listener(move |this, _: &ClickEvent, _, cx| this.edit_bot(&id, edit(!on), cx))).into_any_element()
    }
}

/// A settings row that a click turns on or off.
pub(super) fn toggles(title: &'static str, hint: Option<&str>, on: bool) -> Stateful<Div> {
    line(Empty, title, hint).id(title).cursor_pointer().child(ui::toggle(SharedString::from(format!("toggle-{title}")), on))
}

/// The name `typed` gives a bot called `was`; `None` for no other one.
fn renamed(was: &str, typed: &str) -> Option<String> {
    let name: String = typed.trim().chars().take(NAME_MAX).collect();
    (!name.is_empty() && name != was).then_some(name)
}

fn value(text: String) -> Div {
    div().min_w_0().truncate().text_size(px(12.5)).text_color(TEXT_3).child(text)
}

/// A settings row: `lead`, the title over its hint, then what the caller adds.
fn line(lead: impl IntoElement, title: &str, hint: Option<&str>) -> Div {
    let title = div().text_size(px(13.)).font_weight(FontWeight::MEDIUM).text_color(TEXT).child(i18n::t(title).to_string());
    let hint = hint.map(|h| div().text_size(px(11.5)).text_color(TEXT_3).child(i18n::t(h).to_string()));
    div()
        .min_h(px(42.))
        .px(px(12.))
        .py(px(7.))
        .flex()
        .items_center()
        .gap(px(11.))
        .child(lead)
        .child(div().flex_1().flex_none().flex().flex_col().gap(px(2.)).child(title).children(hint))
        .child(div().flex_1())
}

#[cfg(test)]
mod tests {
    use super::{NAME_MAX, renamed};

    #[test]
    fn a_bot_is_renamed_only_to_another_name_that_fits() {
        assert_eq!(renamed("Scout", " Ranger "), Some("Ranger".into()));
        assert_eq!([renamed("Scout", "Scout "), renamed("Scout", "  ")], [None, None]);
        assert_eq!(renamed("Scout", &"é".repeat(NAME_MAX + 1)), Some("é".repeat(NAME_MAX)));
    }
}
