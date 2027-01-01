//! Making a bot: the sheet that asks for its name and looks, and the chat it is handed to at once, while its pocketd
//! still starts it.

use super::arrival::Arrival;
use super::dialog::{Dialog, NAME_MAX, pick_box};
use super::duplicate::CopyOf;
use super::face::{self, Act, Looks};
use super::menu::{AGENTS, Field, Menu};
use super::panel::RESPONSE;
use super::{Desktop, Page};
use crate::composer::quotes;
use crate::desktop::chrome::Screen;
use crate::glide::Glide;
use crate::spaces::Space;
use agents::bots::{Bot, Duplicate, NewBot, Verb, new_id};
use gpui_kit::component::input::Input;
use gpui_kit::prelude::FluentBuilder as _;
use gpui_kit::*;
use theme::*;

const WIDE: f32 = 440.;
const PAD: f32 = 16.;
pub(super) const PREVIEW: f32 = 112.;
const PICK: f32 = 34.;
const ACCESS: &str = "auto";

/// A bot as the sheet has it.
#[derive(Clone, Debug, PartialEq)]
pub(crate) struct Draft {
    /// The host it will run on; `None` is this computer.
    pub(super) host: Option<String>,
    /// The name it opens with.
    pub(super) name: String,
    /// The bot it is a copy of.
    pub(super) copy: Option<CopyOf>,
    pub(super) looks: Looks,
    /// What was written to it before it turned out it couldn't be made.
    pub(super) words: String,
    pub(super) error: Option<String>,
}

impl Draft {
    /// The one offered to a user who has `made` bots.
    pub(super) fn after(made: usize) -> Self {
        Self { host: None, name: String::new(), copy: None, looks: Looks::nth(made), words: String::new(), error: None }
    }
}

/// A bot its pocketd was asked for and hasn't started yet.
pub(super) struct Making {
    bot: String,
    draft: Draft,
    /// The bot that was on screen before.
    was: Option<String>,
}

impl Making {
    pub(super) fn is_of(&self, bot: &str) -> bool {
        self.bot == bot
    }

    /// The draft to try again with, holding what was written: `held`, then still `typed`.
    fn again(self, held: &[String], typed: &str, reason: String) -> Draft {
        let said = held.iter().map(String::as_str).chain([typed.trim()]).filter(|t| !t.is_empty());
        Draft { words: said.collect::<Vec<_>>().join("\n\n"), error: Some(reason), ..self.draft }
    }
}

fn boxed(d: Div) -> Div {
    d.rounded(px(14.)).bg(FILL_1).border(px(0.5)).border_color(SEPARATOR_STRONG)
}

/// What the sheet shows of a bot; `to` takes its clicks, and one on its way out has none.
pub(super) struct Sheet<'a> {
    pub(super) draft: &'a Draft,
    pub(super) face: AnyElement,
    pub(super) name: AnyElement,
    pub(super) computer: Option<AnyElement>,
    pub(super) ready: bool,
    pub(super) to: Option<WeakEntity<Desktop>>,
}

