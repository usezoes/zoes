use crate::bots::face::{Looks, face};
use gpui_kit::prelude::FluentBuilder as _;
use gpui_kit::*;
use theme::*;

/// How far each face in a row lies over the one before it.
const LAP: f32 = 6.;
/// How large each of one or two faces in a circle is, and each of three, as a share of the circle.
const FEW: f32 = 0.46;
const MANY: f32 = 0.4;

/// The first three of `n` faces in a circle `side` px wide, each drawn by `face` for its place and size.
pub(in crate::bots) fn cluster<E: IntoElement>(n: usize, side: f32, face: impl Fn(usize, f32) -> E) -> Div {
    let (share, middles): (f32, &[(f32, f32)]) = match n {
        0 => (FEW, &[]),
        1 => (FEW, &[(0.5, 0.5)]),
        2 => (FEW, &[(0.35, 0.37), (0.65, 0.63)]),
        _ => (MANY, &[(0.5, 0.29), (0.29, 0.64), (0.71, 0.64)]),
    };
    let wide = (side * share).round();
    let faces = middles.iter().enumerate().map(|(i, (x, y))| {
        let at = |middle: f32| px(side * middle - wide / 2.);
        div().absolute().left(at(*x)).top(at(*y)).child(face(i, wide)).into_any_element()
    });
    div().relative().flex_none().size(px(side)).rounded_full().bg(FILL_2).children(faces.collect::<Vec<_>>())
}

/// Faces in a row, `side` px each.
pub(super) fn stack(looks: &[Looks], side: f32) -> Div {
    div().flex().flex_none().children(looks.iter().enumerate().map(|(i, one)| div().when(i > 0, |d| d.ml(px(-LAP))).child(face(*one, side))))
}

/// "A", "A and B", or "A, B, C".
pub(in crate::bots) fn joined(names: &[impl AsRef<str>]) -> String {
    match names {
        [a, b] => i18n::tf("{} and {}", &[a.as_ref(), b.as_ref()]),
        all => all.iter().map(AsRef::as_ref).collect::<Vec<_>>().join(", "),
    }
}

#[cfg(test)]
mod tests {
    use super::joined;

    #[test]
    fn names_read_as_a_sentence_for_two_and_as_a_list_for_more() {
        assert_eq!(joined(&["Scout"]), "Scout");
        assert_eq!(joined(&["Scout", "Patch"]), "Scout and Patch");
        assert_eq!(joined(&["Scout", "Patch", "Tally"]), "Scout, Patch, Tally");
    }
}
