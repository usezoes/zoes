//! A new bot's way from the sheet that made it to its chat: the sheet fades off the chat, which is there already, and
//! the mascot leaps from the one to its place in the other.

use super::create::{Draft, PREVIEW, Sheet};
use super::dialog::pick_box;
use super::face::{self, Act, Actor};
use super::menu::Field;
use agents::bots::Template;
use gpui_kit::prelude::FluentBuilder as _;
use gpui_kit::*;
use std::cell::{Cell, RefCell};
use std::f32::consts::{PI, TAU};
use std::rc::Rc;
use std::time::{Duration, Instant};
use theme::*;
use ui::ease::cubic_bezier;

/// The mascot's size in a chat nothing was said in.
pub(super) const LANDED: f32 = 84.;
const LAND: Duration = Duration::from_millis(780);
const FADE: Duration = Duration::from_millis(280);
const SHEET_OUT: f32 = 150.;
/// How high it leaps on its way, in px, and for how long.
const LEAP: f32 = 22.;
const LEAP_FOR: f32 = 440.;
/// When it smiles.
const SMILES: std::ops::Range<f32> = 40. ..560.;
const SETTLE: f32 = 320.;
const SETTLE_RISE: f32 = 10.;

pub(super) type Place = Rc<Cell<Option<Bounds<Pixels>>>>;

