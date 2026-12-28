//! Making a group: the sheet that asks who is in it.

use super::{Desktop, cluster, joined};
use crate::bots::dialog::Dialog;
use crate::bots::face::{Looks, face};
use agents::bots::{Bot, new_id};
use agents::groups::{GroupEdit, GroupVerb, MOST};
use gpui_kit::component::input::Input;
use gpui_kit::prelude::FluentBuilder as _;
use gpui_kit::*;
use theme::*;

const SHEET: f32 = 400.;

/// A group as the sheet has it.
#[derive(Clone, Debug, PartialEq)]
pub(crate) struct Making {
    /// The id it will have on its computer.
    id: String,
    picked: Vec<String>,
    /// Its pocketd was asked for it.
    sent: bool,
    error: Option<String>,
}

impl Making {
    pub(in crate::bots) fn ready(&self) -> bool {
        !self.sent && self.picked.len() >= 2
    }

    /// Whether `bot` can be in it with those picked: all of them are on one computer.
    fn takes(&self, bot: &str) -> bool {
        let host = |id: &str| hosts::session::untag(id).0.map(String::from);
        let fits = self.picked.first().is_none_or(|one| host(one) == host(bot));
        fits && (self.picked.len() < MOST || self.picked.iter().any(|b| b == bot))
    }

    fn pick(&mut self, bot: &str) {
        match self.picked.iter().position(|b| b == bot) {
            Some(at) => _ = self.picked.remove(at),
            None if self.takes(bot) => self.picked.push(bot.into()),
            None => {}
        }
    }

    /// The id the desktop knows it by.
    fn tagged(&self) -> String {
        let host = self.picked.first().and_then(|b| hosts::session::untag(b).0);
        host.map_or(self.id.clone(), |h| hosts::session::tag(h, &self.id))
    }
}

impl Desktop {
    /// The bots a group can be made of, as listed.
    fn could_group(&self) -> Vec<&Bot> {
        let offers = |b: &Bot| self.agents.bots.keeps_groups(hosts::session::untag(&b.id).0.unwrap_or_default());
        self.bots_listed().into_iter().filter(|b| offers(b) && self.bot_online(b) && !self.is_making(&b.id)).collect()
    }

    pub(in crate::bots) fn groups_offered(&self) -> bool {
        let bots = self.could_group();
        bots.iter().any(|a| bots.iter().any(|b| a.id != b.id && hosts::session::untag(&a.id).0 == hosts::session::untag(&b.id).0))
    }

    pub(in crate::bots) fn new_bot_group(&mut self, window: &mut Window, cx: &mut Context<Self>) {
        let here = self.bot_shown().map(|b| b.id.clone());
        let picked = self.could_group().iter().filter(|b| Some(&b.id) == here.as_ref()).map(|b| b.id.clone()).collect();
        self.open_bot_dialog(Dialog::Group(Making { id: new_id(), picked, sent: false, error: None }), window, cx);
        self.hint_group_name(window, cx);
    }

    /// Has the empty name show what the group goes by without one.
    fn hint_group_name(&self, window: &mut Window, cx: &mut Context<Self>) {
        let Some(Dialog::Group(g)) = &self.bots.dialog else { return };
        let names: Vec<&str> = g.picked.iter().filter_map(|b| self.agents.bots.get(b)).map(|b| b.name.as_str()).collect();
        let hint = if names.is_empty() { i18n::t("New group chat").to_string() } else { joined(&names) };
        self.bots.fields.name.update(cx, |s, cx| s.set_placeholder(hint, window, cx));
    }

    pub(in crate::bots) fn make_group(&mut self, g: Making, name: String, cx: &mut Context<Self>) {
        let edit = GroupEdit { name: Some(name), lead: g.picked.first().cloned(), notify: Some(true), bot_ids: Some(g.picked.clone()), ..GroupEdit::default() };
        let id = g.tagged();
        let sent = self.outbox.group(&id, GroupVerb::Create(edit));
        let error = (!sent).then(|| i18n::tf("{} is offline", &[&self.bot_host_name(&id)]));
        self.bots.dialog = Some(Dialog::Group(Making { sent, error, ..g }));
        cx.notify();
    }

    /// Opens the group the sheet asked for once its computer lists it.
    pub(in crate::bots) fn group_made(&mut self, window: &mut Window, cx: &mut Context<Self>) {
        let Some(Dialog::Group(g)) = self.bots.dialog.as_ref() else { return };
        let id = g.tagged();
        if !g.sent || self.agents.bots.group(&id).is_none() {
            return;
        }
        self.close_overlay(window, cx);
        if !self.store.bots.order.is_empty() {
            self.store.bots.order.insert(0, id.clone());
        }
        self.open_bot(&id, window, cx);
    }

    pub(in crate::bots) fn group_not_made(&mut self, group: &str, reason: String, cx: &mut Context<Self>) {
        match &mut self.bots.dialog {
            Some(Dialog::Group(g)) if g.tagged() == group => (g.sent, g.error) = (false, Some(reason)),
            _ => self.fail(reason, cx),
        }
        cx.notify();
    }