impl Sheet<'_> {
    /// `d` doing `act` when clicked.
    fn on(&self, d: Stateful<Div>, act: impl Fn(&mut Desktop, &mut Window, &mut Context<Desktop>) + 'static) -> Stateful<Div> {
        let Some(to) = self.to.clone() else { return d };
        d.cursor_pointer().on_click(move |_, window, cx| _ = to.update(cx, |this, cx| act(this, window, cx)))
    }

    fn pick(&self, d: Stateful<Div>, looks: Looks) -> Stateful<Div> {
        self.on(d, move |this, _, cx| {
            if let Some(Dialog::New(draft)) = &mut this.bots.dialog {
                draft.looks = looks;
            }
            cx.notify();
        })
    }

    fn shapes(&self) -> Div {
        let looks = self.draft.looks;
        let shapes = looks.shapes().enumerate().map(|(i, one)| {
            let on = one == looks;
            let face = face::face(one, PICK).when(on, |d| d.child(face::ring(one, PICK)));
            let cell = div().id(("bot-shape", i)).flex_1().h(px(PICK + 14.)).flex().items_center().justify_center().rounded(px(12.));
            self.pick(cell.when(!on, |d| d.hover(|s| s.bg(FILL_1))).child(face), one)
        });
        div().flex().children(shapes)
    }

    fn colors(&self) -> Div {
        let looks = self.draft.looks;
        let dots = looks.colors().enumerate().map(|(i, (one, color))| {
            let dot = div()
                .size(px(28.))
                .flex()
                .items_center()
                .justify_center()
                .rounded_full()
                .border(px(1.5))
                .border_color(if one == looks { TEXT_3.into() } else { transparent_black() })
                .child(div().size(px(21.)).rounded_full().bg(color).border(px(0.5)).border_color(SEPARATOR_STRONG));
            self.pick(div().id(("bot-color", i)).flex_1().flex().justify_center().child(dot), one)
        });
        div().flex().children(dots)
    }

    /// What comes along with a copy, and the box that has its memory come too.
    fn copy_note(&self) -> Option<Div> {
        let tick = div()
            .id("bot-copy-memory")
            .flex()
            .items_center()
            .gap(px(9.))
            .text_size(px(13.5))
            .child(ui::checkbox(self.draft.copy.as_ref()?.memory))
            .child(i18n::t("Copy its memory"));
        let tick = self.on(tick, |this, _, cx| {
            if let Some(Dialog::New(Draft { copy: Some(copy), .. })) = &mut this.bots.dialog {
                copy.memory = !copy.memory;
            }
            cx.notify();
        });
        let text = i18n::t("Its soul, settings and automations come along. The automations start switched off, and its chats stay behind.");
        let text = div().text_size(px(12.)).line_height(px(17.)).text_color(TEXT_3).child(text);
        Some(boxed(div()).px(px(14.)).py(px(11.)).flex().flex_col().gap(px(8.)).child(tick).child(text))
    }

    pub(super) fn view(self) -> Div {
        let label = |text: &'static str| div().px(px(PAD)).pb(px(6.)).text_size(px(12.5)).text_color(TEXT_2).child(i18n::t(text));
        let close = self.on(ui::icon_button("bot-dialog-close", "x"), |this, window, cx| this.close_overlay(window, cx));
        let head = div()
            .relative()
            .flex_none()
            .h(px(34.))
            .flex()
            .items_center()
            .justify_center()
            .text_size(px(16.5))
            .font_weight(FontWeight::MEDIUM)
            .child(i18n::t(if self.draft.copy.is_some() { "Duplicate bot" } else { "Create new bot" }))
            .child(div().absolute().right_0().top(px(3.)).child(close));
        let looks = boxed(div())
            .p(px(12.))
            .flex()
            .flex_col()
            .gap(px(10.))
            .child(self.shapes())
            .child(div().h(px(0.5)).mx(px(4.)).bg(SEPARATOR_STRONG))
            .child(self.colors());
        let half = |b: Stateful<Div>| b.h(px(36.)).rounded(px(18.)).flex_1().justify_center().text_size(px(14.));
        let cancel = self.on(half(ui::button("bot-dialog-cancel", ui::Variant::Secondary, None, i18n::t("Cancel"))), |this, window, cx| {
            this.close_overlay(window, cx);
        });
        let go = self.on(half(ui::button("bot-dialog-go", ui::Variant::Primary, None, i18n::t("Create"))), |this, window, cx| {
            this.submit_bot_dialog(window, cx);
        });
        let error = self.draft.error.clone().map(|e| div().px(px(PAD)).pt(px(10.)).text_size(px(12.5)).line_height(px(18.)).text_color(FAILED_TEXT).child(e));
        let copy = self.copy_note().map(|note| div().flex_none().pt(px(10.)).child(note));
        let form = div()
            .id("bot-form")
            .min_h_0()
            .overflow_y_scroll()
            .flex()
            .flex_col()
            .child(div().py(px(14.)).flex_none().flex().justify_center().child(self.face))
            .child(label("Name"))
            .child(boxed(div()).h(px(40.)).flex_none().px(px(PAD)).flex().items_center().child(div().flex_1().min_w_0().child(self.name)))
            .children(copy)
            .child(label("Avatar").pt(px(16.)))
            .child(looks)
            .children(self.computer.map(|c| div().flex().flex_col().child(label("Computer").pt(px(16.))).child(c)))
            .children(error);
        let card = ui::sheet(div().w(px(WIDE)).max_h_full().overflow_hidden().p(px(PAD)).flex().flex_col())
            .rounded(px(24.))
            .occlude()
            .text_color(TEXT)
            .child(head)
            .child(form)
            .child(div().flex_none().pt(px(18.)).flex().gap(px(8.)).child(cancel).child(go.when(!self.ready, |b| b.opacity(0.4))));
        div().absolute().inset_0().p(px(20.)).flex().items_center().justify_center().child(card)
    }
}

