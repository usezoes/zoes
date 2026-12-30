use super::face::{Act, Looks, Stir, face, mascot, posing};
use super::group::cluster;
use super::logic::{Line, Phase, line};
use super::menu::{Menu, more_button};
use super::outbox::Away;
use super::threads::goes_on;
use crate::desktop::Desktop;
use crate::desktop::chrome::{Column, HAS_LIGHTS, HEADER, SEAM, TOGGLE, aside_head_pad, aside_title, drag_area, seam_grip};
use crate::sidebar::rail::{bottom_bar, slot};
use crate::status::Status;
use crate::util::{ago, now_ms};
use agents::bot_chat::{Chat, Message};
use agents::bots::Bot;
use agents::groups::Group;
use agents::{Permission, Summary};
use gpui_kit::component::tooltip::Tooltip;
use gpui_kit::prelude::FluentBuilder as _;
use gpui_kit::*;
use store::bots::Folder;
use theme::*;
use workspace::tree::Axis;

/// How clear the face and name of a bot that is paused or offline are.
const AWAY: f32 = 0.5;
/// How many faces a folded folder shows, and how large.
const STACKED: usize = 4;
const STACKED_FACE: f32 = 18.;

/// A bot dragged by its row, drawn at the pointer.
#[derive(Clone)]
struct DragBot {
    id: String,
    name: String,
    looks: Vec<Looks>,
}

impl Render for DragBot {
    fn render(&mut self, _: &mut Window, _: &mut Context<Self>) -> impl IntoElement {
        ui::pop(div())
            .h(px(40.))
            .px(px(10.))
            .flex()
            .items_center()
            .gap(px(9.))
            .text_size(px(13.5))
            .text_color(TEXT)
            .child(still_faces(&self.looks, 24.))
            .child(self.name.clone())
    }
}

/// What the row or card of a bot, or of a group, says of it.
pub(super) struct Row {
    id: String,
    name: String,
    /// A group's are several, unless it has but one bot left.
    looks: Vec<Looks>,
    /// The bots of a group at work, by their place in `looks`.
    busy: Vec<bool>,
    act: Act,
    when: String,
    line: Line,
    unread: bool,
    /// How many messages wait for it while it is away.
    waits: usize,
    /// It or one of its threads is at work, whatever else its line says.
    works: bool,
}

impl Row {
    fn new(d: &Desktop, bot: &Bot, now: i64) -> Self {
        let chat = d.agents.get(&bot.agent_id);
        let threads = d.bot_threads(bot);
        let phases: Vec<Phase> = threads.iter().map(|t| t.phase).collect();
        let status = chat.and_then(Status::of);
        let own = chat.filter(|_| status == Some(Status::NeedsYou)).map(|a| a.id.as_str());
        let waiting = threads.iter().filter(|t| t.phase == Phase::Needs).map(|t| t.thread.agent_id.as_str());
        let asked = own.into_iter().chain(waiting).find_map(|id| d.agents.pending.iter().find(|p| p.agent_id == id));
        let ask = asked.map(asks);
        let last = d.agents.bots.chat(&bot.id).and_then(|c| c.last_said());
        let line = line(d.away(&bot.id), status, chat.map_or("", |a| &a.error), last, &phases, ask);
        let unread = status == Some(Status::Done) && !d.agents.bots.chat(&bot.id).is_some_and(Chat::worked_for_teammate);
        let latest = threads.iter().map(|t| t.moved_at()).chain(chat.map(|a| a.updated_at)).max().unwrap_or_default();
        let works = status == Some(Status::Working) || phases.contains(&Phase::Working);
        Self {
            id: bot.id.clone(),
            name: bot.name.clone(),
            looks: vec![Looks::of(bot)],
            busy: Vec::new(),
            act: act(&line, status == Some(Status::Failed) && bot.limited_until == 0, works, unread),
            when: ago(latest, now),
            unread,
            waits: d.waits_in(&bot.id).len(),
            works,
            line,
        }
    }

