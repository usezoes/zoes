use super::{Form, adds, note, nothing};
use crate::automations::logic::stamp;
use crate::bots::dialog::{Dialog, WIDE, field, footer};
use crate::bots::fold::{FOLDED, Fold};
use crate::bots::page::small;
use crate::bots::panel::{boxed, group};
use crate::desktop::Desktop;
use crate::util::now_ms;
use agents::bot_tools::{Skill, SkillProposal};
use agents::bots::{Bot, Verb};
use chrono::Local;
use git::{Kind, Options};
use gpui_kit::component::input::Input;
use gpui_kit::prelude::FluentBuilder as _;
use gpui_kit::*;
use std::collections::HashSet;
use theme::*;

/// The whole text of `p`, each line with what became of it since the text it takes the place of.
fn changes(p: &SkillProposal) -> Vec<(Kind, String)> {
    let whole = Options { context: usize::MAX, ignore_whitespace: false };
    // Without its line break the last line would differ from the same one further up.
    let lines = git::diff_texts(&format!("{}\n", p.was), &format!("{}\n", p.text), &HashSet::new(), whole);
    if p.was.is_empty() || lines.is_empty() {
        return p.text.lines().map(|l| (Kind::Context, l.to_string())).collect();
    }
    lines.into_iter().filter(|l| l.kind != Kind::Hunk).map(|l| (l.kind, l.text)).collect()
}

fn change_line((kind, text): (Kind, String)) -> Div {
    let text = if text.is_empty() { " ".to_string() } else { text };
    let (sign, fill, ink) = match kind {
        Kind::Add => ("+", Some(DIFF_ADD_BG), DIFF_ADD_TEXT),
        Kind::Del => ("−", Some(DIFF_DEL_BG), DIFF_DEL_TEXT),
        Kind::Hunk | Kind::Context => ("", None, TEXT_BODY),
    };
    let sign = div().w(px(12.)).flex_none().text_color(ink).child(sign);
    div().px(px(4.)).flex().when_some(fill, |d, fill| d.bg(fill)).child(sign).child(div().flex_1().min_w_0().text_color(ink).child(text))
}

impl Desktop {
    /// When to use the skill `p`, where the bot has it from, and its text; `place` is where it is drawn.
    pub(in crate::bots) fn proposed_skill(&self, place: &str, p: &SkillProposal, cx: &mut Context<Self>) -> Div {
        let source = (!p.source.is_empty()).then(|| {
            let from = note(WAITING_TEXT, i18n::tf("It has this from: {}", &[&p.source]));
            div().flex().items_start().gap(px(6.)).child(div().pt(px(2.)).child(icon("warning", 13., WAITING_TEXT))).child(from.flex_1())
        });
        let lines = changes(p);
        let text = lines.iter().map(|(_, l)| l.as_str()).collect::<Vec<_>>().join("\n");
        let fold = Fold { id: format!("skill-{place}-{}", p.id), text: &text, cols: 46, line: 19., ink: TEXT_2 };
        let edited = lines.iter().any(|(kind, _)| *kind != Kind::Context);
        let most = if self.unfolded(&fold.id) { usize::MAX } else { FOLDED };
        let shown = lines.iter().take(most).cloned().map(|(kind, text)| if edited { change_line((kind, text)) } else { plain_line(text) });
        let shown = div().flex().flex_col().children(shown);
        let body = div()
            .rounded(px(9.))
            .bg(FILL_2)
            .overflow_hidden()
            .px(px(6.))
            .py(px(8.))
            .text_size(px(13.))
            .line_height(px(19.))
            .child(self.folded(fold, shown, cx));
        div().flex().flex_col().gap(px(8.)).child(note(TEXT_2, p.when.clone())).children(source).child(body)
    }