pub(super) struct Arrival {
    pub(super) bot: String,
    pub(super) since: Instant,
    /// Only fades, for a user who asked for less motion.
    pub(super) still: bool,
    draft: Draft,
    pub(super) mascot: Rc<RefCell<Actor>>,
    templates: Vec<Template>,
    computer: Option<(&'static str, String)>,
    from: Bounds<Pixels>,
}

/// It `ms` in.
#[derive(Debug, PartialEq)]
struct Frame {
    scrim: f32,
    sheet: f32,
    /// How far the mascot is on its way across, and down with its size; a little past 1 before it rests.
    across: f32,
    down: f32,
    up: f32,
}

/// How far a spring let go `t` seconds ago has come, by its damping ratio and the seconds it takes to arrive.
fn sprung(t: f32, damping: f32, response: f32) -> f32 {
    let omega = TAU / response;
    let swing = omega * (1. - damping * damping).sqrt();
    1. - (-damping * omega * t).exp() * ((swing * t).cos() + damping * omega / swing * (swing * t).sin())
}

fn frame(ms: f32, still: bool) -> Frame {
    let out = |over: f32| 1. - cubic_bezier(0.25, 0.1, 0.25, 1.)((ms / over).clamp(0., 1.));
    let (scrim, sheet) = (out(FADE.as_secs_f32() * 1000.), out(SHEET_OUT));
    if still {
        return Frame { scrim, sheet: scrim, across: 1., down: 1., up: 0. };
    }
    let t = ms / 1000.;
    let up = LEAP * (PI * (ms / LEAP_FOR).min(1.)).sin();
    Frame { scrim, sheet, across: sprung(t, 0.88, 0.5), down: sprung(t, 0.8, 0.56), up }
}

impl Arrival {
    /// `None` when the sheet's mascot was never drawn.
    pub(super) fn new(
        bot: &str,
        draft: &Draft,
        templates: Vec<Template>,
        computer: Option<(&'static str, String)>,
        from: Option<Bounds<Pixels>>,
    ) -> Option<Self> {
        let mascot = Rc::new(RefCell::new(Actor::on(draft.looks, Act::Awake)));
        Some(Self { bot: bot.into(), since: Instant::now(), still: false, draft: draft.clone(), mascot, templates, computer, from: from? })
    }

    pub(super) fn takes(&self) -> Duration {
        if self.still { FADE } else { LAND }
    }

    /// Whether the mascot is still on its way, so its place in the chat is empty.
    pub(super) fn flies(&self, bot: &str) -> bool {
        self.bot == bot && !self.still
    }

    /// Drawn over the window without taking its clicks, the mascot on its way to `to`.
    pub(super) fn view(&self, to: Place) -> Div {
        let (since, still, from, takes) = (self.since, self.still, self.from, self.takes());
        let (draft, templates, computer, mascot) = (self.draft.clone(), self.templates.clone(), self.computer.clone(), self.mascot.clone());
        let id = SharedString::from(format!("arrival-{}", self.bot));
        let content = move || {
            let (draft, templates, computer, mascot, to) = (draft.clone(), templates.clone(), computer.clone(), mascot.clone(), to.clone());
            let play = move |d: Div, _: f32| {
                let ms = since.elapsed().as_secs_f32() * 1000.;
                let f = frame(ms, still);
                let sheet = Sheet {
                    draft: &draft,
                    face: div().size(px(PREVIEW)).when(still, |d| d.child(face::face(draft.looks, PREVIEW))).into_any_element(),
                    name: div().truncate().text_size(px(14.5)).child(draft.name.clone()).into_any_element(),
                    soul: draft.start.has_soul().then(|| typed_soul(&draft.soul)),
                    templates: &templates,
                    computer: computer.clone().map(|(glyph, name)| pick_box(Field::Computer, icon(glyph, 14., TEXT_2), name).into_any_element()),
                    ready: true,
                    to: None,
                };
                d.child(div().absolute().inset_0().bg(SCRIM).opacity(f.scrim)).when(f.sheet > 0., |d| d.child(sheet.view().opacity(f.sheet))).when(
                    !still,
                    |d| {
                        d.child(flying(&f, from, to.get().unwrap_or(from), |side| {
                            let (mut mascot, now) = (mascot.borrow_mut(), face::clock());
                            mascot.play(draft.looks, act(ms), now);
                            mascot.drawn(draft.looks, now, side)
                        }))
                    },
                )
            };
            div().size_full().relative().with_animation("arrival", Animation::new(takes), play).into_any_element()
        };
        div().absolute().inset_0().child(ui::own_view(id, content))
    }

    /// `content` of the chat coming in `after` ms under the mascot.
    pub(super) fn settle(&self, part: &'static str, after: f32, content: impl Fn() -> AnyElement + 'static) -> AnyElement {
        let (since, content) = (self.since, Rc::new(content));
        let id = SharedString::from(format!("arrival-{}-{part}", self.bot));
        let view = move || {
            let content = content.clone();
            let play = move |d: Div, _: f32| {
                let ms = since.elapsed().as_secs_f32() * 1000. - after;
                let at = cubic_bezier(0.23, 1., 0.32, 1.)((ms / SETTLE).clamp(0., 1.));
                d.opacity(at).top(px(SETTLE_RISE * (1. - at))).child(content())
            };
            div().relative().with_animation("settle", Animation::new(LAND), play).into_any_element()
        };
        ui::own_view(id, view).into_any_element()
    }
}

/// `soul` as the sheet's field shows the start of it.
fn typed_soul(soul: &str) -> AnyElement {
    div().max_h(px(170.)).overflow_hidden().p(px(8.)).text_size(px(13.5)).line_height(px(20.)).child(soul.to_string()).into_any_element()
}

/// What it does `ms` in: it smiles, and then thinks of what to say.
fn act(ms: f32) -> Act {
    match ms {
        ms if ms < SMILES.start => Act::Awake,
        ms if ms < SMILES.end => Act::Glad,
        _ => Act::Thinking,
    }
}

fn flying(f: &Frame, from: Bounds<Pixels>, to: Bounds<Pixels>, mascot: impl Fn(f32) -> Div) -> Anchored {
    let on = |a: Pixels, b: Pixels, t: f32| a + (b - a) * t;
    let side = f32::from(on(from.size.width, to.size.width, f.down));
    let (a, b) = (from.center(), to.center());
    let at = point(on(a.x, b.x, f.across) - px(side / 2.), on(a.y, b.y, f.down) - px(side / 2. + f.up));
    anchored().position(at).child(mascot(side))
}

#[cfg(test)]
mod tests {
    use super::{LAND, frame};

    #[test]
    fn it_leaves_from_the_sheet_as_it_was() {
        let f = frame(0., false);
        assert_eq!((f.scrim, f.sheet, f.across, f.down, f.up), (1., 1., 0., 0., 0.));
    }

    #[test]
    fn the_sheet_is_gone_before_the_mascot_lands_and_it_leaps_on_the_way() {
        let f = frame(200., false);
        assert!(f.sheet == 0. && f.scrim > 0. && f.across < 1. && f.up > 15., "{f:?}");
    }

    #[test]
    fn it_rests_in_its_place_as_the_chat_draws_it_when_it_is_done() {
        let f = frame(LAND.as_secs_f32() * 1000., false);
        assert!((f.across - 1.).abs() < 0.003 && (f.down - 1.).abs() < 0.003 && f.up.abs() < 0.01, "{f:?}");
        assert_eq!((f.scrim, f.sheet), (0., 0.));
    }

    #[test]
    fn with_less_motion_it_only_fades() {
        let f = frame(100., true);
        assert!(f.sheet > 0. && f.sheet < 1.);
        assert_eq!((f.across, f.down, f.up), (1., 1., 0.));
    }
}