    pub(in crate::bots) fn new_group_view(&mut self, g: &Making, cx: &mut Context<Self>) -> Div {
        let looks: Vec<Looks> = g.picked.iter().filter_map(|b| self.agents.bots.get(b)).map(Looks::of).collect();
        let several = self.bot_computers().len() > 1;
        let picks: Vec<_> = self
            .could_group()
            .into_iter()
            .map(|b| {
                let (on, takes) = (g.picked.contains(&b.id), g.takes(&b.id));
                let runs = if several { self.bot_host_name(&b.id) } else { self.bot_model_name(b) };
                let tick = div()
                    .size(px(22.))
                    .flex_none()
                    .flex()
                    .items_center()
                    .justify_center()
                    .rounded_full()
                    .map(|d| if on { d.bg(ACCENT_FILL).child(icon("check", 13., ON_PRIMARY)) } else { d.border(px(1.5)).border_color(SEPARATOR_STRONG) });
                let id = b.id.clone();
                ui::control(div().id(SharedString::from(format!("group-pick-{}", b.id))))
                    .h(px(54.))
                    .flex_none()
                    .px(px(12.))
                    .flex()
                    .items_center()
                    .gap(px(12.))
                    .rounded(px(14.))
                    .when(takes, |d| d.cursor_pointer().hover(|s| s.bg(FILL_1)))
                    .when(!takes, |d| d.opacity(0.4))
                    .child(face(Looks::of(b), 34.))
                    .child(
                        div()
                            .flex_1()
                            .min_w_0()
                            .child(
                                div().truncate().text_size(px(14.)).line_height(px(20.)).font_weight(FontWeight::MEDIUM).text_color(TEXT).child(b.name.clone()),
                            )
                            .child(div().truncate().text_size(px(12.5)).line_height(px(16.)).text_color(TEXT_3).child(runs)),
                    )
                    .child(tick)
                    .on_click(cx.listener(move |this, _: &ClickEvent, window, cx| {
                        if let Some(Dialog::Group(g)) = this.bots.dialog.as_mut().filter(|_| takes) {
                            g.pick(&id);
                            this.hint_group_name(window, cx);
                        }
                        cx.notify();
                    }))
            })
            .collect();
        let half = |b: Stateful<Div>| b.h(px(38.)).rounded(px(19.)).flex_1().justify_center().text_size(px(14.));
        let cancel = half(ui::button("bot-dialog-cancel", ui::Variant::Secondary, None, i18n::t("Cancel")))
            .on_click(cx.listener(|this, _: &ClickEvent, window, cx| this.close_overlay(window, cx)));
        let go = half(ui::button("bot-dialog-go", ui::Variant::Primary, None, i18n::t("Create group")))
            .when(!g.ready(), |b| b.opacity(0.35).cursor_default())
            .on_click(cx.listener(|this, _: &ClickEvent, window, cx| this.submit_bot_dialog(window, cx)));
        let error = g.error.clone().map(|e| div().px(px(12.)).pt(px(8.)).text_size(px(12.5)).line_height(px(18.)).text_color(FAILED_TEXT).child(e));
        let name = Input::new(&self.bots.fields.name).appearance(false).p_0().text_center().text_size(px(18.));
        let sheet = ui::sheet(div().w(px(SHEET)).max_h_full().overflow_hidden().pt(px(24.)).px(px(12.)).pb(px(12.)).flex().flex_col())
            .rounded(px(22.))
            .occlude()
            .text_color(TEXT)
            .child(div().flex_none().flex().justify_center().child(cluster(looks.len(), 72., |i, side| face(looks[i], side))))
            .child(div().flex_none().mt(px(10.)).mb(px(14.)).px(px(12.)).font_weight(FontWeight::SEMIBOLD).child(name))
            .child(div().id("group-picks").min_h_0().overflow_y_scroll().flex().flex_col().children(picks))
            .children(error)
            .child(div().flex_none().pt(px(12.)).flex().gap(px(8.)).child(cancel).child(go));
        div().absolute().inset_0().p(px(20.)).flex().items_center().justify_center().child(sheet)
    }
}

#[cfg(test)]
mod tests {
    use super::Making;
    use agents::groups::MOST;

    fn making(picked: &[&str]) -> Making {
        Making { id: "g".into(), picked: picked.iter().map(ToString::to_string).collect(), sent: false, error: None }
    }

    #[test]
    fn a_group_is_of_two_to_eight_bots_of_one_computer() {
        let far = hosts::session::tag("mini", "c");
        let mut g = making(&["a"]);
        assert!(!g.ready() && g.takes("b") && !g.takes(&far));
        g.pick(&far);
        g.pick("b");
        assert!(g.ready() && g.picked == ["a", "b"]);
        g.pick("a");
        assert_eq!(g.picked, ["b"]);
        let full: Vec<String> = (0..MOST).map(|i| i.to_string()).collect();
        let full = making(&full.iter().map(String::as_str).collect::<Vec<_>>());
        assert!(!full.takes("more") && full.takes("0"), "one that is in can still be taken out");
    }

    #[test]
    fn a_group_is_known_by_the_computer_its_bots_are_on() {
        let far = hosts::session::tag("mini", "c");
        assert_eq!(making(&[&far]).tagged(), hosts::session::tag("mini", "g"));
        assert_eq!(making(&["a"]).tagged(), "g");
    }
}
