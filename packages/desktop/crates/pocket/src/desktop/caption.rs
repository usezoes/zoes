//! Minimize, Maximize and Close where nothing else draws them, on Windows and under a Linux compositor that leaves them to the
//! window: at the end of each screen's top bar, or in a strip across the window's top on screens without one.

use crate::actions::Quit;
use crate::desktop::chrome::drag_area;
use gpui_kit::*;
use std::cell::Cell;
use theme::*;

/// Whether the system works the buttons and moves the window itself, from the `window_control_area`s, which only Windows reads.
const NATIVE: bool = cfg!(target_os = "windows");

/// The strip's height, a button's width and a glyph's side, as Windows 11 draws them at 100%; Linux's buttons are narrower.
const HEIGHT: f32 = 32.;
const BUTTON: f32 = if NATIVE { 46. } else { 34. };
const GLYPH: f32 = 10.;
/// The hover fill's diameter on Linux, as GNOME draws it.
const DISC: f32 = 24.;

/// Windows' own red under Close, the same in light and dark.
const CLOSE_HOVER: u32 = 0xc42b1cff;
const CLOSE_PRESSED: u32 = 0xc42b1ce6;

/// What this frame draws the buttons from, read off the window as the frame starts, so a bar built without it can hold them.
#[derive(Clone, Copy)]
struct Frame {
    drawn: bool,
    strip: bool,
    held: bool,
    maximized: bool,
    active: bool,
    zoom: f32,
    can: WindowControls,
}

thread_local! {
    static FRAME: Cell<Frame> = const {
        let can = WindowControls { fullscreen: true, maximize: true, minimize: true, window_menu: true };
        Cell::new(Frame { drawn: NATIVE, strip: NATIVE, held: false, maximized: false, active: true, zoom: 1., can })
    };
}

#[derive(Clone, Copy, Debug, PartialEq)]
enum Button {
    Minimize,
    Maximize,
    Restore,
    Close,
}

impl Button {
    /// The id, the glyph's icon and the name a screen reader says.
    fn face(self) -> (&'static str, &'static str, &'static str) {
        match self {
            Self::Minimize => ("caption-minimize", "window-minimize", "Minimize"),
            Self::Maximize => ("caption-maximize", "window-maximize", "Maximize"),
            Self::Restore => ("caption-maximize", "window-restore", "Restore"),
            Self::Close => ("caption-close", "window-close", "Close"),
        }
    }

    /// What Windows takes the button for; it does the click itself, and shows Snap layouts over Maximize.
    fn area(self) -> WindowControlArea {
        match self {
            Self::Minimize => WindowControlArea::Min,
            Self::Maximize | Self::Restore => WindowControlArea::Max,
            Self::Close => WindowControlArea::Close,
        }
    }

    fn press(self, window: &mut Window, cx: &mut App) {
        match self {
            Self::Minimize => window.minimize_window(),
            Self::Maximize | Self::Restore => window.zoom_window(),
            // Not `remove_window`, which would skip what quitting asks about unsaved edits and working agents.
            Self::Close => window.dispatch_action(Box::new(Quit), cx),
        }
    }
}

/// macOS has traffic lights; some Linux compositors, like GNOME's on Wayland, draw no buttons.
fn draws_buttons(native: bool, decorations: Decorations) -> bool {
    native || matches!(decorations, Decorations::Client { .. })
}

fn buttons(maximized: bool, can: WindowControls) -> impl Iterator<Item = Button> {
    [can.minimize.then_some(Button::Minimize), can.maximize.then_some(if maximized { Button::Restore } else { Button::Maximize }), Some(Button::Close)]
        .into_iter()
        .flatten()
}

/// Starts a frame with the strip, which a screen whose top bar holds the buttons takes away with `set_strip`.
pub(crate) fn begin_frame(window: &Window) {
    let drawn = draws_buttons(NATIVE, window.window_decorations());
    FRAME.set(Frame {
        drawn,
        strip: drawn,
        held: false,
        maximized: window.is_maximized(),
        active: window.is_window_active(),
        zoom: window.zoom(),
        can: window.window_controls(),
    });
}

/// Stays off where the system draws the buttons.
pub(crate) fn set_strip(on: bool) {
    let f = FRAME.get();
    FRAME.set(Frame { strip: on && f.drawn, ..f });
}

pub(crate) fn strip_shown() -> bool {
    FRAME.get().strip
}

/// The strip's height at `zoom`, none without one: the buttons keep their own size as the window zooms, as traffic lights do.
pub(crate) fn height(strip: bool, zoom: f32) -> f32 {
    if strip { HEIGHT / zoom } else { 0. }
}

/// The room above a card inset `inset` from the window's edges: none under the strip, which already parts them.
pub(crate) fn card_top(strip: bool, inset: f32) -> f32 {
    if strip { 0. } else { inset }
}

/// The strip, where this frame draws one. Its empty part moves the window.
pub(crate) fn strip() -> Option<Div> {
    strip_shown().then(|| {
        let rest = drag_space(drag_area(div().flex_1().h_full()));
        div().h(px(height(true, FRAME.get().zoom))).w_full().flex_none().flex().bg(nav_fill()).child(rest).children(controls())
    })
}

