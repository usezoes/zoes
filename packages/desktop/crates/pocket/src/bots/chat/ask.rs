use super::Desktop;
use super::bubble::{Near, act, theirs};
use crate::bots::fold::Fold;
use crate::bots::page::small;
use agents::bot_chat::{Answer, Message, Picks, answers_at_once};
use agents::{Decision, Permission, Question};
use gpui_kit::prelude::FluentBuilder as _;
use gpui_kit::*;
use std::time::{Duration, Instant};
use theme::*;

/// An option's letter: A, B, C.
fn letter(i: usize, on: bool) -> Div {
    let name = char::from(b'A' + (i % 26) as u8).to_string();
    tile(on).font_family(MONO).text_size(px(12.)).font_weight(FontWeight::SEMIBOLD).child(name)
}

fn tile(on: bool) -> Div {
    div()
        .size(px(22.))
        .flex_none()
        .flex()
        .items_center()
        .justify_center()
        .rounded(px(6.))
        .map(|d| if on { d.bg(SUCCESS).text_color(ON_TEXT) } else { d.bg(FILL_3).text_color(TEXT_2) })
}

impl Desktop {
    /// What a chat's agent asks, or how that was answered. The main chat names the thread that asks.
    pub(in crate::bots) fn ask_card(&self, chat: &str, thread: &str, m: &Message, near: Near, cx: &mut Context<Self>) -> AnyElement {
        let Some(ask) = &m.ask else { return Empty.into_any_element() };
        let from = (thread.is_empty() && !m.thread_id.is_empty()).then(|| self.thread_link(&m.thread_id, m, cx)).flatten();
        let card = theirs(near).w_full().max_w(px(440.)).px(px(14.)).py(px(12.)).flex().flex_col().gap(px(8.)).children(from);
        let questions = ask.questions();
        match (questions.is_empty(), m.closed) {
            (true, true) => allowed(ask, m.answer.as_ref()).into_any_element(),
            (true, false) if ask.skill.is_some() => self.skill_ask(card, chat, ask, cx).into_any_element(),
            (true, false) => self.permission(card, chat, ask, cx).into_any_element(),
            (false, true) => card.children(questions.iter().map(|q| answered(q, m.answer.as_ref()))).into_any_element(),
            (false, false) => card.child(self.questions(chat, thread, m, ask, cx)).into_any_element(),
        }
    }

    fn skill_ask(&self, card: Div, chat: &str, ask: &Permission, cx: &mut Context<Self>) -> Div {
        let Some(skill) = &ask.skill else { return card };
        let title = i18n::tf(if skill.was.is_empty() { "Add the skill {}?" } else { "Change the skill {}?" }, &[&skill.name]);
        let button = |key: &str, variant, label: &str, decision: Decision| {
            let id = ask.request_id.clone();
            small(SharedString::from(format!("ask-{key}-{}", ask.request_id)), variant, i18n::t(label).to_string()).on_click(cx.listener(
                move |this, _: &ClickEvent, _, cx| {
                    this.outbox.resolve(&id, decision);
                    cx.notify();
                },
            ))
        };
        let buttons = [button("allow", ui::Variant::Primary, "Add", Decision::Allow), button("deny", ui::Variant::Ghost, "Not now", Decision::Deny)];
        card.child(ask_head("book", title))
            .child(self.proposed_skill(chat, skill, cx))
            .when(!self.agents.observe_only(), |d| d.child(div().flex().gap(px(6.)).children(buttons)))
    }

