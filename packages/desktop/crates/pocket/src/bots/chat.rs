//! A bot's main chat or one of its threads: what was said as bubbles, and the box to write in.

mod ask;
mod attach;
mod bar;
pub(super) mod bubble;
mod card;
mod commands;
pub(super) mod composer;
pub(super) mod doing;
mod drafted;
pub(super) mod emoji;
mod files;
mod glide;
mod keep;
mod links;
pub(super) mod look;
mod made;
pub(super) mod notch;
mod page_card;
pub(super) mod preview;
mod quote;
mod react;
mod relay;
mod seek;
mod tray;
mod typed;

use super::Desktop;
use super::arrival::LANDED;
use super::create::measure;
use super::face::{Act, Looks, mascot};
use super::logic::{Phase, Tab, Tabs, ThreadNow};
use crate::chat::composer::suggest::{Prompt, Suggest};
use crate::chat::jump;
use crate::chat::markdown::Docs;
use crate::composer::quotes;
use crate::explorer::mermaid::{Diagrams, Resized};
use crate::status::Status;
use ::chat::rich::addresses;
use agents::Summary;
use agents::bot_chat::{Gap, Message, Picks, Row, reports, row_id, rows};
use agents::bots::{Bot, Page, Verb};
use agents::groups::{self, GroupVerb};
use bubble::Near;
use doing::Doing;
use glide::Glide;
use gpui_kit::component::input::{InputEvent, TextDecoration, TextareaState};
use gpui_kit::*;
use std::cell::Cell;
use std::collections::{HashMap, HashSet};
use std::ops::Range;
use std::rc::Rc;
use std::time::{Duration, Instant};
use theme::*;

/// The room on each side of a chat.
pub(super) const SIDE: f32 = 16.;
/// How near its top a chat is scrolled before the page before is asked for, in rows.
const NEAR_TOP: usize = 6;
/// What a new bot offers to be asked.
const STARTERS: [&str; 3] = ["Each morning, tell me what changed overnight", "Look through my open pull requests", "Find the flakiest test and fix it"];
/// The row under the messages, which says what the agent does.
const DOING: &str = "doing";
/// How long a message just sent counts as being worked on before its agent says so.
const TAKEN_UP: Duration = Duration::from_secs(10);

pub(super) use commands::Asked;
pub(super) use emoji::EMOJI_W;
pub(super) use made::Made;
pub(super) use react::QUICK_W;

/// The chats drawn so far, by the bot, the thread or the group each is of.
pub(super) type Talks = HashMap<String, Talk>;

#[derive(Clone, Copy, PartialEq)]
pub(super) enum Kind {
    Main,
    Thread,
    Group,
}

/// The colours of a message's code, worked out once at a time however fast it is written.
#[derive(Default)]
struct Coloured {
    /// The length of the text and whether it is dark, as last asked for.
    of: Option<(usize, bool)>,
    colours: Option<look::Highlighter>,
    busy: bool,
}

impl Coloured {
    /// Whether they are to be worked out now for a text of `len`, which counts as begun.
    fn wants(&mut self, len: usize, dark: bool) -> bool {
        let now = Some((len, dark));
        let wants = !self.busy && self.of != now;
        if wants {
            (self.of, self.busy) = (now, true);
        }
        wants
    }
}

