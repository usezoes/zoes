//! How a bot's mascot moves: what it does, and its outline at any moment of that. Lengths are in its own radius, from
//! its middle, y down. The way it turns, blinks and drifts is bloub's (see `bloub.rs`).

use super::bloub::{ANGLES, ATTENTIVE, CURIOUS, EXCITED, EXPRESSIONS, Eye, FACES, Face, HAPPY, NEUTRAL, NOTIFY, PROUD, SAD, SHAPES, SLEEPY, WIDE, WINK};
use std::f64::consts::TAU;
use std::sync::LazyLock;

pub(super) type Spot = (f32, f32);

/// How long an expression takes to become another.
const MORPH: f64 = 0.45;
/// How long the face for one step of its work stays before that for the next.
const HOLD: f64 = 1.4;
/// How far a mascot at work grows and shrinks, and how long a breath takes.
const BREATH: f32 = 0.03;
const BREATHES: f64 = 2.6;
/// How high one hops when the pointer comes to it, and how long that takes.
const HOP: f32 = 0.18;
const HOPS: f64 = 0.36;
/// The badge of one that waits: where it sits on the edge, its radius, how far it pops past that and the gap cut around it.
const BADGE_AT: f32 = -42.;
const BADGE: f32 = 0.15;
const BADGE_POP: f32 = 0.14;
const BADGE_GAP: f32 = 0.054;
/// The dots over one that thinks.
const DOTS: [Spot; 3] = [(0.2, -0.86), (0.6, -0.86), (1., -0.86)];
const DOT: f32 = 0.13;
/// How it moves aside for them.
const ASIDE: Spot = (-0.12, 0.2);
const ASIDE_SIZE: f32 = 0.8;

#[derive(Clone, Copy, Debug, Default, PartialEq, Eq, Hash)]
pub(in crate::bots) enum Act {
    /// Holding still.
    #[default]
    Rest,
    /// At rest, looking about.
    Awake,
    Asleep,
    Glad,
    Sad,
    /// It waits for its user.
    Asking,
    /// At work somewhere else, going from one face to another.
    Busy,
    Thinking,
    Working,
    Searching,
    Browsing,
    Running,
    Editing,
    Delegating,
}

/// What keeps one moving whatever its act.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub(in crate::bots) enum Stir {
    #[default]
    None,
    /// It works on something besides what its act says.
    Works,
    /// The pointer is over it.
    Pointed,
}

impl Act {
    fn face(self) -> usize {
        match self {
            Act::Rest | Act::Awake | Act::Thinking => NEUTRAL,
            Act::Asleep => SLEEPY,
            Act::Glad => HAPPY,
            Act::Sad => SAD,
            Act::Asking => NOTIFY,
            Act::Busy | Act::Working => ATTENTIVE,
            Act::Searching => CURIOUS,
            Act::Browsing => WIDE,
            Act::Running => EXCITED,
            Act::Editing => PROUD,
            Act::Delegating => WINK,
        }
    }

    /// Whether it never comes to rest in it.
    pub(super) fn moves(self) -> bool {
        !matches!(self, Act::Rest | Act::Asleep | Act::Glad | Act::Sad | Act::Asking)
    }

    /// Whether it is one step of its work.
    fn step(self) -> bool {
        self.moves() && !matches!(self, Act::Awake | Act::Busy)
    }

    fn morph(self) -> f64 {
        match self.face() {
            WINK => 0.3,
            WIDE => 0.55,
            NOTIFY => 0.5,
            _ => MORPH,
        }
    }

    /// Whether a blink hides the change to it.
    fn blinks(self) -> bool {
        self == Act::Thinking || self.face() >= EXPRESSIONS
    }
}