/// The buttons for the end of a top strip, filling its height, for the first bar to ask this frame. No rule before them: the New
/// session page's head has no edge to meet it.
pub(crate) fn in_bar() -> Option<Div> {
    let f = FRAME.get();
    (f.drawn && !f.strip && !f.held).then(|| {
        FRAME.set(Frame { held: true, ..f });
        div().h_full().flex().flex_none().ml(px(6.)).children(controls())
    })
}

/// The buttons hung in the top-right corner of a bar too tall for them, at the strip's height.
pub(crate) fn corner() -> Option<Div> {
    in_bar().map(|buttons| buttons.absolute().top_0().right_0().h(px(height(true, FRAME.get().zoom))))
}

/// `d` as title-bar space for Windows to move, maximize and snap the window from, as gpui can't there. Only for space with no
/// control in it, which would lose its clicks.
pub(crate) fn drag_space(d: Div) -> Div {
    if NATIVE { d.window_control_area(WindowControlArea::Drag) } else { d }
}

fn controls() -> impl Iterator<Item = Stateful<Div>> {
    let f = FRAME.get();
    let ink = if f.active { TEXT } else { TEXT_3 };
    buttons(f.maximized, f.can).map(move |b| button(b, ink, false, f.zoom))
}

/// The buttons for the end of an overlay's top bar, as it covers the bar holding them; light on a `dark` one.
pub(crate) fn over(dark: bool) -> Option<Div> {
    let f = FRAME.get();
    (f.drawn && !f.strip).then(|| {
        let ink = if dark { WHITE } else { TEXT };
        div().h_full().flex().flex_none().ml(px(6.)).children(buttons(f.maximized, f.can).map(|b| button(b, ink, dark, f.zoom)))
    })
}

fn button(b: Button, ink: Token, dark: bool, zoom: f32) -> Stateful<Div> {
    let (id, glyph, name) = b.face();
    let lit: Hsla = if dark || (NATIVE && b == Button::Close) { gpui_kit::white() } else { TEXT.into() };
    let cell = div().id(id).group(id).role(Role::Button).aria_label(name).w(px(BUTTON / zoom)).h_full().flex().flex_none().items_center().justify_center();
    let glyph = icon(glyph, GLYPH / zoom, ink).group_hover(id, move |s| s.text_color(lit));
    if NATIVE { windows_button(b, cell, glyph, dark) } else { linux_button(b, cell, glyph, dark, zoom) }
}

fn windows_button(b: Button, cell: Stateful<Div>, glyph: impl IntoElement, dark: bool) -> Stateful<Div> {
    let (hover, pressed): (Hsla, Hsla) = match (b, dark) {
        (Button::Close, _) => (rgba(CLOSE_HOVER).into(), rgba(CLOSE_PRESSED).into()),
        (_, true) => (hsla(0., 0., 1., 0.14), hsla(0., 0., 1., 0.08)),
        (_, false) => (FILL_3.into(), FILL_2.into()),
    };
    cell.hover(move |s| s.bg(hover)).active(move |s| s.bg(pressed)).window_control_area(b.area()).child(glyph)
}

/// The whole `cell` takes the click, but only a disc in it fills.
fn linux_button(b: Button, cell: Stateful<Div>, glyph: impl IntoElement, dark: bool, zoom: f32) -> Stateful<Div> {
    let (hover, pressed): (Hsla, Hsla) = if dark { (hsla(0., 0., 1., 0.14), hsla(0., 0., 1., 0.2)) } else { (FILL_3.into(), FILL_4.into()) };
    let group = b.face().0;
    let disc = div().id("caption-disc").size(px(DISC / zoom)).rounded_full().flex().items_center().justify_center();
    ui::control(cell)
        .on_click(move |_, window, cx| b.press(window, cx))
        .child(disc.group_hover(group, move |s| s.bg(hover)).group_active(group, move |s| s.bg(pressed)).child(glyph))
}

#[cfg(test)]
mod tests {
    use super::{Button, buttons, card_top, draws_buttons, height};
    use gpui_kit::{Decorations, Tiling, WindowControls};

    #[test]
    fn a_window_draws_its_buttons_only_where_the_system_leaves_them_to_it() {
        let client = Decorations::Client { tiling: Tiling::default() };
        assert_eq!([draws_buttons(false, client), draws_buttons(false, Decorations::Server), draws_buttons(true, Decorations::Server)], [true, false, true]);
    }

    #[test]
    fn a_maximized_window_offers_restore_in_maximizes_place() {
        let shown = |maximized| buttons(maximized, WindowControls::default()).collect::<Vec<_>>();
        assert_eq!(shown(false), [Button::Minimize, Button::Maximize, Button::Close]);
        assert_eq!(shown(true), [Button::Minimize, Button::Restore, Button::Close]);
    }

    #[test]
    fn a_compositor_that_cannot_minimize_or_maximize_leaves_close_alone() {
        let can = WindowControls { minimize: false, maximize: false, ..Default::default() };
        assert_eq!(buttons(false, can).collect::<Vec<_>>(), [Button::Close]);
    }

    #[test]
    fn the_strip_keeps_its_size_on_screen_as_the_window_zooms() {
        assert_eq!([1., 2., 0.5].map(|zoom| height(true, zoom) * zoom), [32.; 3]);
    }

    #[test]
    fn a_window_without_a_strip_lays_out_as_before() {
        assert_eq!((height(false, 1.), card_top(false, 8.)), (0., 8.));
        assert_eq!(card_top(true, 8.), 0.);
    }
}