    pub(super) fn proposals_group(&self, bot: &Bot, proposals: &[SkillProposal], cx: &mut Context<Self>) -> Option<Div> {
        if proposals.is_empty() {
            return None;
        }
        let rows: Vec<AnyElement> = proposals
            .iter()
            .map(|p| {
                let answer = |key: &str, variant, label: &str, add: bool| {
                    let (bot, id) = (bot.id.clone(), p.id.clone());
                    small(SharedString::from(format!("skill-{key}-{}", p.id)), variant, i18n::t(label).to_string()).on_click(
                        cx.listener(move |this, _: &ClickEvent, _, cx| _ = this.ask_bot(&bot, Verb::AnswerSkill { proposal_id: id.clone(), add }, cx)),
                    )
                };
                let buttons = [answer("add", ui::Variant::Primary, "Add", true), answer("decline", ui::Variant::Ghost, "Not now", false)];
                let title = i18n::tf(if p.was.is_empty() { "New: {}" } else { "Changed: {}" }, &[&p.name]);
                let when = stamp(p.at, now_ms(), &Local);
                let head = div()
                    .flex()
                    .items_center()
                    .gap(px(8.))
                    .child(name_line(title).flex_1())
                    .child(div().flex_none().text_size(px(11.5)).text_color(TEXT_4).child(when));
                div()
                    .px(px(12.))
                    .py(px(11.))
                    .flex()
                    .flex_col()
                    .gap(px(8.))
                    .child(head)
                    .child(self.proposed_skill("tab", p, cx))
                    .child(div().flex().gap(px(6.)).children(buttons))
                    .into_any_element()
            })
            .collect();
        Some(group("Skills it wants", None, boxed(rows), None))
    }

    pub(super) fn skills_group(&self, bot: &Bot, skills: &[Skill], cx: &mut Context<Self>) -> Div {
        let new = adds("bot-skill-new", "New skill").on_click(cx.listener(|this, _: &ClickEvent, window, cx| this.open_skill_dialog(None, window, cx)));
        let rows: Vec<AnyElement> = skills
            .iter()
            .enumerate()
            .map(|(i, s)| {
                let name = s.name.clone();
                div()
                    .id(("bot-skill", i))
                    .px(px(12.))
                    .py(px(9.))
                    .flex()
                    .items_center()
                    .gap(px(11.))
                    .cursor_pointer()
                    .rounded(px(11.))
                    .hover(|d| d.bg(FILL_1))
                    .child(icon("book", 15., TEXT_2))
                    .child(
                        div()
                            .flex_1()
                            .min_w_0()
                            .flex()
                            .flex_col()
                            .gap(px(2.))
                            .child(name_line(s.name.clone()))
                            .child(div().truncate().text_size(px(11.5)).text_color(TEXT_3).child(s.when.clone())),
                    )
                    .on_click(cx.listener(move |this, _: &ClickEvent, window, cx| this.open_skill_dialog(Some(&name), window, cx)))
                    .into_any_element()
            })
            .collect();
        let hint = i18n::tf("How {} does one kind of work. It can also propose a skill in its chat, which waits for your OK.", &[&bot.name]);
        let body = if rows.is_empty() { nothing("No skills yet") } else { boxed(rows) };
        group("Skills", Some(new.into_any_element()), body, Some(hint))
    }

    fn open_skill_dialog(&mut self, name: Option<&str>, window: &mut Window, cx: &mut Context<Self>) {
        let Some(bot) = self.bot_shown().map(|b| b.id.clone()) else { return };
        let was = name.and_then(|name| self.bots.tools.of(&bot)?.skill(name)).cloned();
        let when = was.as_ref().map(|s| s.when.clone()).unwrap_or_default();
        self.open_bot_dialog(Dialog::Skill { bot, was: was.map(Box::new), form: Form::default() }, window, cx);
        self.bots.tools.when.update(cx, |s, cx| {
            s.set_placeholder(i18n::t("When the user asks for release notes"), window, cx);
            s.set_value(when, window, cx);
        });
    }

    pub(in crate::bots) fn save_skill(&mut self, bot: &str, was: Option<&Skill>, cx: &mut Context<Self>) {
        let typed = self.bots.fields.name.read(cx).value().trim().to_string();
        let name = was.map_or(typed, |s| s.name.clone());
        let when = self.bots.tools.when.read(cx).value().trim().to_string();
        let text = self.bots.fields.text.read(cx).value().to_string();
        let taken = was.is_none() && self.bots.tools.of(bot).is_some_and(|t| t.skill(&name).is_some());
        let made = if taken { Err(i18n::t("It has a skill of this name already").to_string()) } else { Ok(Verb::Skill { name: name.clone(), when, text }) };
        self.save_tool(bot, &name, made, cx);
    }