/// A chat as this window shows it.
pub(super) struct Talk {
    pub(super) input: Entity<TextareaState>,
    /// What an address typed in it is written in.
    link: Rc<Cell<Hsla>>,
    /// The `/` list over it.
    suggest: Suggest,
    /// The placeholder `input` holds, which is only set as it changes.
    hint: String,
    /// How wide the box it is typed in was drawn, and the controls after the text in it.
    boxed: Rc<Cell<composer::Boxed>>,
    pub(super) rows: Vec<Row>,
    ids: Vec<String>,
    /// The messages with a card under them of what their thread made.
    reports: HashSet<String>,
    /// In a group, the threads whose work is under each message.
    pub(super) made: HashMap<String, Vec<String>>,
    /// The messages' revision when the rows were laid out, and whether the row under them was kept.
    laid: Option<(u64, bool)>,
    list: ListState,
    glide: Option<Glide>,
    /// Whether the user scrolled since the last frame.
    scrolled: Rc<Cell<bool>>,
    /// The message sent last.
    sent: String,
    doing: Doing,
    pops: notch::Pops,
    /// Whether the row of `doing` is kept under the messages: from the first time it is needed, so that nothing drops
    /// back down as an agent rests.
    pub(super) works: bool,
    /// When a message was sent that the agent has yet to work on.
    waits: Option<Instant>,
    /// Draws again once the line of what the agent does has to change.
    again: Option<Task<()>>,
    docs: Docs,
    /// How many of `docs` there are once those far from the screen are forgotten again.
    parsed_cap: usize,
    /// When it was last drawn.
    seen: Instant,
    /// The diagrams of each message that has one.
    diagrams: HashMap<String, (Entity<Diagrams>, Subscription)>,
    /// The colours of each message's code.
    colours: HashMap<String, Coloured>,
    files: files::Files,
    /// Whether the way back to its end is offered.
    jump: bool,
    /// What was said so far to the asks still open, by request.
    picks: HashMap<String, Picks>,
    /// Goes on to an ask's next question once the pick could be seen.
    turn: Option<Task<()>>,
    turned: Option<ask::Turned>,
    pub(in crate::bots) attached: attach::Attached,
    /// Where the field starts in its box, which moves as the text goes over the controls.
    left: ui::Eased,
    /// Whether the messages that wait are folded into a line.
    folded: bool,
    /// The message to go to, once it is held.
    wanted: Option<String>,
    /// The row just gone to, since when it is lit, and what draws it unlit again.
    lit: Option<(String, Instant, Task<()>)>,
    _sub: Subscription,
}

impl Talk {
    fn new(chat: &str, window: &mut Window, cx: &mut Context<Desktop>) -> Self {
        let link = Rc::new(Cell::new(Hsla::from(MD_LINK)));
        let ink = link.clone();
        let inked = move |text: &str| {
            let style = HighlightStyle { color: Some(ink.get()), ..Default::default() };
            addresses(text).into_iter().map(|(r, _)| TextDecoration::new(r, style)).collect()
        };
        let input = cx.new(|cx| TextareaState::new(window, cx).auto_grow(1, 8).submit_on_enter(true).decorate(inked));
        input.update(cx, |s, _| s.set_scrollbar_renderer(Some(Rc::new(|_, _, _| Empty.into_any_element()))));
        let id = chat.to_string();
        let sub = cx.subscribe_in(&input, window, move |this, input, ev: &InputEvent, window, cx| match ev {
            InputEvent::PressEnter { shift: false, .. } => this.send_talk(&id, window, cx),
            InputEvent::Change => {
                if let Some(talk) = this.bots.talks.get(&id) {
                    quotes::retoken(input, &talk.attached.quotes, cx);
                }
                this.draft_changed(Prompt::Bot(input.entity_id()), cx)
            }
            _ => cx.notify(),
        });
        let list = ListState::new(0, ListAlignment::Top, px(400.));
        list.set_follow_mode(FollowMode::Tail);
        let scrolled = Rc::new(Cell::new(false));
        let hears = scrolled.clone();
        list.set_scroll_handler(move |_, _, _| hears.set(true));
        Self {
            input,
            link,
            suggest: Suggest::default(),
            hint: String::new(),
            boxed: Rc::default(),
            rows: Vec::new(),
            ids: Vec::new(),
            reports: HashSet::new(),
            made: HashMap::new(),
            laid: None,
            list,
            glide: None,
            scrolled,
            sent: String::new(),
            doing: Doing::default(),
            pops: Default::default(),
            works: false,
            waits: None,
            again: None,
            docs: Docs::default(),
            parsed_cap: keep::PARSED,
            seen: Instant::now(),
            diagrams: HashMap::new(),
            colours: HashMap::new(),
            files: Default::default(),
            jump: false,
            picks: HashMap::new(),
            turn: None,
            turned: None,
            attached: Default::default(),
            left: Default::default(),
            folded: false,
            wanted: None,
            lit: None,
            _sub: sub,
        }
    }