impl Desktop {
    pub(super) fn new_bot(&mut self, window: &mut Window, cx: &mut Context<Self>) {
        self.open_bot_dialog(Dialog::New(Draft::after(self.agents.bots.iter().count())), window, cx);
    }

    /// The computers whose pocketd keeps bots.
    pub(super) fn bot_computers(&self) -> Vec<Option<String>> {
        self.machine_order()
            .iter()
            .map(|s| s.host().map(str::to_string))
            .filter(|h| self.agents.bots.listed(h.as_deref().unwrap_or_default()) && self.machine_reach(h.as_deref()) == project::start::Reach::Online)
            .collect()
    }

    /// The glyph and name of the computer `d` picks, when there is more than one to pick from. A copy stays on its bot's.
    fn draft_computer(&self, d: &Draft) -> Option<(&'static str, String)> {
        let space = Space::on(d.host.as_deref());
        (d.copy.is_none() && self.bot_computers().len() > 1).then(|| (self.space_glyph(&space), self.space_name(&space)))
    }

    pub(super) fn new_bot_view(&mut self, draft: &Draft, ready: bool, cx: &mut Context<Self>) -> Div {
        let computer = self.draft_computer(draft).map(|(glyph, name)| {
            let field = pick_box(Field::Computer, icon(glyph, 14., TEXT_2), name);
            self.hang_bot_menu(Menu::Pick(Field::Computer), field, 42., false, cx).w_full().into_any_element()
        });
        let at = self.bots.preview.clone();
        let face = face::mascot("preview", draft.looks, Act::Awake, PREVIEW, cx.reduce_motion() || self.capturing);
        Sheet {
            draft,
            face: div().relative().child(face).child(measure(at)).into_any_element(),
            name: Input::new(&self.bots.fields.name).appearance(false).p_0().text_size(px(14.5)).into_any_element(),
            computer,
            ready,
            to: Some(cx.weak_entity()),
        }
        .view()
    }

    /// Asks for the bot and goes to its chat at once: what is written there waits until it has started.
    pub(super) fn create_bot(&mut self, d: Draft, name: String, window: &mut Window, cx: &mut Context<Self>) {
        let id = new_id();
        let bot = d.host.as_deref().map_or(id.clone(), |h| hosts::session::tag(h, &id));
        let usual = self.store.agents.default_agent(&self.agents);
        let provider = AGENTS.into_iter().find(|p| *p == usual).unwrap_or(AGENTS[0]);
        let (shape, color) = (d.looks.shape().to_string(), d.looks.color().to_string());
        let greet_in = self.store.general.language.spoken(i18n::system_tags().iter().map(String::as_str)).to_string();
        let new = NewBot { name: name.clone(), provider: provider.into(), access: ACCESS.into(), shape, color, greet_in, ..NewBot::default() };
        if !self.outbox.bot(&bot, asks(&d, new.clone())) {
            let offline = i18n::tf("{} is offline", &[&self.bot_host_name(&bot)]);
            if let Some(Dialog::New(d)) = &mut self.bots.dialog {
                d.error = Some(offline);
            }
            return cx.notify();
        }
        let NewBot { name, provider, access, shape, color, .. } = new;
        let source = d.host.clone().unwrap_or_default();
        let like = d.copy.as_ref().and_then(|c| self.agents.bots.get(&c.bot)).map(|b| (b.provider.clone(), b.access.clone()));
        let (provider, access) = like.unwrap_or((provider, access));
        self.agents.bots.making(&source, Bot { id: bot.clone(), name: name.clone(), provider, access, shape, color, ..Bot::default() });
        let computer = self.draft_computer(&d);
        let (words, was) = (d.words.clone(), self.store.bots.at.clone());
        self.close_overlay(window, cx);
        self.play_arrival(Arrival::new(&bot, &d, &name, computer, self.bots.preview.get()), cx);
        self.bots.making.push(Making { bot: bot.clone(), draft: Draft { name, ..d }, was });
        self.pick_bot(&bot);
        self.bots.page = Page::Threads;
        self.bots.fresh.insert(bot.clone());
        // At once: a chat that widens as the mascot flies to it would move the place it lands in.
        (self.bots.over, self.bots.glide) = (false, Glide::from(0.).response(RESPONSE));
        self.save_soon(cx);
        self.focus_bot_chat(Some(&bot), window, cx);
        self.talk(&bot, window, cx).await_word();
        if !words.is_empty() {
            self.write_in_talk(&bot, &words, window, cx);
        }
    }

