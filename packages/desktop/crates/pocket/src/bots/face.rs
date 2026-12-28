//! A bot's own mascot: a small character with holes for eyes, in the bot's shape and colour.

mod acting;
mod bloub;

pub(super) use acting::{Act, Actor, Stir};

use acting::{Frame, Spot};
use agents::bots::Bot;
use bloub::SHAPES;
use gpui_kit::*;
use std::cell::RefCell;
use std::rc::Rc;
use std::sync::LazyLock;
use std::time::{Duration, Instant};
use theme::{TEXT_3, WAITING_DOT, is_dark};

/// The colours, by the names pocketd keeps.
const COLORS: [(&str, u32); 11] = [
    ("ink", 0x0a0a0c),
    ("brown", 0x8b5e3c),
    ("red", 0xe8483f),
    ("orange", 0xf08a24),
    ("amber", 0xf0b429),
    ("green", 0x3ecf8e),
    ("teal", 0x2fbfa0),
    ("blue", 0x3b93f0),
    ("purple", 0x8b5cf6),
    ("pink", 0xe152b0),
    ("grey", 0xa3a3a3),
];
/// Each colour as the ink of a bot's name, on a light page and a dark one.
const NAMES: [(u32, u32); COLORS.len()] = [
    (0x1c1c1c, 0xf1efe9),
    (0x8b5e3c, 0xd3a983),
    (0xcd2834, 0xff8086),
    (0xc14c00, 0xff9a6c),
    (0x946200, 0xf0b429),
    (0x00854a, 0x55d49b),
    (0x0f7d6c, 0x4fd1bf),
    (0x0b6dd3, 0x6fb4ff),
    (0x7547d0, 0xb499ff),
    (0xb8308a, 0xf08ed0),
    (0x6b6b6b, 0xb5b5b5),
];
const INK: usize = 0;
/// Ink on a dark page.
const CREAM: u32 = 0xf1efe9;
/// What a bot that names no colour has.
const USUAL: usize = 8;
/// The first ones offered: a green cloud.
const FIRST: (usize, usize) = (6, 5);
/// Its radius, as a share of the square it is drawn in.
const RADIUS: f32 = 0.46;
/// How far from it the line around the one that is picked is, and how thick.
const RING_GAP: f32 = 4.;
const RING: f32 = 1.5;
const FPS: f32 = 30.;

/// Which mascot it is.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash)]
pub(super) struct Looks {
    shape: usize,
    color: usize,
}

impl Looks {
    /// The looks pocketd's names stand for; one it doesn't know is the usual one.
    pub(super) fn named(shape: &str, color: &str) -> Self {
        let shape = SHAPES.iter().position(|s| s.name == shape).unwrap_or(0);
        Self { shape, color: COLORS.iter().position(|c| c.0 == color).unwrap_or(USUAL) }
    }

    pub(super) fn of(bot: &Bot) -> Self {
        Self::named(&bot.shape, &bot.color)
    }

    /// What the `n`th bot is offered, so that bots made in a row differ.
    pub(super) fn nth(n: usize) -> Self {
        Self { shape: (FIRST.0 + n) % SHAPES.len(), color: (FIRST.1 + n) % COLORS.len() }
    }

    pub(super) fn shape(self) -> &'static str {
        SHAPES[self.shape].name
    }

    pub(super) fn color(self) -> &'static str {
        COLORS[self.color].0
    }

    /// Each shape in its colour.
    pub(super) fn shapes(self) -> impl Iterator<Item = Self> {
        (0..SHAPES.len()).map(move |shape| Self { shape, ..self })
    }

    /// It in each colour, with that colour.
    pub(super) fn colors(self) -> impl Iterator<Item = (Self, Rgba)> {
        (0..COLORS.len()).map(move |color| Self { color, ..self }).map(|looks| (looks, looks.paint()))
    }

    /// The ink its bot's name is written in.
    pub(super) fn ink(self) -> Rgba {
        let (light, dark) = NAMES[self.color];
        rgb(if is_dark() { dark } else { light })
    }

    fn paint(self) -> Rgba {
        rgb(if self.color == INK && is_dark() { CREAM } else { COLORS[self.color].1 })
    }
}