    fn of_group(d: &Desktop, g: &Group, now: i64) -> Self {
        let chat = d.agents.bots.chat(&g.id);
        let seats: Vec<(&str, &Summary, Option<Status>)> = d.group_seats(g).map(|(bot, a)| (bot, a, Status::of(a))).collect();
        let waiting: Vec<&str> = seats.iter().filter(|(.., s)| *s == Some(Status::NeedsYou)).map(|(_, a, _)| a.id.as_str()).collect();
        let ask = waiting.iter().find_map(|id| d.agents.pending.iter().find(|p| p.agent_id == *id)).map(asks);
        let named = |m: &Message| Message { text: format!("{}: {}", d.bot_named(&g.id, &m.author).unwrap_or_default(), m.text), ..m.clone() };
        let last = chat.and_then(Chat::last_in_group).map(|m| if m.author.is_empty() { m.clone() } else { named(m) });
        let status = (!waiting.is_empty()).then_some(Status::NeedsYou);
        // One of the waiting is the group's own, and the rest count as its threads do.
        let others = vec![Phase::Needs; waiting.len().saturating_sub(1)];
        let at_work = |bot: &str| d.agents.bots.group_work(&g.id).is_some_and(|w| w.bots.iter().any(|b| b.bot_id == bot && !b.waits));
        let limited = g.limited().map(|m| m.limited_until).min().filter(|_| !g.bots().any(at_work));
        let away = if d.group_online(g) { limited.map(Away::Limited) } else { Some(Away::Offline) };
        let line = line(away, status, "", last.as_ref(), &others, ask);
        let unread = seats.iter().any(|(bot, _, s)| *s == Some(Status::Done) && !chat.is_some_and(|c| c.worked_for_mate(bot)));
        let latest = last.as_ref().map_or(g.created_at, |m| m.at);
        Self {
            id: g.id.clone(),
            name: d.group_name(g),
            looks: d.group_faces(g),
            busy: g.bots().map(at_work).collect(),
            act: act(&line, false, false, unread),
            when: ago(latest, now),
            unread,
            waits: d.waits_in(&g.id).len(),
            works: g.bots().any(at_work),
            line,
        }
    }

    /// Whether it does nothing until someone brings it back.
    fn away(&self) -> bool {
        matches!(self.line, Line::Offline | Line::Paused)
    }

    fn stir(&self, pointed: bool) -> Stir {
        match pointed {
            true => Stir::Pointed,
            false if self.works && !self.away() => Stir::Works,
            false => Stir::None,
        }
    }
}

fn asks(p: &Permission) -> String {
    p.questions().first().map_or_else(|| p.ask(), |q| q.question.clone())
}

/// A bot's face, or a group's in one circle.
fn still_faces(looks: &[Looks], side: f32) -> Div {
    match looks {
        [one] => face(*one, side),
        all => cluster(all.len(), side, |i, side| face(all[i], side)),
    }
}

/// Notes in `at` that the pointer is `over` the row or card `key`, or no more; true if that is news.
fn point(at: &mut Option<SharedString>, key: &SharedString, over: bool) -> bool {
    // The row it went to may have said so before the one it left.
    if over == (at.as_ref() == Some(key)) {
        return false;
    }
    *at = over.then(|| key.clone());
    true
}

/// How a bot looks while its row says `line`.
fn act(line: &Line, failed: bool, works: bool, unread: bool) -> Act {
    match line {
        Line::Offline | Line::Paused => Act::Asleep,
        Line::Limited(_) if !works => Act::Asleep,
        Line::Asks(..) | Line::Need(_) => Act::Asking,
        _ if failed => Act::Sad,
        _ if works => Act::Busy,
        _ if unread => Act::Glad,
        _ => Act::Rest,
    }
}

/// The faces a folded folder shows of the bots in it, those that need the user first.
fn stacked<'a>(held: &[&'a Row]) -> Vec<&'a Row> {
    let mut rows = held.to_vec();
    rows.sort_by_key(|r| [Act::Asking, Act::Sad, Act::Busy, Act::Glad].iter().position(|a| *a == r.act).unwrap_or(usize::MAX));
    rows.truncate(STACKED);
    rows
}

