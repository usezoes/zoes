use gpui_kit::*;
use theme::*;

fn bar(width: DefiniteLength, height: f32) -> Div {
    div().w(width).h(px(height)).flex_none().rounded(px(5.)).bg(FILL_3)
}

/// What holds the list's place until it is first read: each block where a row has its glyph, title, age, standing and repository.
pub(super) fn rows() -> Div {
    let row = |(title, standing, repo): (f32, f32, f32)| {
        let first = div().h(px(18.)).flex().items_center().justify_between().child(bar(relative(title), 11.)).child(bar(px(20.).into(), 9.));
        let second = div().mt(px(2.)).h(px(17.)).flex().items_center().justify_between();
        let second = second.child(bar(px(standing).into(), 9.)).child(bar(px(repo).into(), 9.));
        div()
            .h(px(57.))
            .px(px(20.))
            .py(px(9.))
            .flex()
            .gap(px(9.))
            .child(div().h(px(18.)).flex().items_center().child(bar(px(14.).into(), 14.)))
            .child(div().flex_1().min_w_0().child(first).child(second))
    };
    let shapes = [(0.72, 92., 84.), (0.54, 78., 96.), (0.8, 104., 72.), (0.62, 84., 88.), (0.7, 96., 80.), (0.48, 88., 92.)];
    div().flex_1().min_h_0().overflow_hidden().children(shapes.map(row))
}