    fn permission(&self, card: Div, chat: &str, ask: &Permission, cx: &mut Context<Self>) -> Div {
        let (verb, what) = what_of(ask);
        // The main chat and the thread each fold their own.
        let fold = Fold { id: format!("ask-{chat}-{}", ask.request_id), text: &what, cols: 52, line: 18., ink: TEXT_2 };
        let body = div()
            .px(px(10.))
            .py(px(8.))
            .rounded(px(9.))
            .bg(FILL_2)
            .overflow_hidden()
            .font_family(code_font())
            .text_size(px(12.5))
            .line_height(px(18.))
            .text_color(TEXT)
            .child(self.folded(fold, what.clone(), cx));
        let button = |key: &str, v, label: &str| {
            let label = div().min_w_0().truncate().child(label.to_string());
            small(SharedString::from(format!("ask-{key}-{}", ask.request_id)), v, label).max_w_full()
        };
        let answer = |decision: Decision| {
            let id = ask.request_id.clone();
            cx.listener(move |this, _: &ClickEvent, _, cx| {
                this.outbox.resolve(&id, decision);
                cx.notify();
            })
        };
        let (allow, deny) = (answer(Decision::Allow), answer(Decision::Deny));
        let always: Vec<_> = ask
            .options
            .iter()
            .map(|o| {
                let (id, option) = (ask.request_id.clone(), o.id.clone());
                button(&o.id, ui::Variant::Secondary, &o.label).on_click(cx.listener(move |this, _: &ClickEvent, _, cx| {
                    this.outbox.allow_with(&id, &option);
                    cx.notify();
                }))
            })
            .collect();
        let buttons = div()
            .flex()
            .flex_wrap()
            .gap(px(6.))
            .child(button("allow", ui::Variant::Primary, i18n::t("Allow")).on_click(allow))
            .children(always)
            .child(button("deny", ui::Variant::Ghost, i18n::t("Deny")).on_click(deny));
        card.child(ask_head("shield", verb)).child(body).when(!self.agents.observe_only(), |d| d.child(buttons))
    }

    fn questions(&self, chat: &str, thread: &str, m: &Message, ask: &Permission, cx: &mut Context<Self>) -> AnyElement {
        let talk = self.bots.talks.get(chat);
        let asking = Asking {
            chat: chat.into(),
            ask: ask.clone(),
            questions: ask.questions(),
            picks: talk.and_then(|t| t.picks.get(&ask.request_id)).cloned().unwrap_or_default(),
            goes_on: talk.is_some_and(|t| t.turn.is_some()),
            elsewhere: (thread != m.thread_id).then(|| m.thread_id.clone()),
            watched: self.agents.observe_only(),
            to: cx.weak_entity(),
        };
        let turned = talk.and_then(|t| t.turned.as_ref()).filter(|t| t.request == ask.request_id && !cx.reduce_motion() && !self.capturing);
        let Some(&Turned { at, from, .. }) = turned else { return asking.view().into_any_element() };
        let id = SharedString::from(format!("asking-{}-{at:?}-{:?}-{}", ask.request_id, asking.picks, asking.goes_on));
        let page = move || {
            let asking = asking.clone();
            let play = move |d: Div, _: f32| {
                let on = ui::ease::cubic_bezier(0.22, 1., 0.36, 1.)((at.elapsed().as_secs_f32() / SLIDE.as_secs_f32()).min(1.));
                d.opacity(on).left(px(from * (1. - on))).child(asking.view())
            };
            div().relative().with_animation("page", Animation::new(SLIDE), play).into_any_element()
        };
        ui::own_view(id, page).into_any_element()
    }

    /// Picks `label` for the question shown, and goes on to the next once the pick could be seen.
    pub(in crate::bots) fn pick_answer(&mut self, chat: &str, ask: &Permission, label: &str, cx: &mut Context<Self>) {
        let questions = ask.questions();
        let Some(talk) = self.bots.talks.get_mut(chat) else { return };
        let picks = talk.picks.entry(ask.request_id.clone()).or_default();
        picks.pick(&questions, label);
        let several = questions.get(picks.at()).is_some_and(|q| q.multi_select);
        if answers_at_once(&questions) {
            return self.answer_next(chat, ask, cx);
        }
        talk.turn = (!several).then(|| {
            let (chat, ask) = (chat.to_string(), ask.clone());
            cx.spawn(async move |this, cx| {
                cx.background_executor().timer(SEEN).await;
                this.update(cx, |this, cx| this.answer_next(&chat, &ask, cx)).ok();
            })
        });
        cx.notify();
    }

    /// Goes on from the question shown, and answers `ask` after its last.
    pub(super) fn answer_next(&mut self, chat: &str, ask: &Permission, cx: &mut Context<Self>) {
        let Some(talk) = self.bots.talks.get_mut(chat) else { return };
        let picks = talk.picks.entry(ask.request_id.clone()).or_default();
        let was = picks.at();
        let answers = picks.next(&ask.questions());
        if picks.at() != was {
            talk.turned = Some(Turned { request: ask.request_id.clone(), at: Instant::now(), from: SLIDE_BY });
        }
        talk.turn = None;
        if let Some(answers) = answers {
            self.outbox.answer(&ask.request_id, &answers);
        }
        cx.notify();
    }

