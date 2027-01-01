//! The emoji on a bubble's outer upper corner, the notch it leaves for them, and how one just put there comes in.

use agents::bot_chat::Message;
use gpui_kit::*;
use std::collections::{HashMap, HashSet};
use std::time::{Duration, Instant};
use theme::*;

pub(super) const CHIP: f32 = 28.;
/// Between the first chip and the bubble around it.
const GAP: f32 = 3.;
/// Where the middle of the first chip is from the bubble's corner, out and up.
const OUT: f32 = 1.;
const UP: f32 = 6.;
/// How far the first chip reaches into the bubble, and all of them over it.
pub(super) const IN: f32 = CHIP / 2. - OUT;
pub(super) const OVER: f32 = CHIP / 2. + UP;
/// The room a bubble with emoji keeps over it, besides the least there is between two.
pub(in crate::bots) const ROOM: f32 = OVER - 4.;

const POP: Duration = Duration::from_millis(260);

/// An emoji on its way in.
#[derive(Clone, Copy, Debug, PartialEq)]
pub(super) struct Pop(Instant);

impl Pop {
    fn part(self) -> f32 {
        (self.0.elapsed().as_secs_f32() / POP.as_secs_f32()).min(1.)
    }

    /// How large it is by now, 1 being its size: a little more on the way, unless it is to be `still`.
    fn size(self, still: bool) -> f32 {
        if still { 1. } else { 0.5 + 0.5 * ui::ease::cubic_bezier(0.34, 1.56, 0.64, 1.)(self.part()) }
    }
}

/// What `draw` makes of the size and the opacity `pop` has at each frame, under `id`; at rest without one.
pub(super) fn popped(id: String, pop: Option<Pop>, still: bool, draw: impl Fn(f32, f32) -> Div + 'static) -> AnyElement {
    let Some(pop) = pop else { return draw(1., 1.).into_any_element() };
    let draw = std::rc::Rc::new(draw);
    let view = move || {
        let draw = draw.clone();
        let play = move |d: Div, _: f32| d.child(draw(pop.size(still), ui::ease::cubic_bezier(0.23, 1., 0.32, 1.)(pop.part())));
        div().size_full().with_animation("pop", Animation::new(POP), play).into_any_element()
    };
    ui::own_view(SharedString::from(format!("{id}-{:?}", pop.0)), view).into_any_element()
}

/// Which emoji came to a chat's messages while they were held.
#[derive(Default)]
pub(super) struct Pops {
    held: HashMap<String, Vec<String>>,
    new: HashMap<(String, String), Pop>,
}

impl Pops {
    pub(super) fn see(&mut self, messages: &[Message]) {
        self.new.retain(|_, pop| pop.part() < 1.);
        if self.held.len() > 2 * messages.len() {
            let ids: HashSet<&str> = messages.iter().map(|m| m.id.as_str()).collect();
            self.held.retain(|id, _| ids.contains(id.as_str()));
        }
        for m in messages {
            let now = || m.reacted().into_iter().map(|r| r.emoji).collect::<Vec<_>>();
            let Some(held) = self.held.get_mut(&m.id) else {
                self.held.insert(m.id.clone(), now());
                continue;
            };
            if held.is_empty() && m.reactions.is_empty() {
                continue;
            }
            let now = now();
            for emoji in now.iter().filter(|e| !held.contains(e)) {
                self.new.insert((m.id.clone(), emoji.clone()), Pop(Instant::now()));
            }
            *held = now;
        }
    }

    pub(super) fn of(&self, message: &str, emoji: &str) -> Option<Pop> {
        self.new.get(&(message.to_string(), emoji.to_string())).copied().filter(|pop| pop.part() < 1.)
    }
}

/// Where a circle of the radius `r` around the first chip cuts a corner of the radius `corner`: on its side to the top,
/// then on that to the side, both from the corner inwards. `None` while it doesn't reach it.
fn cut(corner: f32, r: f32) -> Option<[(f32, f32); 2]> {
    let (x, y) = (corner + OUT, corner + UP);
    let apart = x.hypot(y);
    if r <= apart - corner {
        return None;
    }
    let along = (corner * corner - r * r + apart * apart) / (2. * apart);
    let across = (corner * corner - along * along).max(0.).sqrt();
    let (ux, uy) = (x / apart, y / apart);
    let (mx, my) = (corner - along * ux, corner - along * uy);
    Some([(mx + across * uy, my - across * ux), (mx - across * uy, my + across * ux)])
}