fn says(row: &Row, host: impl Fn() -> String) -> String {
    let many = |one: &str, more: &str, n: usize| if n == 1 { i18n::t(one).to_string() } else { i18n::tf(more, &[&n.to_string()]) };
    match &row.line {
        Line::Offline | Line::Paused if row.waits > 0 => many("1 message waits", "{} messages wait", row.waits),
        Line::Offline => i18n::tf("{} is offline", &[&host()]),
        Line::Paused => i18n::t("Paused").into(),
        Line::Limited(until) => goes_on(*until),
        Line::Asks(text, _) | Line::Failed(text) => text.clone(),
        Line::Need(n) => many("1 thread needs you", "{} threads need you", *n),
        Line::Running(n) => many("1 thread working", "{} threads working", *n),
        Line::You(asked) => i18n::tf("You: {}", &[asked]),
        Line::Said(said) if said.is_empty() => i18n::t("No messages yet").into(),
        Line::Said(said) => said.clone(),
    }
}

/// The name and time over the line of what the bot is at. `more` is the group whose hover puts a button in the time's
/// place, and whether that button is there now.
fn two_lines(row: &Row, more: Option<(SharedString, bool)>, host: impl Fn() -> String) -> Div {
    let time = div().flex_none().text_size(px(11.5)).text_color(TEXT_4).child(row.when.clone());
    let weight = if row.unread { FontWeight::SEMIBOLD } else { FontWeight::MEDIUM };
    let name = div().flex_1().min_w_0().truncate().text_size(px(13.5)).font_weight(weight).text_color(TEXT).child(row.name.clone());
    let ink = match row.line {
        Line::Asks(..) | Line::Need(_) => TEXT,
        Line::Failed(_) => FAILED_TEXT,
        _ if row.unread => TEXT_BODY,
        _ => TEXT_3,
    };
    let waiting = match row.line {
        Line::Asks(_, n) if n > 1 => {
            Some(div().flex_none().text_size(px(11.5)).font_weight(FontWeight::SEMIBOLD).text_color(WAITING_TEXT).child(n.to_string()))
        }
        _ => None,
    };
    div()
        .flex_1()
        .min_w_0()
        .flex()
        .flex_col()
        .gap(px(2.))
        .child(
            div()
                .flex()
                .items_center()
                .gap(px(8.))
                .child(name.when(row.away(), |d| d.opacity(AWAY)))
                .child(time.when_some(more, |d, (group, shown)| d.when(shown, |d| d.invisible()).group_hover(group, |s| s.invisible()))),
        )
        .child(
            div()
                .flex()
                .items_center()
                .gap(px(8.))
                .text_size(px(12.5))
                .text_color(ink)
                .children((row.away() && row.waits > 0 || matches!(row.line, Line::Limited(_))).then(|| icon("clock", 13., TEXT_3)))
                .child(div().flex_1().min_w_0().truncate().child(says(row, host)))
                .children(waiting)
                .when(row.unread, |d| d.child(ui::dot(7., ACCENT_FILL))),
        )
}