    fn answer_back(&mut self, chat: &str, request: &str, cx: &mut Context<Self>) {
        let Some(talk) = self.bots.talks.get_mut(chat) else { return };
        talk.picks.entry(request.into()).or_default().back();
        (talk.turn, talk.turned) = (None, Some(Turned { request: request.into(), at: Instant::now(), from: -SLIDE_BY }));
        cx.notify();
    }
}

/// How long a pick shows before the next question takes its place.
const SEEN: Duration = Duration::from_millis(180);
const SLIDE: Duration = Duration::from_millis(250);
const SLIDE_BY: f32 = 8.;

/// When an ask last went to another of its questions, and the side that one came in from.
pub(super) struct Turned {
    request: String,
    at: Instant,
    from: f32,
}

/// The question an ask is at, over what was said to those before it.
#[derive(Clone)]
struct Asking {
    chat: String,
    ask: Permission,
    questions: Vec<Question>,
    picks: Picks,
    /// It is about to go on to the next question.
    goes_on: bool,
    /// The thread that asks, when that is not the chat it is drawn in.
    elsewhere: Option<String>,
    /// The user can only look.
    watched: bool,
    to: WeakEntity<Desktop>,
}

impl Asking {
    /// `d` doing `act` when clicked.
    fn on(&self, d: Stateful<Div>, act: impl Fn(&mut Desktop, &Asking, &mut Window, &mut Context<Desktop>) + 'static) -> Stateful<Div> {
        let asking = self.clone();
        d.on_click(move |_, window, cx| _ = asking.to.update(cx, |this, cx| act(this, &asking, window, cx)))
    }

    fn view(&self) -> Div {
        let at = self.picks.at();
        let Some(q) = self.questions.get(at) else { return div() };
        let request = &self.ask.request_id;
        let before = (0..at).map(|i| {
            let said = self.picks.said(i).unwrap_or_default();
            let line = div().min_w_0().flex_1().child(self.questions[i].question.clone()).child(div().text_color(TEXT_2).child(said));
            div().flex().items_start().gap(px(8.)).text_size(px(12.5)).line_height(px(18.)).text_color(TEXT_3).child(icon("check", 14., TEXT_3)).child(line)
        });
        let several = self.questions.len() > 1;
        let position = several.then(|| {
            let of = i18n::tf("{} of {}", &[&(at + 1).to_string(), &self.questions.len().to_string()]);
            div().flex_none().text_size(px(12.)).line_height(px(20.)).text_color(TEXT_3).child(of)
        });
        let options = q.options.iter().enumerate().map(|(i, o)| {
            let label = o.label.clone();
            let row = option(SharedString::from(format!("pick-{request}-{at}-{i}")), letter(i, self.picks.has(at, &label)), &label, &o.description);
            if self.watched { row } else { self.on(row, move |this, asking, _, cx| this.pick_answer(&asking.chat, &asking.ask, &label, cx)) }
        });
        let write = self.elsewhere.clone().map(|thread| {
            let row = option(SharedString::from(format!("write-{request}")), tile(false).child(icon("pencil", 12., TEXT_2)), i18n::t("Write an answer"), "");
            self.on(row, move |this, _, window, cx| this.open_thread(&thread, window, cx))
        });
        let said = self.picks.said(at).is_some();
        let back = (at > 0).then(|| {
            let back = small(SharedString::from(format!("back-{request}")), ui::Variant::Ghost, i18n::t("Back"));
            self.on(back, |this, asking, _, cx| this.answer_back(&asking.chat, &asking.ask.request_id, cx))
        });
        let next = (q.multi_select || said && several && !self.goes_on).then(|| {
            let label = i18n::t(if at + 1 < self.questions.len() { "Next" } else { "Answer" });
            let next = small(SharedString::from(format!("answer-{request}")), ui::Variant::Primary, label);
            if said { self.on(next, |this, asking, _, cx| this.answer_next(&asking.chat, &asking.ask, cx)) } else { next.opacity(0.35).cursor_default() }
        });
        let buttons = (!self.watched && (back.is_some() || next.is_some()))
            .then(|| div().h(px(28.)).flex().items_center().gap(px(6.)).children(back).child(div().flex_1()).children(next));
        div()
            .flex()
            .flex_col()
            .gap(px(8.))
            .children(before)
            .child(div().flex().items_start().gap(px(12.)).child(asks(q, TEXT).flex_1().min_w_0()).children(position))
            .when(q.multi_select, |d| d.child(div().mt(px(-4.)).text_size(px(12.)).text_color(TEXT_3).child(i18n::t("Select one or more."))))
            .child(div().mx(px(-8.)).flex().flex_col().children(options).children(write))
            .children(buttons)
    }
}