/// Seconds since the first mascot was drawn, which all of them live by, so one handed from one place to another goes on.
pub(super) fn clock() -> f64 {
    static START: LazyLock<Instant> = LazyLock::new(Instant::now);
    START.elapsed().as_secs_f64()
}

impl Actor {
    /// One that comes on doing `act`.
    pub(super) fn on(looks: Looks, act: Act) -> Self {
        Self::new(looks.shape, act, clock(), 0.)
    }

    pub(super) fn play(&mut self, looks: Looks, act: Act, now: f64) {
        self.turn(looks.shape, act, now);
    }

    /// It `now`, `side` px square.
    pub(super) fn drawn(&mut self, looks: Looks, now: f64, side: f32) -> Div {
        painted(looks, self.frame(now), side)
    }
}

/// The mascot at rest, `side` px square.
pub(super) fn face(looks: Looks, side: f32) -> Div {
    posing(looks, Act::Rest, side)
}

/// The mascot doing `act` without moving, `side` px square.
pub(super) fn posing(looks: Looks, act: Act, side: f32) -> Div {
    painted(looks, acting::still(looks.shape, act), side)
}

/// The line around the mascot `side` px square that lies in the middle of it, for the one that is picked.
pub(super) fn ring(looks: Looks, side: f32) -> Div {
    let line = acting::around(looks.shape, RING_GAP / (side * RADIUS));
    let draw = move |bounds: Bounds<Pixels>, (), window: &mut Window, _: &mut App| {
        let mut path = PathBuilder::stroke(px(RING));
        curve(&mut path, &line, bounds);
        if let Ok(path) = path.build() {
            window.paint_path(path, Hsla::from(TEXT_3));
        }
    };
    div().absolute().inset_0().child(canvas(|_, _, _| (), draw).size_full())
}

/// A mascot that moves on its own, `side` px square, going over to `act` from what it did under the same `id`.
#[derive(IntoElement)]
pub(super) struct Mascot {
    id: SharedString,
    looks: Looks,
    act: Act,
    side: f32,
    still: bool,
    stir: Stir,
    from: Option<Rc<RefCell<Actor>>>,
}

pub(super) fn mascot(id: impl Into<SharedString>, looks: Looks, act: Act, side: f32, still: bool) -> Mascot {
    Mascot { id: id.into(), looks, act, side, still, stir: Stir::None, from: None }
}

impl Mascot {
    /// Going on from what `actor` did elsewhere.
    pub(super) fn from(self, actor: Option<Rc<RefCell<Actor>>>) -> Self {
        Self { from: actor, ..self }
    }

    pub(super) fn stir(self, stir: Stir) -> Self {
        Self { stir, ..self }
    }
}

impl RenderOnce for Mascot {
    fn render(self, window: &mut Window, cx: &mut App) -> impl IntoElement {
        let Self { id, looks, act, side, still, stir, from } = self;
        let room = div().size(px(side)).flex_none();
        if still {
            return room.child(posing(looks, act, side));
        }
        let ahead = ahead(&id);
        let stage = window.use_keyed_state(id, cx, |_, _| {
            let actor = from.unwrap_or_else(|| Rc::new(RefCell::new(Actor::new(looks.shape, act, clock(), ahead))));
            Stage { actor, looks, side }
        });
        stage.update(cx, |s, _| {
            let mut actor = s.actor.borrow_mut();
            actor.play(looks, act, clock());
            actor.stir(stir, clock());
            drop(actor);
            (s.looks, s.side) = (looks, side);
        });
        room.child(stage)
    }
}

/// How many seconds into its life the mascot `id` begins, so that those side by side don't move as one.
fn ahead(id: &str) -> f64 {
    let n = id.bytes().fold(0_u32, |n, b| (n ^ u32::from(b)).wrapping_mul(0x0100_0193));
    f64::from(n.wrapping_mul(0x9e37_79b1) >> 16) / 100.
}