    pub(super) fn focus(&self, window: &mut Window, cx: &mut Context<Desktop>) {
        self.input.update(cx, |s, cx| s.focus(window, cx));
    }

    /// What is typed in it and not sent.
    pub(super) fn typed(&self, cx: &App) -> String {
        self.input.read(cx).value().to_string()
    }

    /// Whether something is in its box.
    pub(super) fn writes(&self, cx: &App) -> bool {
        !self.typed(cx).trim().is_empty() || !self.attached.is_empty()
    }

    /// Whether something is quoted in what is typed.
    pub(super) fn quotes(&self, cx: &App) -> bool {
        !quotes::named(&self.typed(cx), &self.attached.quotes).is_empty()
    }

    /// Lays out the rows again once the messages changed. A chat at its end glides on to the new one, for `glides`.
    pub(super) fn lay_out(&mut self, revision: u64, messages: &[Message], of: Kind, glides: bool) {
        let laid = (revision, self.works);
        if self.laid.replace(laid) == Some(laid) {
            return;
        }
        self.pops.see(messages);
        if of == Kind::Group {
            (self.rows, self.made) = (groups::rows(messages), groups::reports(messages));
        } else {
            (self.rows, self.reports) = (rows(messages, of == Kind::Main), reports(messages, of == Kind::Main));
        }
        let mut ids: Vec<String> = self.rows.iter().map(|r| row_id(messages, *r)).collect();
        if self.works {
            ids.push(DOING.into());
        }
        let (gone, added) = swapped(&self.ids, &ids);
        let ends = gone.start == 0 && (self.list.is_following_tail() || self.glide.is_some());
        // One just sent to its end has no place yet to glide from.
        let at_end = self.list.is_following_tail() && self.list.logical_scroll_top().item_ix < self.ids.len();
        if let Some(row) = ids.get(gone.start).filter(|_| glides && gone.start > 0 && at_end).cloned() {
            self.list.pause_following_tail();
            self.glide = Some(Glide::new(row));
        }
        let top = self.list.logical_scroll_top();
        let at = stays_at(&self.ids, &ids, &gone, top.item_ix);
        self.list.splice(gone, added);
        if let Some(item_ix) = at {
            let same = self.ids.get(top.item_ix) == ids.get(item_ix);
            self.list.scroll_to(ListOffset { item_ix, offset_in_item: if same { top.offset_in_item } else { px(0.) } });
        }
        self.ids = ids;
        // Its first rows changed with its last, as when a new link brought other messages: there is no row to stay at.
        if ends {
            self.glide = None;
            self.list.set_follow_mode(FollowMode::Tail);
        }
    }

    /// Goes to its end, where the message `id` was just sent.
    fn note_sent(&mut self, id: String) {
        (self.sent, self.waits) = (id, Some(Instant::now()));
        if !self.list.is_following_tail() {
            self.glide = None;
            self.list.set_follow_mode(FollowMode::Tail);
        }
    }

    /// The first row that glides into place.
    fn first_new(&self) -> Option<usize> {
        let row = &self.glide.as_ref()?.row;
        self.ids.iter().position(|id| id == row)
    }

    /// Glides on by a frame, unless the user scrolled.
    pub(super) fn move_on(&mut self, window: &mut Window) {
        match self.first_new() {
            _ if self.scrolled.get() => self.glide = None,
            Some(ix) => glide::follow(&mut self.glide, ix, &self.list, window),
            // The row it follows gave way to another: only its end is left to go to.
            None if self.glide.take().is_some() => self.list.set_follow_mode(FollowMode::Tail),
            None => {}
        }
        self.scrolled.set(false);
    }

    /// Whether a message was sent that nobody works on yet.
    pub(super) fn waits(&self) -> bool {
        self.waits.is_some()
    }

    /// Whether the message `m` is the one just sent, with nothing said since.
    pub(super) fn is_last_sent(&self, m: Option<&Message>) -> bool {
        m.is_none_or(|m| m.id == self.sent && !m.unsent)
    }