impl Desktop {
    /// The bots in the sidebar's place.
    pub(crate) fn bots_column(&self, wide: f32, cx: &mut Context<Self>) -> Div {
        let sidebar = self.sidebar.read(cx);
        let title = aside_title(HAS_LIGHTS, self.has_rail(), self.layout, sidebar.lead.at(), sidebar.drawer.open);
        let rail = (!self.has_rail()).then(|| sidebar.rail.clone());
        let toggle = title.toggle.map(|toggle| {
            slot("aside-collapse", false, TOGGLE)
                .child(icon(toggle.icon(), 17., TEXT_2))
                .on_click(cx.listener(|this, _: &ClickEvent, window, cx| this.toggle_sidebar(&crate::actions::ToggleSidebar, window, cx)))
        });
        let top = drag_area(div())
            .h(px(HEADER))
            .flex_none()
            .ml(px(-8.))
            .pl(px(aside_head_pad(HAS_LIGHTS, self.has_rail(), self.store.appearance.zoom_factor())))
            .flex()
            .items_center()
            .gap(px(2.))
            .children(toggle)
            .child(div().flex_1().min_w_0().pl(px(6.)).truncate().text_size(px(14.)).font_weight(FontWeight::SEMIBOLD).child(i18n::t("Bots")))
            .children(self.bots_list_buttons(cx));
        let now = now_ms();
        let shown = self.group_shown().map(|g| &g.id).or_else(|| self.bot_shown().map(|b| &b.id)).filter(|_| !self.bots.all).cloned();
        let rows = self.bots_rows(now);
        let folders = self.store.bots.folders.clone();
        let listed: Vec<AnyElement> = folders
            .iter()
            .map(|f| {
                let held: Vec<&Row> = rows.iter().filter(|(at, _)| *at == Some(f.id)).map(|(_, r)| r).collect();
                self.folder_section(f, &held, shown.as_deref(), cx).into_any_element()
            })
            .collect();
        let loose: Vec<AnyElement> =
            rows.iter().filter(|(at, _)| at.is_none()).map(|(_, r)| self.bot_row(r, shown.as_deref() == Some(&r.id), cx).into_any_element()).collect();
        let list = div()
            .id("bots-list")
            .flex_1()
            .min_h_0()
            .overflow_y_scroll()
            .pt(px(6.))
            .pb(px(14.))
            .flex()
            .flex_col()
            .gap(px(12.))
            .when(!loose.is_empty(), |d| d.child(div().flex_none().flex().flex_col().gap(px(1.)).children(loose)))
            .children(listed)
            .when(rows.is_empty(), |d| d.child(div().absolute().top(px(8.)).left(px(10.)).text_size(px(12.5)).text_color(TEXT_3).child(i18n::t("No bots yet"))))
            .relative()
            .on_drop(cx.listener(|this, d: &DragBot, _, cx| {
                this.store.bots.put(&d.id, None);
                this.save_soon(cx);
                cx.notify();
            }));
        let col = Column::Projects;
        let seam = seam_grip(("resize-column", col as usize), Axis::Row, move |this: &mut Self, cx| this.reset_width(col, cx), cx)
            .right(px(-SEAM / 2.))
            .on_drag(col, |_, _, _, cx| {
                cx.stop_propagation();
                cx.new(|_| EmptyView)
            });
        ui::side(div())
            .bg(nav_fill())
            .relative()
            .w(px(wide))
            .flex_none()
            .h_full()
            .pl(px(8.))
            .pb(px(10.))
            .flex()
            .flex_col()
            .child(top)
            .child(list)
            .children(rail.as_ref().map(bottom_bar))
            .children(self.bot_context_menu(cx))
            // Deferred so the handle straddles the edge, as the sidebar's.
            .when(self.overlay.is_none(), |d| d.child(deferred(seam)))
            .on_drag_move(cx.listener(move |this, e: &DragMoveEvent<Column>, _, cx| {
                if *e.drag(cx) == col {
                    this.drag_edge(col, f32::from(e.event.position.x - e.bounds.left()), cx);
                }
            }))
    }

    /// Every bot and group in the order the list shows them, with the folder each is in.
    fn bots_rows(&self, now: i64) -> Vec<(Option<u32>, Row)> {
        let groups = self.agents.bots.groups().map(|g| Row::of_group(self, g, now));
        let rows = groups.chain(self.agents.bots.iter().map(|b| Row::new(self, b, now))).collect();
        self.store.bots.sorted(rows, |r: &Row| &r.id).into_iter().map(|r| (self.store.bots.folder_of(&r.id), r)).collect()
    }

    fn bots_list_buttons(&self, cx: &mut Context<Self>) -> Vec<AnyElement> {
        let tipped = |b: Stateful<Div>, tip: &'static str| b.tooltip(move |window, cx| Tooltip::new(i18n::t(tip)).build(window, cx));
        let new = ui::icon_button("bots-new", "plus");
        if self.agents.bots.iter().next().is_none() {
            return vec![tipped(new, "New bot").on_click(cx.listener(|this, _: &ClickEvent, window, cx| this.new_bot(window, cx))).into_any_element()];
        }
        let grid =
            ui::icon_button("bots-all", "layout-grid").when(self.bots.all, |d| d.bg(FILL_3)).on_click(cx.listener(|this, _: &ClickEvent, window, cx| {
                (this.bots.all, this.bots.hovered) = (!this.bots.all, None);
                this.focus_bot_body(window, cx);
            }));
        let adding = self.bots.menu == Some(Menu::Add);
        let new = tipped(new, "New").when(adding, |d| d.bg(FILL_3));
        vec![tipped(grid, "All bots").into_any_element(), self.hang_bot_menu(Menu::Add, new, 32., true, cx).into_any_element()]
    }