    pub(in crate::bots) fn skill_ready(&self, was: Option<&Skill>, cx: &App) -> bool {
        let fields = &self.bots.fields;
        let named = was.is_some() || !fields.name.read(cx).value().trim().is_empty();
        named && !self.bots.tools.when.read(cx).value().trim().is_empty() && !fields.text.read(cx).value().trim().is_empty()
    }

    pub(in crate::bots) fn skill_dialog(&self, bot: &str, was: Option<&Skill>, form: &Form, cx: &mut Context<Self>) -> Div {
        let who = self.agents.bots.get(bot).map(|b| b.name.clone()).unwrap_or_default();
        let mut body = Vec::new();
        match was {
            None => body.push(field("Name", self.name_box()).into_any_element()),
            Some(s) if s.by == "bot" => {
                let when = stamp(s.at, now_ms(), &Local);
                body.push(note(TEXT_3, i18n::tf("{} wrote this. You added it {}.", &[&who, &when])).mt(px(-10.)).into_any_element());
            }
            Some(_) => {}
        }
        let when = ui::field_box().child(div().flex_1().min_w_0().child(Input::new(&self.bots.tools.when).appearance(false).p_0().text_size(px(13.5))));
        body.push(field("When to use it", when).into_any_element());
        body.push(field("What to do", self.text_box()).into_any_element());
        body.extend(form.error.clone().map(|e| note(FAILED_TEXT, e).into_any_element()));
        let delete = was.map(|s| {
            let (bot, name) = (bot.to_string(), s.name.clone());
            div().child(ui::button("bot-skill-delete", ui::Variant::Ghost, None, i18n::t("Delete")).on_click(cx.listener(
                move |this, _: &ClickEvent, window, cx| {
                    if this.ask_bot(&bot, Verb::DeleteSkill { name: name.clone() }, cx) {
                        this.close_overlay(window, cx);
                    }
                },
            )))
        });
        body.push(footer(delete, self.dialog_buttons(if was.is_some() { "Save" } else { "Add" }, ui::Variant::Primary, cx)));
        ui::modal(was.map_or("New skill", |s| s.name.as_str()), WIDE, 90., self.dialog_close(cx), body)
    }
}

fn plain_line(text: String) -> Div {
    div().px(px(4.)).text_color(TEXT_BODY).child(if text.is_empty() { " ".to_string() } else { text })
}

pub(super) fn name_line(name: String) -> Div {
    div().min_w_0().truncate().text_size(px(13.)).font_weight(FontWeight::MEDIUM).text_color(TEXT).child(name)
}

#[cfg(test)]
mod tests {
    use super::{Kind, SkillProposal, changes};

    fn proposal(was: &str, text: &str) -> Vec<(Kind, String)> {
        changes(&SkillProposal { was: was.into(), text: text.into(), ..SkillProposal::default() })
    }

    #[test]
    fn a_new_skill_shows_every_line_of_its_text() {
        assert_eq!(proposal("", "One\n\nTwo"), [(Kind::Context, "One".into()), (Kind::Context, String::new()), (Kind::Context, "Two".into())]);
    }

    #[test]
    fn a_changed_skill_shows_its_whole_text_with_what_changed_however_far_apart() {
        let was: Vec<String> = (0..40).map(|i| format!("line {i}")).collect();
        let mut now = was.clone();
        now[0] = "first".into();
        now[39] = "last".into();
        let lines = proposal(&was.join("\n"), &now.join("\n"));
        assert_eq!(lines.len(), 42);
        assert_eq!(lines[..2], [(Kind::Del, "line 0".into()), (Kind::Add, "first".into())]);
        assert_eq!(lines[40..], [(Kind::Del, "line 39".into()), (Kind::Add, "last".into())]);
    }

    #[test]
    fn a_line_added_at_the_end_leaves_the_one_before_it_as_it_was() {
        assert_eq!(proposal("One", "One\nTwo"), [(Kind::Context, "One".into()), (Kind::Add, "Two".into())]);
    }

    #[test]
    fn a_skill_whose_text_stays_shows_that_text() {
        assert_eq!(proposal("One", "One"), [(Kind::Context, "One".into())]);
    }
}