    /// How far under its place the row `ix` still is.
    pub(super) fn rise(&self, ix: usize) -> f32 {
        let new = self.glide.as_ref().filter(|_| self.first_new().is_some_and(|first| ix >= first));
        new.map_or(0., |g| g.rise(Instant::now()))
    }

    /// Shows the agent at work from now on, until it says so itself: it is about to speak first.
    pub(super) fn await_word(&mut self) {
        self.waits = Some(Instant::now());
    }

    /// Whether the agent works, or is about to on what was just sent.
    pub(super) fn at_work(&mut self, busy: bool, unanswered: bool) -> bool {
        self.waits = self.waits.filter(|at| !busy && unanswered && at.elapsed() < TAKEN_UP);
        busy || self.waits.is_some()
    }

    /// Stays where it is as a row in it grows.
    pub(super) fn hold_still(&self) {
        self.list.pause_following_tail();
    }

    /// The diagrams of the message `id` of `chat`, which is this one.
    fn diagrams_of(&mut self, chat: &str, id: &str, cx: &mut Context<Desktop>) -> Entity<Diagrams> {
        if let Some((diagrams, _)) = self.diagrams.get(id) {
            return diagrams.clone();
        }
        let doc = self.docs.doc(id, cx);
        let diagrams = cx.new(|_| Diagrams::new(&doc));
        let (chat, row) = (chat.to_string(), id.to_string());
        let sub = cx.subscribe(&diagrams, move |this, _, _: &Resized, cx| {
            if let Some(talk) = this.bots.talks.get(&chat) {
                // One in a card or in an opened line has no row of its own.
                let own = talk.ids.iter().position(|id| *id == row).map(|ix| ix..ix + 1);
                talk.list.remeasure_items(own.unwrap_or(0..talk.ids.len()));
            }
            cx.notify();
        });
        self.diagrams.insert(id.to_string(), (diagrams.clone(), sub));
        diagrams
    }

    /// The colours of the code in `m`, a message of `chat`, which is this one; those it had until new ones are worked out.
    fn colours_of(&mut self, chat: &str, m: &Message, cx: &mut Context<Desktop>) -> Option<look::Highlighter> {
        let dark = is_dark();
        let held = self.colours.entry(m.id.clone()).or_default();
        if !held.wants(m.text.len(), dark) {
            return held.colours.clone();
        }
        let old = held.colours.clone();
        let (chat, id, text) = (chat.to_string(), m.id.clone(), m.text.clone());
        cx.spawn(async move |this, cx| {
            let colours = cx.background_spawn(async move { look::highlighter(&text, dark) }).await;
            this.update(cx, |this, cx| {
                if let Some(held) = this.bots.talks.get_mut(&chat).and_then(|t| t.colours.get_mut(&id)) {
                    (held.colours, held.busy) = (Some(colours), false);
                    cx.notify();
                }
            })
            .ok();
        })
        .detach();
        old
    }

    /// Whether it is scrolled far enough up to offer the way back to its end.
    fn far_up(&mut self) -> bool {
        let above = f32::from(self.list.max_offset_for_scrollbar().y + self.list.scroll_px_offset_for_scrollbar().y);
        self.jump = jump::jump_visibility(self.jump, above, false);
        self.jump
    }

    fn near_top(&self) -> bool {
        self.list.viewport_bounds().size.height > px(0.) && self.list.logical_scroll_top().item_ix < NEAR_TOP
    }
}

impl Desktop {
    /// `chat` as shown, made the first time.
    pub(super) fn talk(&mut self, chat: &str, window: &mut Window, cx: &mut Context<Self>) -> &mut Talk {
        self.bots.talks.entry(chat.to_string()).or_insert_with(|| Talk::new(chat, window, cx))
    }

    /// The bot `chat` is of, and the thread it is; "" for the main chat.
    pub(super) fn talk_of(&self, chat: &str) -> Option<(Bot, String)> {
        let bots = &self.agents.bots;
        match bots.thread(chat) {
            Some(t) => Some((bots.get(&t.bot_id)?.clone(), t.id.clone())),
            None => Some((bots.get(chat)?.clone(), String::new())),
        }
    }