#[derive(Clone, Debug, PartialEq)]
struct Pose {
    radii: [f32; ANGLES],
    face: Face,
    fit: Spot,
    /// How far it has moved aside for the dots of a thought.
    aside: f32,
    /// The badge's radius.
    badge: f32,
    breath: f32,
    /// How much it looks about.
    life: f32,
    /// How far off the ground it is.
    lift: f32,
}

fn mix(a: f32, b: f32, t: f32) -> f32 {
    a + (b - a) * t
}

fn mix_spot(a: Spot, b: Spot, t: f32) -> Spot {
    (mix(a.0, b.0, t), mix(a.1, b.1, t))
}

fn mix_face(a: &Face, b: &Face, t: f32) -> Face {
    let eye = |i: usize| {
        let (a, b) = (a.eyes[i], b.eyes[i]);
        Eye { wide: mix(a.wide, b.wide, t), high: mix(a.high, b.high, t), tilt: mix(a.tilt, b.tilt, t), open: mix(a.open, b.open, t) }
    };
    Face { yaw: mix(a.yaw, b.yaw, t), pitch: mix(a.pitch, b.pitch, t), roll: mix(a.roll, b.roll, t), split: mix(a.split, b.split, t), eyes: [eye(0), eye(1)] }
}

fn out(t: f64) -> f32 {
    (1. - (1. - t.clamp(0., 1.)).powi(5)) as f32
}

impl Pose {
    /// `act` once it has settled, `t` seconds in and `stirred` seconds into `stir`, by a mascot `clock` seconds into its life.
    fn of(shape: usize, act: Act, t: f64, stir: Stir, stirred: f64, clock: f64) -> Self {
        let shape = &SHAPES[shape];
        let looks = if act == Act::Rest && stir == Stir::Pointed { ATTENTIVE } else { act.face() };
        let (face, fit) = match act {
            Act::Busy => {
                let (was, now, k) = roaming(clock);
                (mix_face(&FACES[was], &FACES[now], k), mix_spot(shape.fits[was], shape.fits[now], k))
            }
            _ => (FACES[looks], shape.fits[looks]),
        };
        let pop = (t / 0.45).clamp(0., 1.) as f32;
        let badge = BADGE * (1. + BADGE_POP * (pop * std::f32::consts::PI).sin() * (1. - pop * 0.35));
        Self {
            radii: shape.radii,
            face,
            fit,
            aside: f32::from(act == Act::Thinking),
            badge: if act == Act::Asking { badge } else { 0. },
            breath: if act == Act::Busy || act.step() || stir != Stir::None { BREATH } else { 0. },
            life: f32::from(act.moves() || stir != Stir::None),
            lift: if stir == Stir::Pointed { HOP * ((stirred / HOPS).clamp(0., 1.) * std::f64::consts::PI).sin() as f32 } else { 0. },
        }
    }

    fn mixed(&self, to: &Pose, t: f32) -> Pose {
        Pose {
            radii: std::array::from_fn(|i| mix(self.radii[i], to.radii[i], t)),
            face: mix_face(&self.face, &to.face, t),
            fit: mix_spot(self.fit, to.fit, t),
            aside: mix(self.aside, to.aside, t),
            badge: mix(self.badge, to.badge, t),
            breath: mix(self.breath, to.breath, t),
            life: mix(self.life, to.life, t),
            lift: mix(self.lift, to.lift, t),
        }
    }
}

/// A mascot as it is to be drawn.
#[derive(Debug)]
pub(super) struct Frame {
    /// Its edge, to be drawn as a curve through these.
    pub(super) body: Vec<Spot>,
    /// Holes in it.
    pub(super) eyes: Vec<Vec<Spot>>,
    /// Each with its radius and how clear it is.
    pub(super) dots: Vec<(Spot, f32, f32)>,
    pub(super) badge: Option<(Spot, f32)>,
}