fn asks(q: &Question, ink: Token) -> Div {
    div().text_size(px(14.)).line_height(px(20.)).font_weight(FontWeight::SEMIBOLD).text_color(ink).child(q.question.clone())
}

fn option(id: SharedString, lead: Div, label: &str, hint: &str) -> Stateful<Div> {
    let hint = (!hint.is_empty()).then(|| div().text_size(px(12.)).line_height(px(16.)).text_color(TEXT_3).child(hint.to_string()));
    div().id(id).px(px(8.)).py(px(7.)).flex().items_start().gap(px(10.)).rounded(px(12.)).cursor_pointer().hover(|s| s.bg(FILL_2)).child(lead).child(
        div()
            .flex_1()
            .min_w_0()
            .pt(px(1.5))
            .flex()
            .flex_col()
            .child(div().text_size(px(14.)).line_height(px(19.)).text_color(TEXT).child(label.to_string()))
            .children(hint),
    )
}

/// A question that is over, over the answer it got.
fn answered(q: &Question, answer: Option<&Answer>) -> Div {
    let said = answer.and_then(|a| a.answers.get(&q.question));
    let (lead, text) = match said {
        Some(said) => match q.options.iter().position(|o| o.label == *said) {
            Some(i) => (letter(i, true), said.clone()),
            None if q.multi_select => (tile(true).child(icon("check", 12., ON_TEXT)), said.clone()),
            None => (tile(false).child(icon("pencil", 12., TEXT_2)), said.clone()),
        },
        None => (tile(false).child(icon("minus", 12., TEXT_3)), i18n::t("Not answered").to_string()),
    };
    let ink = if said.is_some() { TEXT } else { TEXT_3 };
    div()
        .flex()
        .flex_col()
        .gap(px(7.))
        .child(asks(q, TEXT_3).font_weight(FontWeight::MEDIUM))
        .child(div().flex().items_center().gap(px(10.)).text_size(px(14.)).text_color(ink).child(lead).child(div().min_w_0().child(text)))
}

fn ask_head(glyph: &str, title: impl Into<SharedString>) -> Div {
    div()
        .flex()
        .items_center()
        .gap(px(8.))
        .text_size(px(14.))
        .font_weight(FontWeight::SEMIBOLD)
        .text_color(TEXT)
        .child(icon(glyph, 15., WAITING_TEXT))
        .child(div().min_w_0().child(title.into()))
}

/// "You allowed `pnpm test`".
fn allowed(ask: &Permission, answer: Option<&Answer>) -> Div {
    let (glyph, said) = match answer.map(|a| a.decision.as_str()) {
        Some("allow") if ask.skill.is_some() => ("circle-check", i18n::t("You approved the skill")),
        Some(_) if ask.skill.is_some() => ("circle-x", i18n::t("You didn't add the skill")),
        Some("allow") => ("circle-check", i18n::t("You allowed")),
        Some(_) => ("circle-x", i18n::t("You refused")),
        None => ("clock", i18n::t("No longer needed:")),
    };
    let what = div().min_w_0().truncate().font_family(code_font()).text_size(px(12.)).child(what_of(ask).1);
    act(glyph, TEXT_3).child(div().flex_none().child(said)).child(what)
}

/// "Run a command", and the command.
fn what_of(ask: &Permission) -> (&'static str, String) {
    let title = match ask.detail.kind.as_str() {
        "shell" => i18n::t("Run a command"),
        "read" => i18n::t("Read a file"),
        "edit" | "write" => i18n::t("Edit a file"),
        "search" => i18n::t("Search"),
        "task" => i18n::t("Start an agent"),
        _ => i18n::t("Use a tool"),
    };
    (title, ask.parts().1)
}