    pub(super) fn talk_busy(&self, chat: &str) -> bool {
        if self.agents.bots.group(chat).is_some() {
            return self.agents.bots.group_work(chat).is_some_and(|w| w.choosing || !w.bots.is_empty());
        }
        self.chat_session(chat).and_then(Status::of) == Some(Status::Working)
    }

    /// What the mascot of `bot` does while it or one of its `threads` is at work: what it does in the chat on screen,
    /// or else in the first at work.
    pub(super) fn bot_work(&self, bot: &Bot, threads: &[ThreadNow]) -> Option<Act> {
        let at_work = |chat: &&str| self.talk_busy(chat) || self.bots.talks.get(*chat).is_some_and(Talk::waits);
        let shown = match self.bots.tabs.get(&bot.id).map(Tabs::at) {
            Some(Tab::Thread(id)) => Some(id.as_str()),
            _ => None,
        };
        let chats = shown.into_iter().chain([bot.id.as_str()]).chain(threads.iter().map(|t| t.thread.id.as_str()));
        let does = |chat: &str| doing::at_work(self.agents.bots.doing(chat).filter(|_| self.talk_busy(chat)), &bot.provider).1;
        // A thread that is only about to begin is at work too.
        chats.into_iter().find(at_work).map(does).or_else(|| threads.iter().any(|t| t.phase == Phase::Working).then_some(Act::Thinking))
    }

    /// Asks for the newest page of each bot's main chat and each group's it doesn't hold, which the list says a line of.
    pub(crate) fn ask_main_chats(&mut self) {
        let bots: Vec<String> = self.agents.bots.iter().map(|b| b.id.clone()).collect();
        for bot in bots {
            if self.agents.bots.wants_page(&bot) {
                self.outbox.bot(&bot, Verb::Chat { thread_id: String::new(), page: Page::default() });
            }
        }
        let groups: Vec<String> = self.agents.bots.groups().map(|g| g.id.clone()).collect();
        for group in groups {
            if self.agents.bots.wants_page(&group) {
                self.outbox.group(&group, GroupVerb::Chat(Page::default()));
            }
        }
    }

    pub(super) fn ask_older_of_group(&mut self, group: &str) {
        if self.bots.talks.get(group).is_some_and(Talk::near_top)
            && let Some(before) = self.agents.bots.wants_older(group)
        {
            self.outbox.group(group, GroupVerb::Chat(Page::older(before)));
        }
    }

    fn ask_page(&mut self, chat: &str, bot: &Bot, thread: &str) {
        if self.bot_online(bot) && self.agents.bots.wants_page(chat) {
            self.outbox.bot(&bot.id, Verb::Chat { thread_id: thread.into(), page: Page::default() });
        }
        if self.bots.talks.get(chat).is_some_and(Talk::near_top)
            && let Some(before) = self.agents.bots.wants_older(chat)
        {
            self.outbox.bot(&bot.id, Verb::Chat { thread_id: thread.into(), page: Page::older(before) });
        }
    }