/// One mascot over time: whatever it is told to do, it goes on from how it is.
#[derive(Clone, Debug)]
pub(in crate::bots) struct Actor {
    shape: usize,
    act: Act,
    since: f64,
    stir: Stir,
    stirred: f64,
    was: Pose,
    /// What it does once the step before was seen for long enough.
    next: Option<Act>,
    /// How far into its life it began, so that mascots side by side don't move as one.
    ahead: f64,
}

impl Actor {
    /// One that has been at `act` for long.
    pub(super) fn new(shape: usize, act: Act, now: f64, ahead: f64) -> Self {
        let since = now - 60.;
        Self { shape, act, since, stir: Stir::None, stirred: since, was: Pose::of(shape, act, 60., Stir::None, 60., now + ahead), next: None, ahead }
    }

    pub(super) fn turn(&mut self, shape: usize, act: Act, now: f64) {
        self.catch_up(now);
        self.next = None;
        if (shape, act) == (self.shape, self.act) {
            return;
        }
        if shape == self.shape && self.act.step() && act.step() && now - self.since < HOLD {
            self.next = Some(act);
        } else {
            self.begin(shape, act, now);
        }
    }

    pub(super) fn stir(&mut self, stir: Stir, now: f64) {
        if stir != self.stir {
            self.catch_up(now);
            self.was = self.pose(now);
            (self.stir, self.stirred) = (stir, now);
        }
    }

    fn begin(&mut self, shape: usize, act: Act, now: f64) {
        self.was = self.pose(now);
        (self.shape, self.act, self.since) = (shape, act, now);
    }

    fn catch_up(&mut self, now: f64) {
        if now >= self.since + HOLD
            && let Some(next) = self.next.take()
        {
            self.begin(self.shape, next, self.since + HOLD);
        }
    }

    /// When it last began something else.
    fn turned(&self) -> f64 {
        self.since.max(self.stirred)
    }

    /// Whether it will look the same from `now` on.
    pub(super) fn settled(&self, now: f64) -> bool {
        !self.act.moves() && self.stir == Stir::None && now - self.turned() > 0.6
    }

    fn pose(&self, now: f64) -> Pose {
        let to = Pose::of(self.shape, self.act, now - self.since, self.stir, now - self.stirred, now + self.ahead);
        self.was.mixed(&to, out((now - self.turned()) / self.act.morph()))
    }

    pub(super) fn frame(&mut self, now: f64) -> Frame {
        self.catch_up(now);
        let t = now - self.since;
        let lid = if self.act.blinks() && t < 0.2 { (t * 10. - 1.).abs() as f32 } else { 1. };
        drawn(&self.pose(now), now + self.ahead, lid)
    }
}

/// `act` as a still picture.
pub(super) fn still(shape: usize, act: Act) -> Frame {
    let pose = Pose { life: 0., breath: 0., ..Pose::of(shape, act, 60., Stir::None, 60., 0.) };
    drawn(&pose, 0., 1.)
}

/// The edge of `shape` at rest, `gap` further out.
pub(super) fn around(shape: usize, gap: f32) -> Vec<Spot> {
    (0..ANGLES).map(|i| at(i as f32 / ANGLES as f32 * std::f32::consts::TAU, SHAPES[shape].radii[i] + gap)).collect()
}

fn at(angle: f32, far: f32) -> Spot {
    (angle.cos() * far, angle.sin() * far)
}

/// How far the edge is at `angle`.
fn edge(radii: &[f32; ANGLES], angle: f32) -> f32 {
    let t = (angle / std::f32::consts::TAU).rem_euclid(1.) * ANGLES as f32;
    let i = t as usize % ANGLES;
    mix(radii[i], radii[(i + 1) % ANGLES], t.fract())
}

