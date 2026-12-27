//! The nights a bot tidied its memory, on its Memory page.

use super::page::small;
use super::panel::{boxed, group};
use crate::automations::logic::stamp;
use crate::desktop::Desktop;
use crate::util::now_ms;
use agents::bots::{Bot, Tidy, TidyChange, TidyKind, Verb};
use chrono::Local;
use gpui_kit::prelude::FluentBuilder as _;
use gpui_kit::*;
use theme::*;

/// "2 merged, 1 new": how many of each kind.
fn sum(changes: &[TidyChange]) -> String {
    let kinds = [(TidyKind::Merged, "{} merged"), (TidyKind::Filed, "{} filed"), (TidyKind::Retired, "{} retired"), (TidyKind::Added, "{} new")];
    let counts = kinds.map(|(kind, label)| (changes.iter().filter(|c| c.kind == kind).count(), label));
    counts.into_iter().filter(|(n, _)| *n > 0).map(|(n, label)| i18n::tf(label, &[&n.to_string()])).collect::<Vec<_>>().join(", ")
}

/// What became of the line of `c`.
fn became(c: &TidyChange) -> String {
    match c.kind {
        TidyKind::Merged => i18n::tf("Same as “{}”", &[&c.into]),
        TidyKind::Filed => i18n::tf("Moved to its note “{}”", &[&c.into]),
        TidyKind::Retired => i18n::t("No longer true").to_string(),
        TidyKind::Added => i18n::t("New, from your chats").to_string(),
    }
}

impl Desktop {
    /// The button that has the bot tidy at once, saying so while it does.
    pub(super) fn tidy_button(&self, bot: &Bot, cx: &mut Context<Self>) -> AnyElement {
        if self.agents.bots.tidying(&bot.id) {
            return div()
                .h(px(28.))
                .px(px(8.))
                .flex()
                .items_center()
                .gap(px(6.))
                .text_size(px(12.5))
                .text_color(TEXT_3)
                .child(ui::own_view("bot-tidying", || gradient_spinner("bot-tidying-mark", 12.).into_any_element()))
                .child(i18n::t("Tidying…"))
                .into_any_element();
        }
        let id = bot.id.clone();
        small("bot-tidy", ui::Variant::Ghost, i18n::t("Tidy now"))
            .on_click(cx.listener(move |this, _: &ClickEvent, _, cx| {
                if this.ask_bot(&id, Verb::Tidy {}, cx) {
                    this.agents.bots.tidy(&id);
                    cx.notify();
                }
            }))
            .into_any_element()
    }

    pub(super) fn tidied_group(&self, bot: &Bot, tidies: &[Tidy], cx: &mut Context<Self>) -> Option<Div> {
        let rows: Vec<AnyElement> = tidies.iter().map(|t| self.tidied_row(bot, t, cx)).collect();
        (!rows.is_empty()).then(|| group("Tidied", None, boxed(rows), Some(i18n::t("What you wrote yourself is never touched.").to_string())))
    }

    fn tidied_row(&self, bot: &Bot, t: &Tidy, cx: &mut Context<Self>) -> AnyElement {
        let fold = format!("tidied-{}", t.id);
        let shown = self.unfolded(&fold);
        let undo = if t.undone {
            div().flex_none().pr(px(10.)).text_size(px(12.)).text_color(TEXT_4).child(i18n::t("Undone")).into_any_element()
        } else {
            let (id, tidy_id) = (bot.id.clone(), t.id.clone());
            small(SharedString::from(format!("undo-{}", t.id)), ui::Variant::Ghost, i18n::t("Undo"))
                .flex_none()
                .on_click(cx.listener(move |this, _: &ClickEvent, _, cx| {
                    this.ask_bot(&id, Verb::UndoTidy { tidy_id: tidy_id.clone() }, cx);
                }))
                .into_any_element()
        };
        let head = div()
            .id(SharedString::from(fold.clone()))
            .flex_1()
            .min_w_0()
            .pl(px(12.))
            .py(px(8.))
            .flex()
            .items_center()
            .gap(px(11.))
            .cursor_pointer()
            .child(icon(if shown { "chevron-down" } else { "chevron-right" }, 13., TEXT_3))
            .child(
                div()
                    .flex_1()
                    .min_w_0()
                    .flex()
                    .flex_col()
                    .gap(px(2.))
                    .child(div().text_size(px(13.)).font_weight(FontWeight::MEDIUM).text_color(if t.undone { TEXT_3 } else { TEXT }).child(stamp(
                        t.at,
                        now_ms(),
                        &Local,
                    )))
                    .child(div().truncate().text_size(px(11.5)).text_color(TEXT_3).child(sum(&t.changes))),
            )
            .on_click(cx.listener(move |this, _: &ClickEvent, _, cx| this.toggle_fold(&fold, cx)));
        let changes = t.changes.iter().map(|c| {
            let gone = c.kind != TidyKind::Added;
            div()
                .flex()
                .flex_col()
                .gap(px(2.))
                .child(
                    div()
                        .text_size(px(12.5))
                        .line_height(px(17.))
                        .text_color(TEXT_BODY)
                        .when(gone, |d| d.text_color(TEXT_3).line_through())
                        .child(c.text.clone()),
                )
                .child(div().text_size(px(11.5)).line_height(px(16.)).text_color(TEXT_3).child(became(c)))
        });
        let changes = shown.then(|| div().pl(px(36.)).pr(px(12.)).pb(px(11.)).flex().flex_col().gap(px(9.)).children(changes));
        div().child(div().flex().items_center().pr(px(4.)).child(head).child(undo)).children(changes).into_any_element()
    }
}

#[cfg(test)]
mod tests {
    use super::sum;
    use agents::bots::{TidyChange, TidyKind};

    #[test]
    fn a_night_is_summed_up_by_what_it_did_and_leaves_out_what_it_did_not() {
        let changes = [TidyKind::Retired, TidyKind::Merged, TidyKind::Retired].map(|kind| TidyChange { kind, ..Default::default() });
        assert_eq!(sum(&changes), "1 merged, 2 retired");
    }
}
