use gpui_kit::*;
use theme::*;

fn bar(width: DefiniteLength, height: f32) -> Div {
    div().w(width).h(px(height)).flex_none().rounded(px(5.)).bg(FILL_3)
}

/// Holds the list's place until it is first read. Copies `row.rs`'s sizes: change both.
pub(super) fn rows() -> Div {
    let row = |(title, repo, label): (f32, f32, f32)| {
        let first = div()
            .h(px(18.))
            .flex()
            .items_center()
            .gap(px(6.))
            .child(bar(px(18.).into(), 18.).rounded_full())
            .child(bar(px(repo).into(), 9.))
            .child(bar(px(32.).into(), 9.).ml_auto());
        let last = div().h(px(20.)).flex().items_center().justify_between().child(bar(px(44.).into(), 9.)).child(bar(px(label).into(), 16.));
        div()
            .px(px(22.))
            .py(px(12.))
            .mb(px(8.))
            .flex()
            .flex_col()
            .gap(px(8.))
            .child(first)
            .child(div().h(px(19.)).flex().items_center().child(bar(relative(title), 11.)))
            .child(last)
    };
    let shapes = [(0.72, 92., 84.), (0.54, 78., 96.), (0.8, 104., 72.), (0.62, 84., 88.), (0.7, 96., 80.), (0.48, 88., 92.)];
    div().flex_1().min_h_0().overflow_hidden().children(shapes.map(row))
}