fn drawn(pose: &Pose, clock: f64, lid: f32) -> Frame {
    let life = pose.life;
    let drift = (noise(clock, 7.9, 1.9) * 0.006 * life, noise(clock, 5.3, 0.3) * 0.007 * life);
    let taller = 1. + (clock / 3.4 * TAU).sin() as f32 * 0.005 * life;
    let size = (1. + pose.breath * (clock / BREATHES * TAU).sin() as f32) * mix(1., ASIDE_SIZE, pose.aside);
    let middle = (drift.0 + ASIDE.0 * pose.aside, drift.1 + ASIDE.1 * pose.aside - pose.lift);
    let place = |(x, y): Spot| (x * size + middle.0, y * size + middle.1);

    let towards = BADGE_AT.to_radians();
    let badge = (pose.badge > 0.01).then(|| (at(towards, edge(&pose.radii, towards)), pose.badge));
    // Its edge, but where the badge has bitten into it.
    let rim = |angle: f32| {
        let whole = edge(&pose.radii, angle);
        let Some(((x, y), r)) = badge else { return whole };
        let (r, dx, dy) = (r + BADGE_GAP * (pose.badge / BADGE).min(1.), angle.cos(), angle.sin());
        let along = dx * x + dy * y;
        let inside = along * along - (x * x + y * y - r * r);
        if inside > 0. && along > 0. { whole.min(along - inside.sqrt()) } else { whole }
    };
    let around = if badge.is_some() { ANGLES * 6 } else { ANGLES };
    let body = (0..around).map(|i| i as f32 / around as f32 * std::f32::consts::TAU).map(|a| {
        let (x, y) = at(a, rim(a));
        place((x, y * taller))
    });

    let lid = lid.min(mix(1., blink(clock), life));
    let head = Face {
        yaw: pose.face.yaw + (noise(clock, 11.3, 0.4) * 5.5 + noise(clock, 3.7, 2.1) * 1.6) * life,
        pitch: pose.face.pitch + (noise(clock, 9.1, 1.3) * 4.2 + noise(clock, 4.3, 0.7) * 1.3) * life,
        roll: pose.face.roll + noise(clock, 13.7, 3.2) * 2.2 * life,
        ..pose.face
    };
    let mut eyes = [0, 1].map(|i| {
        let seat = seat(&head, i, lid);
        let fit = edge(&pose.radii, seat.y.atan2(seat.x));
        let (x, y) = (seat.x * fit + pose.fit.0, seat.y * fit + pose.fit.1);
        let within = |(u, v): Spot| {
            let (x, y) = (x + seat.across.0 * u + seat.down.0 * v, y + seat.across.1 * u + seat.down.1 * v);
            let (angle, far) = (y.atan2(x), x.hypot(y));
            // A hole cut past the edge would be filled instead.
            place(at(angle, far.min(rim(angle))))
        };
        pill(head.eyes[i].wide, head.eyes[i].high).map(within).collect::<Vec<_>>()
    });
    // Where two holes met would be filled, as on the narrow drop.
    for _ in 0..30 {
        if !met(&eyes[0], &eyes[1]) && !met(&eyes[1], &eyes[0]) {
            break;
        }
        eyes.iter_mut().for_each(|eye| *eye = sized(eye, 0.97));
    }

    let dots = DOTS.iter().enumerate().filter(|_| pose.aside > 0.02).map(|(i, spot)| {
        let beat = beat(clock, i);
        ((spot.0 + drift.0, spot.1 + drift.1), DOT * (1. + 0.25 * beat) * pose.aside, (0.55 + 0.45 * beat) * pose.aside)
    });
    Frame { body: body.collect(), eyes: eyes.into(), dots: dots.collect(), badge: badge.map(|(spot, r)| (place(spot), r * size)) }
}

fn middle(of: &[Spot]) -> Spot {
    let n = of.len() as f32;
    (of.iter().map(|p| p.0).sum::<f32>() / n, of.iter().map(|p| p.1).sum::<f32>() / n)
}

/// `outline`, `by` times as large around its middle.
fn sized(outline: &[Spot], by: f32) -> Vec<Spot> {
    let middle = middle(outline);
    outline.iter().map(|p| mix_spot(middle, *p, by)).collect()
}