    /// The bot's `thread`, or its main chat for "", over the box to write in.
    pub(super) fn bot_talk(&mut self, bot: &Bot, thread: &str, window: &mut Window, cx: &mut Context<Self>) -> Stateful<Div> {
        let chat = if thread.is_empty() { bot.id.clone() } else { thread.to_string() };
        self.let_go_of_chats();
        self.ask_page(&chat, bot, thread);
        let busy = self.talk_busy(&chat);
        let making = self.is_making(&chat);
        let talk = self.talk(&chat, window, cx);
        if making && talk.waits.is_some() {
            talk.waits = Some(Instant::now());
        }
        let held = self.agents.bots.chat(&chat);
        let (loaded, empty) = held.map_or((false, true), |c| (c.loaded, c.messages.is_empty()));
        let mut working = busy;
        if let (Some(c), Some(talk)) = (held, self.bots.talks.get_mut(&chat)) {
            working = talk.at_work(busy, talk.is_last_sent(c.messages.last()));
            // An empty main chat shows the work in its middle, not in a row.
            let working = working && !(empty && thread.is_empty());
            talk.works |= working;
            talk.lay_out(c.revision, &c.messages, if thread.is_empty() { Kind::Main } else { Kind::Thread }, !cx.reduce_motion());
            talk.move_on(window);
            let now = self.agents.bots.doing(&chat).filter(|_| busy);
            talk.again = talk.doing.set(working.then(|| doing::at_work(now, &bot.provider)), &bot.id, Looks::of(bot), Instant::now()).map(|wait| {
                cx.spawn(async move |this, cx| {
                    cx.background_executor().timer(wait).await;
                    this.update(cx, |_, cx| cx.notify()).ok();
                })
            });
        }
        self.seek(&chat, cx);
        let body = if empty && loaded && thread.is_empty() {
            // Its question can arrive just after the session says it waits for the user.
            let asks = self.chat_session(&chat).and_then(Status::of) == Some(Status::NeedsYou);
            self.hello(bot, working || asks, window, cx).into_any_element()
        } else {
            self.talk_list(&chat, cx)
        };
        // One that never started has no agent to write to.
        let dead = self.thread_now(thread).is_some_and(|t| t.session.is_none() && !t.thread.error.is_empty());
        let composer = (!dead).then(|| self.talk_composer(&chat, bot, thread, window, cx));
        let whole = div().id(SharedString::from(format!("talk-{chat}")));
        let drop = composer.is_some().then(|| self.drop_here(&chat, cx));
        whole
            .relative()
            .flex_1()
            .min_h_0()
            .flex()
            .flex_col()
            .children(drop)
            .child(div().flex_1().min_h_0().child(body))
            .children(composer)
            .child(self.bots.pictures.clone())
    }

    /// The rows of `chat`, with the way back to its end once it is scrolled far up.
    pub(super) fn talk_list(&mut self, chat: &str, cx: &mut Context<Self>) -> AnyElement {
        let Some(talk) = self.bots.talks.get_mut(chat) else { return Empty.into_any_element() };
        talk.seen = Instant::now();
        talk.forget_far(self.agents.bots.chat(chat).map_or(&[], |c| &c.messages));
        let far = talk.far_up() && talk.glide.is_none();
        let (state, of, chat) = (talk.list.clone(), chat.to_string(), chat.to_string());
        let rows = list(state.clone(), cx.processor(move |this, ix, _, cx| this.talk_row(&chat, ix, cx))).size_full().pt(px(glide::TOP)).pb(px(glide::BOTTOM));
        let pill = far.then(|| {
            jump::pill(cx.listener(move |_, _: &ClickEvent, _, cx| {
                state.set_follow_mode(FollowMode::Tail);
                cx.notify();
            }))
        });
        let whole = div().relative().size_full().child(rows).children(pill).into_any_element();
        let writable = !self.agents.observe_only();
        self.chats.select.update(cx, |s, cx| s.offers_pill(&of, whole, writable, cx)).size_full().into_any_element()
    }