/// Where a mascot moves, so that only it is drawn again.
struct Stage {
    actor: Rc<RefCell<Actor>>,
    looks: Looks,
    side: f32,
}

impl Render for Stage {
    fn render(&mut self, _: &mut Window, _: &mut Context<Self>) -> impl IntoElement {
        let (actor, looks, side) = (self.actor.clone(), self.looks, self.side);
        let room = div().size(px(side));
        if actor.borrow().settled(clock()) {
            return room.child(actor.borrow_mut().drawn(looks, clock(), side)).into_any_element();
        }
        let life = Animation::new(Duration::from_secs(1)).repeat().with_max_fps(FPS);
        room.with_animation("life", life, move |d, _| d.child(actor.borrow_mut().drawn(looks, clock(), side))).into_any_element()
    }
}

fn painted(looks: Looks, frame: Frame, side: f32) -> Div {
    let color = looks.paint();
    let draw = move |bounds: Bounds<Pixels>, (), window: &mut Window, _: &mut App| {
        let mut body = PathBuilder::fill();
        curve(&mut body, &frame.body, bounds);
        for eye in &frame.eyes {
            let points: Vec<_> = eye.iter().map(|p| spot(*p, bounds)).collect();
            body.add_polygon(&points, true);
        }
        if let Ok(body) = body.build() {
            window.paint_path(body, color);
        }
        let mut dot = |at: Spot, r: f32, color: Hsla| {
            let r = bounds.size.width * RADIUS * r;
            let at = spot(at, bounds);
            window.paint_quad(fill(Bounds::new(point(at.x - r, at.y - r), size(r * 2., r * 2.)), color).corner_radii(r));
        };
        for (at, r, clear) in &frame.dots {
            dot(*at, *r, Hsla::from(color).opacity(*clear));
        }
        if let Some((at, r)) = frame.badge {
            dot(at, r, WAITING_DOT.into());
        }
    };
    div().flex_none().size(px(side)).child(canvas(|_, _, _| (), draw).size_full())
}

fn spot((x, y): Spot, bounds: Bounds<Pixels>) -> Point<Pixels> {
    let (middle, r) = (bounds.center(), bounds.size.width * RADIUS);
    point(middle.x + r * x, middle.y + r * y)
}

/// A closed curve through `points`.
fn curve(path: &mut PathBuilder, points: &[Spot], bounds: Bounds<Pixels>) {
    let n = points.len();
    let by = |a: Spot, b: Spot, from: Spot, k: f32| spot((from.0 + (b.0 - a.0) * k, from.1 + (b.1 - a.1) * k), bounds);
    path.move_to(spot(points[0], bounds));
    for i in 0..n {
        let [before, from, to, after] = [n - 1, 0, 1, 2].map(|k| points[(i + k) % n]);
        path.cubic_bezier_to(spot(to, bounds), by(before, to, from, 1. / 6.), by(from, after, to, -1. / 6.));
    }
    path.close();
}

#[cfg(test)]
mod tests {
    use super::{Looks, ahead};

    #[test]
    fn looks_go_by_name_and_one_nobody_knows_is_the_usual() {
        assert!((0..12).map(Looks::nth).all(|l| Looks::named(l.shape(), l.color()) == l));
        let usual = Looks::named("", "");
        assert_eq!((usual.shape(), usual.color()), ("circle", "purple"));
        assert_eq!(Looks::named("wings", "#123456"), usual);
    }

    #[test]
    fn bots_made_in_a_row_look_different() {
        let made: Vec<Looks> = (0..8).map(Looks::nth).collect();
        assert_eq!((made[0].shape(), made[0].color()), ("cloud", "green"));
        assert!(made.iter().enumerate().all(|(i, a)| made[i + 1..].iter().all(|b| a.shape() != b.shape() && a.color() != b.color())));
    }

    #[test]
    fn mascots_side_by_side_begin_seconds_apart() {
        let all: Vec<f64> = (0..12).map(|i| ahead(&format!("face-b{i}"))).collect();
        assert!(all.windows(2).all(|w| (w[0] - w[1]).abs() > 3.), "{all:?}");
    }
}