/// Whether the eye `a` reaches into `b` or the rim it needs.
fn met(a: &[Spot], b: &[Spot]) -> bool {
    let b = sized(b, 1.12);
    let side = |p: Spot, i: usize| {
        let (from, to) = (b[i], b[(i + 1) % b.len()]);
        (to.0 - from.0) * (p.1 - from.1) - (to.1 - from.1) * (p.0 - from.0)
    };
    a.iter().any(|p| (0..b.len()).all(|i| side(*p, i) > 0.))
}

/// Where an eye is on the ball its head is, and the way it lies there.
#[derive(Debug)]
struct Seat {
    x: f32,
    y: f32,
    across: Spot,
    down: Spot,
}

fn seat(head: &Face, i: usize, lid: f32) -> Seat {
    type Way = [f32; 3];
    let spin = |u: Way, v: Way, degrees: f32| -> (Way, Way) {
        let (s, c) = degrees.to_radians().sin_cos();
        (std::array::from_fn(|k| u[k] * c + v[k] * s), std::array::from_fn(|k| v[k] * c - u[k] * s))
    };
    let (ahead, right) = spin([0., 0., 1.], [1., 0., 0.], head.yaw);
    let (down, ahead) = spin([0., 1., 0.], ahead, head.pitch);
    let (right, down) = spin(right, down, head.roll);
    let (ahead, right) = spin(ahead, right, if i == 0 { -head.split } else { head.split });
    let eye = head.eyes[i];
    let (s, c) = eye.tilt.to_radians().sin_cos();
    let shut = 0.06 + 0.94 * lid.min(eye.open).clamp(0., 1.);
    Seat {
        x: ahead[0],
        y: ahead[1],
        across: (right[0] * c + down[0] * s, (right[1] * c + down[1] * s) * shut),
        down: (down[0] * c - right[0] * s, (down[1] * c - right[1] * s) * shut),
    }
}

/// The outline of an upright or lying pill around 0.
fn pill(wide: f32, high: f32) -> impl Iterator<Item = Spot> {
    const HALF: usize = 12;
    let (w, h) = (wide / 2., high / 2.);
    let r = w.min(h);
    (0..4 * HALF).map(move |i| {
        let (x, y) = at((i as f32 + 0.5) / (4 * HALF) as f32 * std::f32::consts::TAU, r);
        (x + (w - r).copysign(x), y + (h - r).copysign(y))
    })
}

/// How far up its beat the dot `i` of a thought is.
fn beat(clock: f64, i: usize) -> f32 {
    let p = ((clock - i as f64 * 0.5) / 1.5).rem_euclid(1.);
    if p < 0.5 { (0.5 - 0.5 * (p * 2. * TAU).cos()) as f32 } else { 0. }
}

/// A slow wander between -1 and 1 that comes back every `period` seconds.
fn noise(t: f64, period: f64, seed: f64) -> f32 {
    let p = t / period * TAU;
    (0.55 * (p + seed).sin() + 0.3 * (2. * p + seed * 1.7 + 1.1).sin() + 0.15 * (3. * p + seed * 2.3 + 2.4).sin()) as f32
}

/// The same numbers between 0 and 1 for the same seed.
fn dice(mut seed: u32) -> impl FnMut() -> f64 {
    move || {
        seed = seed.wrapping_add(0x6d2b_79f5);
        let mut t = (seed ^ (seed >> 15)).wrapping_mul(1 | seed);
        t = t.wrapping_add((t ^ (t >> 7)).wrapping_mul(61 | t)) ^ t;
        f64::from(t ^ (t >> 14)) / 4_294_967_296.
    }
}

/// The blinks of a quarter of an hour, which then begin again.
const BLINKS_FOR: f64 = 900.;