    fn folder_section(&self, f: &Folder, held: &[&Row], shown: Option<&str>, cx: &mut Context<Self>) -> Div {
        let id = f.id;
        let group = SharedString::from(format!("bots-folder-{id}"));
        let open = !f.folded;
        let menu = Menu::Folder(id);
        let open_here = self.bots.menu.as_ref() == Some(&menu);
        let more = more_button(("folder-more", id as usize), group.clone(), open_here);
        let faces = div().flex().flex_none().when(open_here, |d| d.invisible()).group_hover(group.clone(), |s| s.invisible()).children(
            stacked(held).into_iter().map(|r| {
                div().when(r.away(), |d| d.opacity(AWAY)).child(match r.looks.as_slice() {
                    [one] => posing(*one, r.act, STACKED_FACE),
                    all => still_faces(all, STACKED_FACE),
                })
            }),
        );
        let head = div()
            .id(("folder", id as usize))
            .h(px(28.))
            .px(px(8.))
            .flex()
            .items_center()
            .gap(px(5.))
            .rounded(px(8.))
            .cursor_pointer()
            .text_color(TEXT_3)
            .hover(|s| s.bg(FILL_1).text_color(TEXT))
            .child(icon(if open { "chevron-down" } else { "chevron-right" }, 12., TEXT_3))
            .child(icon("folder", 13., rgba(f.color)))
            .child(div().flex_1().min_w_0().truncate().text_size(px(12.)).font_weight(FontWeight::MEDIUM).child(f.name.clone()))
            .when(!open, |d| d.child(faces))
            .on_click(cx.listener(move |this, _: &ClickEvent, _, cx| {
                this.store.bots.toggle_folder(id);
                this.save_soon(cx);
                cx.notify();
            }))
            .on_mouse_down(MouseButton::Right, cx.listener(move |this, e: &MouseDownEvent, _, cx| this.bot_menu_at(Menu::Folder(id), e.position, cx)));
        let head =
            div().group(group).relative().child(head).child(div().absolute().top(px(2.)).right(px(4.)).child(self.hang_bot_menu(menu, more, 28., true, cx)));
        let rows: Vec<AnyElement> = if open { held.iter().map(|r| self.bot_row(r, shown == Some(&r.id), cx).into_any_element()).collect() } else { Vec::new() };
        let hint = div().pl(px(25.)).pr(px(8.)).pt(px(4.)).pb(px(8.)).text_size(px(12.)).text_color(TEXT_4).child(i18n::t("Drag bots here"));
        div()
            .flex_none()
            .flex()
            .flex_col()
            .gap(px(1.))
            .rounded(px(10.))
            .child(head)
            .when(open && held.is_empty(), |d| d.child(hint))
            .children(rows)
            .drag_over::<DragBot>(|s, _, _, _| s.bg(ACCENT_TINT))
            .on_drop(cx.listener(move |this, d: &DragBot, _, cx| {
                this.store.bots.put(&d.id, Some(id));
                this.save_soon(cx);
                cx.notify();
            }))
    }

    fn bot_row(&self, row: &Row, on: bool, cx: &mut Context<Self>) -> Div {
        let group = SharedString::from(format!("bot-row-{}", row.id));
        let hover = Self::stirs(group.clone(), cx);
        let menu = Menu::Bot(row.id.clone());
        let open_here = self.bots.menu.as_ref().is_some_and(|m| m.home() == menu);
        let more = more_button(SharedString::from(format!("bot-more-{}", row.id)), group.clone(), open_here);
        let (open, context, before) = (row.id.clone(), row.id.clone(), row.id.clone());
        let body = div()
            .id(SharedString::from(format!("bot-{}", row.id)))
            .h(px(50.))
            .pl(px(8.))
            .pr(px(10.))
            .flex()
            .items_center()
            .gap(px(11.))
            .rounded(px(10.))
            .cursor_pointer()
            .when(on, |d| d.bg(FILL_3))
            .when(!on, |d| d.hover(|s| s.bg(FILL_2)))
            .on_hover(hover)
            .child(self.row_face(row, &group, 32., cx))
            .child(two_lines(row, Some((group.clone(), open_here)), || self.bot_host_name(&row.id)))
            .on_click(cx.listener(move |this, _: &ClickEvent, window, cx| this.open_bot(&open, window, cx)))
            .on_mouse_down(MouseButton::Right, cx.listener(move |this, e: &MouseDownEvent, _, cx| this.bot_menu_at(Menu::Bot(context.clone()), e.position, cx)))
            .on_drag(DragBot { id: row.id.clone(), name: row.name.clone(), looks: row.looks.clone() }, |d, _, _, cx| cx.new(|_| d.clone()))
            .drag_over::<DragBot>(|s, _, _, _| s.bg(ACCENT_TINT))
            .on_drop(cx.listener(move |this, d: &DragBot, _, cx| {
                let listed: Vec<String> = this.bots_rows(now_ms()).into_iter().map(|(_, r)| r.id).collect();
                this.store.bots.put_before(&d.id, &before, &listed);
                this.save_soon(cx);
                cx.notify();
            }));
        div()
            .group(group)
            .relative()
            .flex_none()
            .child(body)
            .child(div().absolute().top(px(4.)).right(px(4.)).child(self.hang_bot_menu(menu, more, 28., true, cx)))
    }