/// A bubble's fill with the notch in its upper corner on the `left` or the right, as deep as `size` of its chip needs.
/// `far` are the radii of the upper and the lower corner of the other side.
pub(super) fn notched(fill: Token, left: bool, near: f32, far: [f32; 2], size: f32) -> Div {
    let paint = move |b: Bounds<Pixels>, _: (), window: &mut Window, _: &mut App| {
        let (w, h) = (f32::from(b.size.width), f32::from(b.size.height));
        let [near, up, down] = [near, far[0], far[1]].map(|r| r.min(h / 2.));
        let at = |(x, y): (f32, f32)| b.origin + point(px(if left { x } else { w - x }), px(y));
        let mut path = PathBuilder::fill();
        let round = |r: f32| point(px(r), px(r));
        let r = (CHIP / 2. + GAP) * size;
        let cut = cut(near, r);
        path.move_to(at(cut.map_or((0., near), |[top, _]| top)));
        path.arc_to(round(near), px(0.), false, left, at((near, 0.)));
        path.line_to(at((w - up, 0.)));
        path.arc_to(round(up), px(0.), false, left, at((w, up)));
        path.line_to(at((w, h - down)));
        path.arc_to(round(down), px(0.), false, left, at((w - down, h)));
        path.line_to(at((near, h)));
        path.arc_to(round(near), px(0.), false, left, at((0., h - near)));
        path.line_to(at((0., near)));
        if let Some([top, side]) = cut {
            path.arc_to(round(near), px(0.), false, left, at(side));
            path.arc_to(round(r), px(0.), false, !left, at(top));
        }
        path.close();
        if let Ok(path) = path.build() {
            window.paint_path(path, Hsla::from(fill));
        }
    };
    div().size_full().child(canvas(|_, _, _| {}, paint).size_full())
}

#[cfg(test)]
mod tests {
    use super::{CHIP, GAP, OUT, Pops, UP, cut};
    use agents::bot_chat::{Message, Reaction};

    fn said(id: &str, emoji: &[&str]) -> Message {
        let reactions = emoji.iter().map(|e| Reaction { emoji: e.to_string(), by: "user".into() }).collect();
        Message { id: id.into(), reactions, ..Message::default() }
    }

    #[test]
    fn only_an_emoji_that_came_to_a_message_already_held_pops() {
        let mut pops = Pops::default();
        pops.see(&[said("a", &["👍"]), said("b", &[])]);
        assert_eq!((pops.of("a", "👍"), pops.of("b", "🎉")), (None, None), "those there as the chat opens");
        pops.see(&[said("a", &["👍"]), said("b", &["🎉"]), said("c", &["🔥"])]);
        assert!(pops.of("b", "🎉").is_some());
        assert_eq!((pops.of("a", "👍"), pops.of("c", "🔥")), (None, None));
        pops.see(&[said("a", &["❤️"]), said("b", &[])]);
        assert!(pops.of("a", "❤️").is_some(), "one in the place of another");
        pops.see(&[said("b", &["🎉"])]);
        assert!(pops.of("b", "🎉").is_some(), "one taken off and put back");
    }

    #[test]
    fn the_notch_meets_the_bubbles_round_corner_on_both_sides() {
        let (corner, r) = (19., CHIP / 2. + GAP);
        let [top, side] = cut(corner, r).unwrap();
        for (x, y) in [top, side] {
            assert!(((x - corner).hypot(y - corner) - corner).abs() < 0.01, "on the corner");
            assert!(((x + OUT).hypot(y + UP) - r).abs() < 0.01, "on the circle around the chip");
            assert!((0. ..=corner).contains(&x) && (0. ..=corner).contains(&y));
        }
        assert!(top.0 > side.0 && top.1 < side.1);
        assert_eq!(cut(corner, r / 2.), None, "a chip still small leaves the corner whole");
    }
}