/// How open its eyes are.
fn blink(clock: f64) -> f32 {
    static BLINKS: LazyLock<Vec<f64>> = LazyLock::new(|| {
        let (mut roll, mut t, mut all) = (dice(0x5eed), 1.4, Vec::new());
        while t < BLINKS_FOR {
            all.push(t);
            t += 1.9 + roll() * 2.7;
            if roll() < 0.18 {
                all.push(t);
                t += 0.24;
            }
        }
        all
    });
    let t = clock.rem_euclid(BLINKS_FOR);
    let last = BLINKS.partition_point(|at| *at <= t).checked_sub(1).map_or(1., |i| (t - BLINKS[i]) / 0.18);
    match last {
        k if k > 1. => 1.,
        k if k < 0.45 => (1. - k / 0.45) as f32,
        k => ((k - 0.45) / 0.55) as f32,
    }
}

/// The faces one that is busy goes between: the last, the one it has now, and how far it is from the one to the other.
fn roaming(clock: f64) -> (usize, usize, f32) {
    static ROUND: LazyLock<Vec<(f64, usize)>> = LazyLock::new(|| {
        let (mut roll, mut t, mut face) = (dice(0xface), 0., NEUTRAL);
        (0..96)
            .map(|_| {
                let at = t;
                t += 0.7 + roll() * 2.5;
                face = (face + 1 + (roll() * (EXPRESSIONS - 1) as f64) as usize) % EXPRESSIONS;
                (at, face)
            })
            .collect()
    });
    let round = &*ROUND;
    let whole = round[round.len() - 1].0 + 2.;
    let t = clock.rem_euclid(whole);
    let i = round.partition_point(|(at, _)| *at <= t).max(1) - 1;
    let was = round[(i + round.len() - 1) % round.len()].1;
    (was, round[i].1, out((t - round[i].0) / MORPH))
}

#[cfg(test)]
mod tests {
    use super::{Act, Actor, FACES, Frame, HOLD, Pose, SHAPES, Spot, Stir, edge, met, middle, roaming, seat, still};

    fn shape(name: &str) -> usize {
        SHAPES.iter().position(|s| s.name == name).unwrap()
    }

    fn near(a: Spot, b: Spot, by: f32) -> bool {
        (a.0 - b.0).abs() <= by && (a.1 - b.1).abs() <= by
    }

    /// `f`'s bottom, left, top and right, and the middle of each eye, against bloub's own at a radius of 100.
    fn is(f: &Frame, body: [Spot; 4], eyes: [Spot; 2]) {
        let n = f.body.len();
        for (i, want) in body.into_iter().enumerate() {
            let got = f.body[(i + 1) * n / 4 % n];
            assert!(near(got, (want.0 / 100., want.1 / 100.), 0.0005), "edge {i}: {got:?}, not {want:?}");
        }
        for (i, want) in eyes.into_iter().enumerate() {
            let got = middle(&f.eyes[i]);
            assert!(near(got, (want.0 / 100., want.1 / 100.), 0.0005), "eye {i}: {got:?}, not {want:?}");
        }
    }

    #[test]
    fn it_is_drawn_as_bloub_draws_it() {
        let mut cloud = Actor::new(shape("cloud"), Act::Awake, 3.3, 0.);
        is(&cloud.frame(3.3), [(-0.27, 89.38), (-94.18, -0.26), (-0.27, -71.57), (91.3, -0.26)], [(15.61, -27.74), (50.74, -39.02)]);
    }

    #[test]
    fn it_blinks_when_bloub_does() {
        let high = |t: f64| {
            let mut ball = Actor::new(shape("circle"), Act::Awake, t, 0.);
            let ys = ball.frame(t).eyes.swap_remove(0).into_iter().map(|p| p.1);
            ys.clone().fold(f32::MIN, f32::max) - ys.fold(f32::MAX, f32::min)
        };
        assert!([1.49, 41.56, 300.56].into_iter().all(|t| high(t) < 0.12), "shut");
        assert!([1.2, 41.2, 300.2].into_iter().all(|t| high(t) > 0.3), "open");
    }