    /// The mascot of the row or card `key`, which stirs while the pointer is on that.
    fn row_face(&self, row: &Row, key: &SharedString, side: f32, cx: &App) -> Div {
        let (pointed, still) = (self.bots.hovered.as_ref() == Some(key), cx.reduce_motion() || self.capturing);
        let face = match row.looks.as_slice() {
            [one] if row.busy.is_empty() => div().child(mascot(format!("face-{}", row.id), *one, row.act, side, still).stir(row.stir(pointed))),
            all => cluster(all.len(), side, |i, side| {
                let (act, stir) = if row.busy[i] { (Act::Busy, Stir::Works) } else { (Act::Rest, Stir::None) };
                mascot(format!("face-{}-{i}", row.id), all[i], act, side, still).stir(if pointed { Stir::Pointed } else { stir })
            }),
        };
        div().flex_none().when(row.away(), |d| d.opacity(AWAY)).child(face)
    }

    fn stirs(key: SharedString, cx: &mut Context<Self>) -> impl Fn(&bool, &mut Window, &mut App) + 'static {
        cx.listener(move |this, over: &bool, _, cx| {
            if point(&mut this.bots.hovered, &key, *over) {
                cx.notify();
            }
        })
    }

    /// The name of the computer `bot` runs on.
    pub(super) fn bot_host_name(&self, bot: &str) -> String {
        self.space_name(&crate::spaces::Space::on(hosts::session::untag(bot).0))
    }

    /// Every bot as a grid, a section for each folder.
    pub(super) fn bots_grid(&self, cx: &mut Context<Self>) -> Stateful<Div> {
        let now = now_ms();
        let rows = self.bots_rows(now);
        let folders = &self.store.bots.folders;
        let mut sections: Vec<(String, Vec<&Row>)> =
            folders.iter().map(|f| (f.name.clone(), rows.iter().filter(|(at, _)| *at == Some(f.id)).map(|(_, r)| r).collect())).collect();
        let loose = if folders.is_empty() { String::new() } else { i18n::t("Not in a folder").to_string() };
        sections.push((loose, rows.iter().filter(|(at, _)| at.is_none()).map(|(_, r)| r).collect()));
        let cards = |held: Vec<&Row>, cx: &mut Context<Self>| {
            let cards = held.into_iter().map(|r| self.bot_card(r, cx).into_any_element()).collect::<Vec<_>>();
            div().flex().flex_wrap().gap(px(8.)).children(cards)
        };
        let sections: Vec<Div> = sections
            .into_iter()
            .filter(|(_, held)| !held.is_empty())
            .map(|(name, held)| {
                let head = (!name.is_empty()).then(|| crate::automations::parts::heading(&name, held.len()));
                div().flex().flex_col().gap(px(8.)).children(head).child(cards(held, cx))
            })
            .collect();
        div()
            .id("bots-grid")
            .flex_1()
            .min_h_0()
            .overflow_y_scroll()
            .child(div().w_full().max_w(px(980.)).mx_auto().pt(px(18.)).px(px(24.)).pb(px(32.)).flex().flex_col().gap(px(20.)).children(sections))
    }

    fn bot_card(&self, row: &Row, cx: &mut Context<Self>) -> Stateful<Div> {
        let (open, context) = (row.id.clone(), row.id.clone());
        let key = SharedString::from(format!("bot-card-{}", row.id));
        div()
            .id(key.clone())
            .flex_grow(1.)
            .flex_basis(px(270.))
            .max_w(px(460.))
            .min_w_0()
            .px(px(14.))
            .py(px(13.))
            .flex()
            .items_center()
            .gap(px(13.))
            .rounded(px(12.))
            .bg(BOT_CARD)
            .border(px(0.5))
            .border_color(SEPARATOR_STRONG)
            .cursor_pointer()
            .hover(|s| s.bg(FILL_2))
            .on_hover(Self::stirs(key.clone(), cx))
            .child(self.row_face(row, &key, 44., cx))
            .child(two_lines(row, None, || self.bot_host_name(&row.id)))
            .on_click(cx.listener(move |this, _: &ClickEvent, window, cx| this.open_bot(&open, window, cx)))
            .on_mouse_down(MouseButton::Right, cx.listener(move |this, e: &MouseDownEvent, _, cx| this.bot_menu_at(Menu::Bot(context.clone()), e.position, cx)))
    }
}