    /// The bot on its way into the chat on screen.
    pub(crate) fn bot_arrival(&self) -> Option<Div> {
        let arrival = self.bots.arrival.as_ref()?;
        let here = self.screen == Screen::Bots && self.bot_shown().is_some_and(|b| b.id == arrival.bot);
        here.then(|| arrival.view(self.bots.landing.clone()))
    }

    pub(super) fn is_making(&self, bot: &str) -> bool {
        self.bots.making.iter().any(|m| m.is_of(bot))
    }

    pub(super) fn bot_created(&mut self, bot: &str, cx: &mut Context<Self>) {
        self.bots.making.retain(|m| !m.is_of(bot));
        self.flush_held(cx);
    }

    /// Takes the bot back, and the user to the sheet as they left it when they are still in its chat.
    pub(super) fn bot_not_created(&mut self, bot: &str, reason: String, window: &mut Window, cx: &mut Context<Self>) {
        let Some(at) = self.bots.making.iter().position(|m| m.bot == bot) else { return };
        let making = self.bots.making.remove(at);
        let typed = self.bots.talks.remove(bot).map(|t| quotes::expanded(&t.typed(cx), &t.attached.quotes)).unwrap_or_default();
        let here = self.screen == Screen::Bots && self.overlay.is_none() && self.store.bots.at.as_deref() == Some(bot);
        let held: Vec<String> = self.store.bots.held.iter().filter(|h| h.chat == bot).map(|h| h.said.text.clone()).collect();
        self.agents.bots.unmake(bot);
        self.store.bots.forget(bot);
        if !here {
            return self.fail(reason, cx);
        }
        (self.bots.arrival, self.store.bots.at) = (None, making.was.clone());
        self.save_soon(cx);
        self.open_bot_dialog(Dialog::New(making.again(&held, &typed, reason)), window, cx);
        // The user may be in the middle of a word meant for the chat.
        window.focus(&self.root, cx);
    }

    /// Plays `arrival` over the chat, and is done with it once the mascot has landed.
    fn play_arrival(&mut self, arrival: Option<Arrival>, cx: &mut Context<Self>) {
        self.bots.landing.set(None);
        self.bots.landed = None;
        self.bots.arrival = arrival.filter(|_| !self.capturing);
        let Some(arrival) = &mut self.bots.arrival else { return };
        arrival.still = cx.reduce_motion();
        let (since, takes) = (arrival.since, arrival.takes());
        cx.spawn(async move |this, cx| {
            cx.background_executor().timer(takes).await;
            this.update(cx, |this, cx| {
                if let Some(a) = this.bots.arrival.take_if(|a| a.since == since) {
                    this.bots.landed = Some((a.bot, a.mascot));
                    cx.notify();
                }
            })
            .ok();
        })
        .detach();
    }
}

/// What asks for the bot `new`, or for a copy that has its name and looks.
fn asks(d: &Draft, new: NewBot) -> Verb {
    let Some(CopyOf { bot, memory }) = &d.copy else { return Verb::Create(new) };
    let NewBot { name, shape, color, greet_in, .. } = new;
    Verb::Duplicate(Duplicate { from: bot.clone(), name, shape, color, memory: *memory, greet_in })
}

/// Keeps where its parent is drawn in `at`.
pub(super) fn measure(at: std::rc::Rc<std::cell::Cell<Option<Bounds<Pixels>>>>) -> impl IntoElement {
    canvas(move |b, _, _| at.set(Some(b)), |_, _, _, _| {}).absolute().inset_0()
}

pub(super) fn clipped(name: &str) -> String {
    name.trim().chars().take(NAME_MAX).collect()
}

#[cfg(test)]
mod tests {
    use super::{Draft, Making};

    #[test]
    fn a_bot_that_could_not_be_made_gives_back_its_sheet_and_every_word_written_to_it() {
        let held = ["Look at the crash".to_string(), "It is on tablets".to_string()];
        let draft = Draft { name: "Scout".into(), ..Draft::after(2) };
        let making = Making { bot: "b1".into(), draft: draft.clone(), was: None };
        let again = making.again(&held, " and phones ", "Claude Code is signed out".into());
        assert_eq!(again.words, "Look at the crash\n\nIt is on tablets\n\nand phones");
        assert_eq!(again.error.as_deref(), Some("Claude Code is signed out"));
        assert_eq!((again.name.as_str(), again.looks), ("Scout", draft.looks));
    }
}