    #[test]
    fn an_eye_never_reaches_past_the_edge() {
        for (at, shape) in SHAPES.iter().enumerate() {
            for act in [Act::Awake, Act::Browsing, Act::Asking, Act::Running, Act::Delegating, Act::Asleep] {
                let f = still(at, act);
                let within = |p: &Spot| p.0.hypot(p.1) <= edge(&shape.radii, p.1.atan2(p.0)) + 0.001;
                assert!(f.eyes.iter().flatten().all(within), "{} {act:?}", shape.name);
            }
        }
    }

    #[test]
    fn its_eyes_never_run_into_each_other() {
        for (at, shape) in SHAPES.iter().enumerate() {
            for act in [Act::Awake, Act::Glad, Act::Browsing, Act::Asking, Act::Running, Act::Delegating] {
                let [a, b] = &still(at, act).eyes[..] else { panic!() };
                assert!(!met(a, b) && !met(b, a), "{} {act:?}", shape.name);
                let wide = |eye: &[Spot]| eye.iter().map(|p| p.0).fold(f32::MIN, f32::max) - eye.iter().map(|p| p.0).fold(f32::MAX, f32::min);
                assert!(wide(a) > 0.05 && wide(b) > 0.05, "{} {act:?} still sees", shape.name);
            }
        }
    }

    #[test]
    fn it_never_jumps_whatever_it_is_told_to_do() {
        let acts = [Act::Thinking, Act::Running, Act::Rest, Act::Asking, Act::Busy, Act::Browsing, Act::Glad, Act::Awake];
        let mut bot = Actor::new(0, Act::Awake, 0., 0.);
        for (i, act) in acts.into_iter().enumerate() {
            let t = 10. + i as f64 * 0.2;
            let before = middle(&bot.frame(t).body);
            bot.turn(i % SHAPES.len(), act, t);
            let after = middle(&bot.frame(t).body);
            assert!(near(before, after, 0.001), "{act:?}: {before:?} to {after:?}");
        }
    }

    #[test]
    fn the_face_of_one_step_is_seen_before_that_of_the_next_and_only_the_latest_waits() {
        let mut bot = Actor::new(0, Act::Awake, 0., 0.);
        bot.turn(0, Act::Running, 10.);
        bot.turn(0, Act::Editing, 10.3);
        bot.turn(0, Act::Searching, 10.6);
        bot.frame(10. + HOLD - 0.1);
        assert_eq!(bot.act, Act::Running);
        bot.frame(10. + HOLD + 0.1);
        assert_eq!((bot.act, bot.next), (Act::Searching, None));
        bot.turn(0, Act::Rest, 11.6);
        assert_eq!(bot.act, Act::Rest);
    }

    #[test]
    fn one_at_rest_stops_and_one_at_work_goes_on() {
        let mut bot = Actor::new(0, Act::Busy, 0., 0.);
        assert!(!bot.settled(500.));
        bot.turn(0, Act::Glad, 500.);
        assert!(!bot.settled(500.3) && bot.settled(501.));
    }

    #[test]
    fn one_the_pointer_comes_to_hops_and_looks_up_then_settles_as_it_was() {
        let mut bot = Actor::new(0, Act::Rest, 0., 0.);
        let was = bot.frame(10.);
        bot.stir(Stir::Pointed, 10.);
        assert!(near(middle(&bot.frame(10.).body), middle(&was.body), 0.001), "it starts from where it is");
        assert!(middle(&bot.frame(10.18).body).1 < middle(&was.body).1 - 0.05, "it is off the ground");
        assert!(!bot.settled(100.));
        let eye = |f: &Frame| middle(&f.eyes[0]);
        assert!(!near(eye(&bot.frame(12.)), eye(&was), 0.1), "it looks up");
        bot.stir(Stir::None, 12.);
        assert!(bot.settled(13.) && near(eye(&bot.frame(13.)), eye(&was), 0.001));
    }

