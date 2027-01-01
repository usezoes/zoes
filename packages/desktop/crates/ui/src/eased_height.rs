use gpui_kit::*;
use std::cell::Cell;
use std::rc::Rc;
use std::time::{Duration, Instant};

const TIME: Duration = Duration::from_millis(220);

/// A length on its way to the one it was last sent to. The first it is sent to is where it starts.
#[derive(Clone, Copy, Debug, Default, PartialEq)]
pub struct Eased {
    from: f32,
    to: Option<f32>,
    began: Option<Instant>,
}

impl Eased {
    /// Sends it to `to`, from wherever it is by now; there at once when `still`. Whether that is somewhere new.
    pub fn go(&mut self, to: f32, now: Instant, still: bool) -> bool {
        if self.to == Some(to) {
            return false;
        }
        (self.from, self.began) = (self.at(now).unwrap_or(to), (!still && self.to.is_some()).then_some(now));
        self.to = Some(to);
        true
    }

    pub fn at(&self, now: Instant) -> Option<f32> {
        let to = self.to?;
        let Some(began) = self.began else { return Some(to) };
        let t = now.saturating_duration_since(began).as_secs_f32() / TIME.as_secs_f32();
        Some(self.from + (to - self.from) * super::ease::cubic_bezier(0.23, 1., 0.32, 1.)(t.min(1.)))
    }

    pub fn moves(&self, now: Instant) -> bool {
        self.began.is_some_and(|began| now.saturating_duration_since(began) < TIME)
    }
}

/// `child` in a box that goes to its height when that changes, where it would jump there. What doesn't fit on the way is
/// cut off at the bottom.
pub fn eased_height(id: impl Into<ElementId>, child: impl IntoElement) -> EasedHeight {
    EasedHeight { id: id.into(), child: child.into_any_element(), rises: false }
}

#[derive(IntoElement)]
pub struct EasedHeight {
    id: ElementId,
    child: AnyElement,
    rises: bool,
}

impl EasedHeight {
    /// Cuts off the top on the way, for what comes in over something that is to stay where it is.
    pub fn rising(mut self) -> Self {
        self.rises = true;
        self
    }
}

impl RenderOnce for EasedHeight {
    fn render(self, window: &mut Window, cx: &mut App) -> impl IntoElement {
        let held = window.use_keyed_state(self.id, cx, |_, _| Rc::new(Cell::new(Eased::default()))).read(cx).clone();
        let (now, still) = (Instant::now(), cx.reduce_motion());
        let height = held.get();
        if height.moves(now) {
            window.request_animation_frame();
        }
        let measure = canvas(
            move |b, window, _| {
                let mut height = held.get();
                if height.go(b.size.height.into(), Instant::now(), still) {
                    held.set(height);
                    window.request_animation_frame();
                }
            },
            |_, _, _, _| {},
        );
        let inner = div().relative().flex_none().w_full().child(measure.absolute().inset_0()).child(self.child);
        let outer = div().flex_none().flex().flex_col().overflow_y_hidden().child(inner);
        let outer = if self.rises { outer.justify_end() } else { outer };
        match height.at(now) {
            Some(height) => outer.h(px(height)),
            None => outer,
        }
    }
}

#[cfg(test)]
mod tests {
    use super::{Eased, TIME};
    use std::time::Instant;

    #[test]
    fn a_length_starts_where_it_is_first_sent_and_eases_to_the_next() {
        let (mut l, t) = (Eased::default(), Instant::now());
        assert_eq!(l.at(t), None);
        assert!(l.go(20., t, false));
        assert_eq!((l.at(t), l.moves(t)), (Some(20.), false));
        assert!(l.go(60., t, false) && !l.go(60., t + TIME / 2, false), "sent again to where it is going, it goes on");
        let half = l.at(t + TIME / 2).unwrap();
        assert!(half > 40. && half < 60., "{half}: most of the way is in its first half");
        assert_eq!((l.at(t + TIME), l.moves(t + TIME)), (Some(60.), false));
    }

    #[test]
    fn a_length_sent_elsewhere_on_its_way_turns_from_where_it_is() {
        let (mut l, t) = (Eased::default(), Instant::now());
        l.go(20., t, false);
        l.go(60., t, false);
        let (turn, mid) = (t + TIME / 4, l.at(t + TIME / 4));
        l.go(20., turn, false);
        assert_eq!(l.at(turn), mid);
    }

    #[test]
    fn a_length_is_there_at_once_where_motion_is_reduced() {
        let (mut l, t) = (Eased::default(), Instant::now());
        l.go(20., t, true);
        l.go(60., t, true);
        assert_eq!((l.at(t), l.moves(t)), (Some(60.), false));
    }
}
