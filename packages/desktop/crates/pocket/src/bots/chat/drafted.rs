use super::Desktop;
use super::ask::{ask_head, words};
use crate::bots::face::{Looks, face};
use crate::composer::launch::access_shown;
use agents::Permission;
use agents::bot_tools::BotDraft;
use agents::bots::Bot;
use gpui_kit::*;
use theme::*;

/// A setting that changes.
#[derive(Debug, PartialEq)]
struct Line {
    label: &'static str,
    was: String,
    now: String,
}

fn lines(was: Vec<(&'static str, String)>, now: Vec<(&'static str, String)>) -> Vec<Line> {
    was.into_iter().zip(now).filter(|(was, now)| was.1 != now.1).map(|((label, was), (_, now))| Line { label, was, now }).collect()
}

impl Desktop {
    /// The bot `ask` wants changed, as the user is to agree to it.
    pub(super) fn bot_ask(&self, card: Div, chat: &str, ask: &Permission, cx: &mut Context<Self>) -> Div {
        let Some((bot, was)) = ask.bot.as_ref().and_then(|bot| Some((bot, bot.was.as_ref()?))) else { return card };
        let title = i18n::tf("Change the bot {}?", &[&was.name]);
        let rows = lines(self.settings_of(was), self.settings_of(bot)).into_iter().map(|line| row(&ask.request_id, line));
        let purpose = (bot.purpose != was.purpose).then(|| self.changed_text(format!("bot-{chat}-{}", ask.request_id), &was.purpose, &bot.purpose, cx));
        card.child(ask_head(face(Looks::named(&bot.shape, &bot.color), 22.), title))
            .child(div().flex().flex_col().gap(px(3.)).children(rows))
            .children(purpose)
            .children(self.yes_or_not_now(ask, "Change", cx))
    }

    fn settings_of(&self, d: &BotDraft) -> Vec<(&'static str, String)> {
        let bot = Bot { provider: d.provider.clone(), model: d.model.clone(), effort: d.effort.clone(), ..Bot::default() };
        let project = if d.project.is_empty() { i18n::t("None").to_string() } else { self.repo_name(&d.project) };
        vec![("Name", d.name.clone()), ("Agent", self.bot_runs_on(&bot)), ("Access", access_shown(&d.access, "").to_string()), ("Project", project)]
    }
}

fn row(of: &str, line: Line) -> Div {
    let text = |at: &str, text: &str| words(format!("setting-{of}-{}-{at}", line.label), text);
    let was = div().text_color(TEXT_3).line_through().child(text("was", &line.was));
    let said = div().flex_1().min_w_0().flex().flex_wrap().gap_x(px(6.)).child(was).child(div().min_w_0().child(text("now", &line.now)));
    div()
        .flex()
        .items_start()
        .gap(px(10.))
        .text_size(px(13.))
        .line_height(px(19.))
        .text_color(TEXT)
        .child(div().w(px(64.)).flex_none().text_color(TEXT_3).child(i18n::t(line.label)))
        .child(said)
}

#[cfg(test)]
mod tests {
    use super::{Line, lines};

    fn settings(name: &str, access: &str) -> Vec<(&'static str, String)> {
        vec![("Name", name.into()), ("Access", access.into())]
    }

    #[test]
    fn a_changed_bot_shows_only_what_differs_beside_what_it_was() {
        let access = Line { label: "Access", was: "Ask".into(), now: "Auto".into() };
        assert_eq!(lines(settings("QA", "Ask"), settings("QA", "Auto")), [access]);
        assert!(lines(settings("QA", "Ask"), settings("QA", "Ask")).is_empty());
    }
}