    fn talk_row(&mut self, chat: &str, ix: usize, cx: &mut Context<Self>) -> AnyElement {
        if let Some(group) = self.agents.bots.group(chat).cloned() {
            return self.group_row(&group, ix, cx);
        }
        let Some((bot, thread)) = self.talk_of(chat) else { return Empty.into_any_element() };
        let Some(talk) = self.bots.talks.get(chat) else { return Empty.into_any_element() };
        let rise = talk.rise(ix);
        let under = matches!(talk.rows.get(ix + 1), Some(Row::Said { gap: Gap::Near, .. }));
        let (gap, body) = match talk.rows.get(ix).copied() {
            // A group's.
            Some(Row::Answered(_)) => return Empty.into_any_element(),
            None => (8., talk.doing.row(chat, Looks::of(&bot), cx.reduce_motion()).into_any_element()),
            Some(Row::Time { at, .. }) => (if ix == 0 { 4. } else { 22. }, bubble::time(at).into_any_element()),
            Some(Row::Answers { first, last, gap }) => {
                let held = self.agents.bots.chat(chat).and_then(|c| c.messages.get(first..=last)).unwrap_or_default();
                let answers: Vec<Message> = held.iter().filter(|m| m.answers(true)).cloned().collect();
                let ends = answers.iter().filter(|m| talk.reports.contains(&m.id)).map(|m| m.thread_id.clone()).collect();
                let said = self.answers(chat, &bot, &answers, cx);
                (room(gap), self.over_made(said, ends, true, cx))
            }
            Some(Row::Said { ix: at, gap }) => {
                let Some(m) = self.agents.bots.chat(chat).and_then(|c| c.messages.get(at)).cloned() else { return Empty.into_any_element() };
                let main = thread.is_empty();
                let ends = talk.reports.contains(&m.id).then(|| if main { m.thread_id.clone() } else { thread.clone() }).into_iter().collect();
                let said = self.talk_message(chat, &bot, &thread, &m, Near { over: gap == Gap::Near, under }, cx);
                (room(gap), self.over_made(said, ends, main, cx))
            }
        };
        let lit = self.bots.talks.get(chat).is_some_and(|t| t.is_lit(ix));
        let row = div().w_full().relative().top(px(rise)).px(px(SIDE)).pt(px(if ix == 0 { 8. } else { gap }));
        row.children(lit.then(|| lit_row(gap))).child(body).into_any_element()
    }

    /// A chat nothing was said in yet: who the bot is, and what it could be asked, unless it is `about_to_speak`.
    fn hello(&self, bot: &Bot, about_to_speak: bool, window: &Window, cx: &mut Context<Self>) -> Div {
        let arrival = self.bots.arrival.as_ref().filter(|a| a.flies(&bot.id));
        let come = |part: &'static str, after: f32, content: Box<dyn Fn() -> AnyElement>| match arrival {
            Some(a) => a.settle(part, after, content),
            None => content(),
        };
        let name = bot.name.clone();
        let on = i18n::tf("Runs {} on {}", &[&self.agent_name(&bot.provider), &self.bot_host_name(&bot.id)]);
        let (this, chat) = (cx.weak_entity(), bot.id.clone());
        let chips = move || {
            let chips = STARTERS.into_iter().enumerate().map(|(i, text)| {
                let (this, chat) = (this.clone(), chat.clone());
                ui::chip(("bot-starter", i), false)
                    .h(px(30.))
                    .px(px(12.))
                    .rounded_full()
                    .border_1()
                    .border_color(SEPARATOR_STRONG)
                    .text_size(px(12.5))
                    .child(i18n::t(text))
                    .on_click(move |_, window, cx| _ = this.update(cx, |this, cx| this.write_in_talk(&chat, i18n::t(text), window, cx)))
            });
            div().mt(px(14.)).max_w(px(560.)).px(px(16.)).flex().flex_wrap().justify_center().gap(px(8.)).children(chips).into_any_element()
        };
        let soon = || div().mt(px(14.)).h(px(30.)).text_size(px(12.5)).text_color(TEXT_3).child(i18n::t("Getting ready to say hello…")).into_any_element();
        let title = move || div().mt(px(8.)).text_size(px(17.)).font_weight(FontWeight::SEMIBOLD).text_color(TEXT).child(name.clone()).into_any_element();
        let about = move || div().text_size(px(13.)).text_color(TEXT_3).child(on.clone()).into_any_element();
        // This chat can stay open for hours.
        let still = cx.reduce_motion() || self.capturing || !window.is_window_active();
        let act = if about_to_speak { self.bot_work(bot, &[]).unwrap_or(Act::Thinking) } else { Act::Awake };
        let landed = self.bots.landed.as_ref().filter(|l| l.0 == bot.id).map(|l| l.1.clone());
        let face = arrival.is_none().then(|| mascot(format!("hello-{}", bot.id), Looks::of(bot), act, LANDED, still).of(&bot.id).from(landed));
        div()
            .size_full()
            .flex()
            .flex_col()
            .items_center()
            .justify_center()
            .gap(px(6.))
            .child(div().relative().size(px(LANDED)).flex_none().children(face).child(measure(self.bots.landing.clone())))
            .child(come("name", 160., Box::new(title)))
            .child(come("about", 210., Box::new(about)))
            .child(if about_to_speak { come("soon", 260., Box::new(soon)) } else { come("starters", 260., Box::new(chips)) })
    }

    /// The thread `id` as a chat names it; `None` once it is gone.
    fn named_thread(&self, id: &str) -> Option<ThreadNow<'_>> {
        self.thread_now(id).filter(|_| !id.is_empty())
    }

    /// The session whose files a message's links are read from.
    fn message_session(&self, chat: &str, m: &Message) -> Option<&Summary> {
        if let Some(seat) = self.agents.bots.group(chat).filter(|_| m.thread_id.is_empty()).and_then(|g| g.member(&m.author)) {
            return self.agents.get(&seat.agent_id);
        }
        self.chat_session(if m.thread_id.is_empty() { chat } else { &m.thread_id })
    }
}