#[cfg(test)]
mod tests {
    use super::super::face::Looks;
    use super::{Act, Line, Row, Stir, act, point, stacked};

    fn row(id: &str, act: Act) -> Row {
        Row {
            id: id.into(),
            name: String::new(),
            looks: vec![Looks::named("", "")],
            busy: Vec::new(),
            act,
            when: String::new(),
            line: Line::Said(String::new()),
            unread: false,
            waits: 0,
            works: false,
        }
    }

    #[test]
    fn a_folded_folder_shows_who_needs_the_user_first_and_no_more_than_fit() {
        let rows = [row("rest", Act::Rest), row("glad", Act::Glad), row("off", Act::Asleep), row("busy", Act::Busy), row("asks", Act::Asking)];
        let ids: Vec<&str> = stacked(&rows.iter().collect::<Vec<_>>()).iter().map(|r| r.id.as_str()).collect();
        assert_eq!(ids, ["asks", "busy", "glad", "rest"]);
    }

    #[test]
    fn a_bots_face_says_what_its_row_does_most_urgent_first() {
        assert_eq!(act(&Line::Paused, true, true, true), Act::Asleep);
        assert_eq!(act(&Line::Need(1), true, true, false), Act::Asking);
        assert_eq!([act(&Line::Limited(9), false, false, true), act(&Line::Limited(9), false, true, false)], [Act::Asleep, Act::Busy]);
        assert_eq!(act(&Line::Failed("No space left".into()), true, true, true), Act::Sad);
        assert_eq!(act(&Line::Asks("Which?".into(), 1), false, true, true), Act::Asking);
        assert_eq!(act(&Line::Said("On it".into()), false, true, true), Act::Busy);
        assert_eq!(act(&Line::Said("Done".into()), false, false, true), Act::Glad);
        assert_eq!(act(&Line::Said("Done".into()), false, false, false), Act::Rest);
    }

    #[test]
    fn a_bot_moves_under_the_pointer_and_while_it_works_unless_it_is_away() {
        let idle = row("a", Act::Rest);
        let works = Row { works: true, ..row("a", Act::Asking) };
        let paused = Row { line: Line::Paused, works: true, ..row("a", Act::Asleep) };
        assert_eq!([&idle, &works, &paused].map(|r| r.stir(false)), [Stir::None, Stir::Works, Stir::None]);
        assert_eq!([&idle, &works, &paused].map(|r| r.stir(true)), [Stir::Pointed; 3]);
    }

    #[test]
    fn the_row_the_pointer_left_does_not_undo_the_one_it_went_to() {
        let (a, b) = ("a".into(), "b".into());
        let mut at = None;
        assert!(point(&mut at, &a, true) && !point(&mut at, &a, true));
        assert!(point(&mut at, &b, true) && !point(&mut at, &a, false));
        assert_eq!(at.as_ref(), Some(&b));
        assert!(point(&mut at, &b, false));
        assert_eq!(at, None);
    }
}