    #[test]
    fn whatever_it_does_it_moves_under_the_pointer_and_keeps_its_face() {
        for act in [Act::Asleep, Act::Sad, Act::Asking, Act::Glad, Act::Busy] {
            let mut bot = Actor::new(0, act, 0., 0.);
            let still = middle(&bot.frame(10.).body).1;
            bot.stir(Stir::Pointed, 10.);
            assert!(middle(&bot.frame(10.18).body).1 < still - 0.1, "{act:?} hops");
            assert_eq!(bot.frame(12.).badge.is_some(), act == Act::Asking);
        }
        let fit = |act, stir| Pose::of(0, act, 60., stir, 60., 0.).fit;
        assert!([Act::Asleep, Act::Sad, Act::Asking].into_iter().all(|act| fit(act, Stir::Pointed) == fit(act, Stir::None)));
    }

    #[test]
    fn the_pointer_coming_or_going_does_not_pop_the_badge_again() {
        let mut bot = Actor::new(0, Act::Asking, 0., 0.);
        let badge = |f: Frame| f.badge.unwrap().1;
        let was = badge(bot.frame(10.));
        for (stir, from) in [(Stir::Pointed, 10.), (Stir::None, 20.)] {
            bot.stir(stir, from);
            assert!((0..20).all(|i| (badge(bot.frame(from + f64::from(i) * 0.05)) - was).abs() < was * 0.05), "it only breathes");
        }
    }

    #[test]
    fn one_that_turns_to_something_else_under_the_pointer_does_not_hop_again() {
        let mut bot = Actor::new(0, Act::Busy, 0., 0.);
        bot.stir(Stir::Pointed, 10.);
        bot.turn(0, Act::Glad, 20.);
        assert!((0..20).all(|i| middle(&bot.frame(20. + f64::from(i) * 0.05).body).1 > -0.05));
    }

    #[test]
    fn one_that_asks_while_it_works_keeps_moving_without_a_hop() {
        let mut bot = Actor::new(0, Act::Asking, 0., 0.);
        bot.stir(Stir::Works, 10.);
        assert!(!bot.settled(100.));
        let frames: Vec<Frame> = (0..40).map(|i| bot.frame(10. + f64::from(i) * 0.1)).collect();
        assert!(frames.iter().all(|f| f.badge.is_some() && middle(&f.body).1.abs() < 0.05));
        let xs = frames.iter().map(|f| middle(&f.eyes[0]).0);
        assert!(xs.clone().fold(f32::MIN, f32::max) - xs.fold(f32::MAX, f32::min) > 0.02, "it looks about");
    }

    #[test]
    fn a_busy_one_changes_its_face_every_few_seconds() {
        let faces: Vec<usize> = (0..60).map(|t| roaming(f64::from(t)).1).collect();
        let changes = faces.windows(2).filter(|w| w[0] != w[1]).count();
        assert!((20..=59).contains(&changes) && faces.iter().max() > Some(&12), "{faces:?}");
    }

    #[test]
    fn a_thought_shows_as_dots_and_a_question_as_a_badge() {
        assert_eq!((still(0, Act::Thinking).dots.len(), still(0, Act::Rest).dots.len()), (3, 0));
        let asking = still(0, Act::Asking);
        let (spot, r) = asking.badge.unwrap();
        assert!(asking.body.iter().all(|p| (p.0 - spot.0).hypot(p.1 - spot.1) >= r), "the badge has room");
        assert!(still(0, Act::Rest).badge.is_none());
    }

    #[test]
    fn the_far_eye_is_narrower() {
        let wide = |i| {
            let s = seat(&FACES[0], i, 1.).across;
            s.0.hypot(s.1)
        };
        assert!(wide(1) < wide(0) * 0.8);
    }
}