/// Where the row `top` of `old`, or the first after it still there, is in `new`, when `gone` took it out. A page that came
/// with a new last message takes all of them out.
fn stays_at(old: &[String], new: &[String], gone: &Range<usize>, top: usize) -> Option<usize> {
    old.get(top..).filter(|_| gone.contains(&top))?.iter().find_map(|id| new.iter().position(|n| n == id))
}

/// The rows of `old` that go, and how many of `new` come in their place; those before and after stay.
fn swapped(old: &[String], new: &[String]) -> (Range<usize>, usize) {
    let (gone, added) = ::chat::splice(old, new);
    let stay = old[gone.clone()].iter().rev().zip(new[gone.start..].iter().rev()).take_while(|(a, b)| a == b).count();
    (gone.start..gone.end - stay, added - stay)
}

/// What lies behind the row just gone to, `gap` under the one before it.
pub(super) fn lit_row(gap: f32) -> Div {
    div().absolute().left(px(6.)).right(px(6.)).top(px(gap - 5.)).bottom(px(-5.)).rounded(px(14.)).bg(FILL_2)
}

pub(super) fn room(gap: Gap) -> f32 {
    match gap {
        Gap::Wide => 14.,
        Gap::After => 5.,
        Gap::Near => 3.,
    }
}

#[cfg(test)]
mod tests {
    use super::{Coloured, stays_at, swapped};

    fn rows(ids: &str) -> Vec<String> {
        ids.split_whitespace().map(String::from).collect()
    }

    #[test]
    fn a_chat_stays_at_the_row_on_screen_when_older_ones_come() {
        let at = |old: &str, new: &str, top| {
            let (old, new) = (rows(old), rows(new));
            stays_at(&old, &new, &swapped(&old, &new).0, top)
        };
        assert_eq!(at("time-c c d", "time-a a b c d", 0), Some(3), "at its very top");
        assert_eq!(at("time-c c d", "time-a a b c d", 1), None, "the list keeps it itself");
        assert_eq!(at("c d e", "a b c d e new", 1), Some(3), "with a new last one");
        assert_eq!(at("a b", "a b c", 0), None);
        assert_eq!(at("a b", "x y", 0), None);
    }

    #[test]
    fn code_is_coloured_once_at_a_time_and_again_once_more_was_written() {
        let mut c = Coloured::default();
        assert!(c.wants(5, false) && !c.wants(9, false));
        c.busy = false;
        assert!(c.wants(9, false));
        c.busy = false;
        assert!(!c.wants(9, false) && c.wants(9, true));
    }

    #[test]
    fn only_the_rows_that_changed_are_swapped() {
        assert_eq!(swapped(&rows("a b c"), &rows("a b c d")), (3..3, 1), "one more at the end");
        assert_eq!(swapped(&rows("c d"), &rows("a b c d")), (0..0, 2), "older ones at the top");
        assert_eq!(swapped(&rows("a b c"), &rows("a x y c")), (1..2, 2), "one in the middle");
        assert_eq!(swapped(&rows("a b"), &rows("c d e")), (0..2, 3), "another chat");
        assert_eq!(swapped(&rows("a a"), &rows("a")), (1..2, 0), "a row counts for one end only");
    }
}
