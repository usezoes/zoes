use gpui_kit::*;
use std::cell::{Cell, RefCell};
use std::ops::Range;
use std::path::PathBuf;
use std::rc::Rc;
use std::sync::Arc;
use std::time::Instant;
use theme::*;

use crate::desktop::chrome::CARD_RADIUS;

const CELL_W: f32 = 10.;
const CELL_H: f32 = 18.;
const DOT: f32 = 1.;
const LENS_RADIUS: f32 = 210.;
const RAMP: [&str; 7] = ["·", ":", "-", "=", "+", "*", "#"];

/// A dot grid behind a prompt page, hiding a contour map the cursor lights up.
#[derive(Default)]
pub(crate) struct Field {
    lens: Lens,
    stepped: Option<Instant>,
    levels: Rc<RefCell<Levels>>,
    picture: Rc<RefCell<Picture>>,
}

impl Field {
    fn aim(&mut self, at: Point<Pixels>) {
        self.lens.aim(f32::from(at.x), f32::from(at.y), true);
    }

    fn leave(&mut self) {
        let (x, y) = (self.lens.tx, self.lens.ty);
        self.lens.aim(x, y, false);
    }

    /// Unlights the lens, whose cursor may have left while the page wasn't drawn.
    pub(crate) fn hide(&mut self) {
        (self.lens, self.stepped) = (Lens::default(), None);
    }

    /// Frees the dots' picture, which is as large as the page.
    pub(crate) fn free(&self, cx: &mut App) {
        if let Some((_, image)) = self.picture.take().drawn {
            cx.drop_image(image, None);
        }
    }

    /// Eases the lens by the time since the last frame; true while it still moves.
    fn tick(&mut self, now: Instant, reduce_motion: bool) -> bool {
        let dt = self.stepped.map_or(0., |t| now.duration_since(t).as_secs_f32().min(0.064));
        if reduce_motion {
            self.lens.settle();
        }
        let moving = self.lens.step(dt);
        self.stepped = moving.then_some(now);
        moving
    }

    /// Paints the field over its parent, fading out around `content`'s bounds, set by the time this paints.
    fn view<V: 'static>(&self, content: Rc<Cell<Option<Bounds<Pixels>>>>, moving: bool, page: WeakEntity<V>) -> impl IntoElement {
        let (lens, levels, picture) = (self.lens, self.levels.clone(), self.picture.clone());
        canvas(
            |_, _, _| {},
            move |bounds, _, window, cx| {
                let Some(content) = content.get() else { return };
                let cols = (f32::from(bounds.size.width) / CELL_W).ceil() as usize;
                let rows = (f32::from(bounds.size.height) / CELL_H).ceil() as usize;
                let content = content - bounds.origin;
                let dots = Dots {
                    cols,
                    rows,
                    scale: window.scale_factor(),
                    content: (f32::from(content.left()), f32::from(content.top()), f32::from(content.right()), f32::from(content.bottom())),
                    color: Hsla::from(TEXT_6),
                };
                let image = picture.borrow().of(&dots);
                if image.is_none() {
                    draw_picture(&picture, dots, page, cx);
                }
                let mut levels = levels.borrow_mut();
                let map = levels.sized(cols, rows);
                let (soft, strong) = (Hsla::from(TEXT_5), Hsla::from(TEXT_2));
                let mono = font(code_font());
                // The grid rounds up, so its last row and column would spill past the page.
                window.with_content_mask(Some(ContentMask { bounds }), |window| {
                    // The marks never overlap, so they share one layer's order: painted alone, each searched the scene's
                    // bounds tree for its own, half of a frame's draw.
                    window.paint_layer(bounds, |window| {
                        let lit = lens.cells(bounds.origin, cols, rows);
                        // A page wider than the largest texture has a picture but can't paint it.
                        let painted = image.is_some_and(|image| {
                            // Its own pixels, or a fractional scale would resample it.
                            let whole = Bounds::new(bounds.origin, image.size(0).map(|side| px(side.0 as f32 / dots.scale)));
                            around(&lit, cols, rows).iter().all(|part| {
                                let bounds = cell_bounds(bounds.origin, part);
                                window.with_content_mask(Some(ContentMask { bounds }), |window| {
                                    window.paint_image(whole, whole, Corners::default(), image.clone(), 0, false).is_ok()
                                })
                            })
                        });
                        let lit = if painted { lit } else { (0..cols, 0..rows) };
                        for row in lit.1 {
                            for col in lit.0.clone() {
                                let (left, top) = center(col, row);
                                let (x, y) = (f32::from(bounds.origin.x) + left, f32::from(bounds.origin.y) + top);
                                match mark(map[row * cols + col], lens.glow(x, y), mask(outside(dots.content, left, top))) {
                                    Mark::Hidden => {}
                                    Mark::Dot { alpha } => {
                                        let dot = Bounds::new(point(px(x - DOT), px(y - DOT)), size(px(DOT * 2.), px(DOT * 2.)));
                                        window.paint_quad(fill(dot, dots.color.opacity(alpha)).corner_radii(px(DOT)));
                                    }
                                    Mark::Glyph { glyph, shade, alpha } => {
                                        let color = mix(soft, strong, shade).opacity(alpha);
                                        let run = TextRun {
                                            len: glyph.len(),
                                            font: mono.clone(),
                                            color,
                                            background_color: None,
                                            underline: None,
                                            strikethrough: None,
                                        };
                                        let shaped = window.text_system().shape_line(glyph.into(), px(12.), &[run], None);
                                        let origin = point(px(x) - shaped.width / 2., px(y - CELL_H / 2.));
                                        shaped.paint(origin, px(CELL_H), TextAlign::Left, None, window, cx).ok();
                                    }
                                }
                            }
                        }
                    })
                });
                if moving {
                    window.request_animation_frame();
                }
            },
        )
        .absolute()
        .inset_0()
    }
}

/// The unlit dots as one image: a quad for each cost every frame more than the rest of the page.
#[derive(Default)]
struct Picture {
    drawn: Option<(Dots, Arc<RenderImage>)>,
    drawing: Option<Dots>,
}

impl Picture {
    fn of(&self, dots: &Dots) -> Option<Arc<RenderImage>> {
        self.drawn.as_ref().filter(|(of, _)| of == dots).map(|(_, image)| image.clone())
    }

    /// Claims the one drawing at a time for `dots`; false while another is on its way.
    fn claim(&mut self, dots: Dots) -> bool {
        let free = self.drawing.is_none();
        self.drawing.get_or_insert(dots);
        free
    }

    /// Takes `image` unless the picture was freed since it started; returns the one it replaces.
    fn finish(&mut self, dots: Dots, image: Arc<RenderImage>) -> Option<Arc<RenderImage>> {
        self.drawing.take_if(|d| *d == dots)?;
        self.drawn.replace((dots, image)).map(|(_, old)| old)
    }
}

/// Draws `dots` off the UI thread unless a picture is on its way, then notifies `page`.
fn draw_picture<V: 'static>(picture: &Rc<RefCell<Picture>>, dots: Dots, page: WeakEntity<V>, cx: &mut App) {
    if !picture.borrow_mut().claim(dots) {
        return;
    }
    let picture = picture.clone();
    cx.spawn(async move |cx| {
        let image = cx.background_spawn(async move { Arc::new(RenderImage::new(vec![image::Frame::new(dots.image())])) }).await;
        cx.update(|cx| {
            let old = picture.borrow_mut().finish(dots, image);
            if let Some(old) = old {
                cx.drop_image(old, None);
            }
            page.update(cx, |_, cx| cx.notify()).ok();
        });
    })
    .detach();
}

/// Everything the unlit dots depend on; `content` is left, top, right and bottom from the field's corner.
#[derive(Clone, Copy, Debug, PartialEq)]
struct Dots {
    cols: usize,
    rows: usize,
    scale: f32,
    content: (f32, f32, f32, f32),
    color: Hsla,
}

impl Dots {
    /// The dots at the screen's own pixels, in the BGRA GPUI takes, snapped and edged as its quads are.
    fn image(&self) -> image::RgbaImage {
        let width = (self.cols as f32 * CELL_W * self.scale).ceil() as usize;
        let height = (self.rows as f32 * CELL_H * self.scale).ceil() as usize;
        let mut out = vec![0_u8; width * height * 4];
        let color = Rgba::from(self.color);
        let byte = |v: f32| (v * 255.).round() as u8;
        let snapped = |at: f32| {
            let edge = |v: f32| (v * self.scale - 0.5).ceil() as usize;
            edge(at - DOT)..edge(at + DOT)
        };
        for (row, col) in (0..self.rows).flat_map(|r| (0..self.cols).map(move |c| (r, c))) {
            let (x, y) = center(col, row);
            let Mark::Dot { alpha } = mark(level(col, row), 0., mask(outside(self.content, x, y))) else { continue };
            let (across, down) = (snapped(x), snapped(y));
            let radius = (DOT * self.scale).min(across.len().min(down.len()) as f32 / 2.);
            // How far a pixel's middle is into the corner's square, along one side.
            let into = |px: usize, side: &Range<usize>| {
                let half = side.len() as f32 / 2.;
                ((px as f32 + 0.5 - side.start as f32 - half).abs() - half + radius).max(0.)
            };
            for py in down.clone() {
                for px in across.clone() {
                    let covered = (0.5 + radius - into(px, &across).hypot(into(py, &down))).clamp(0., 1.);
                    let at = (py * width + px) * 4;
                    out[at..at + 4].copy_from_slice(&[byte(color.b), byte(color.g), byte(color.r), byte(color.a * alpha * covered)]);
                }
            }
        }
        image::RgbaImage::from_raw(width as u32, height as u32, out).expect("buffer matches its size")
    }
}

/// The columns and the rows of a block of cells.
type Cells = (Range<usize>, Range<usize>);

/// The cells outside `hole`, as blocks above, below, left and right of it.
fn around(hole: &Cells, cols: usize, rows: usize) -> [Cells; 4] {
    let (across, down) = hole;
    [(0..cols, 0..down.start), (0..cols, down.end..rows), (0..across.start, down.clone()), (across.end..cols, down.clone())]
}

fn cell_bounds(origin: Point<Pixels>, (across, down): &Cells) -> Bounds<Pixels> {
    let at = |col: usize, row: usize| origin + point(px(col as f32 * CELL_W), px(row as f32 * CELL_H));
    Bounds::from_corners(at(across.start, down.start), at(across.end, down.end))
}

fn center(col: usize, row: usize) -> (f32, f32) {
    (col as f32 * CELL_W + CELL_W / 2., row as f32 * CELL_H + CELL_H / 2.)
}

/// A light tint over the prompt page's wallpaper, where only the prompt sits above it.
pub(crate) const PROMPT_PAGE_TINT: f32 = 0.25;

pub(crate) fn veil() -> Hsla {
    page_fill().opacity(if is_dark() { 0.6 } else { 0.7 })
}

/// The page's own colour, which the backdrops dissolve into: dark pages are glass, so the solid window colour stands in.
fn page_fill() -> Hsla {
    if is_dark() { WINDOW_SOLID.into() } else { PAGE.into() }
}

/// Rounded as the page's card: GPUI doesn't clip children to a parent's rounded corners.
fn backdrop_image(path: String) -> Img {
    img(PathBuf::from(path)).size_full().object_fit(ObjectFit::Cover).dithered().rounded(px(CARD_RADIUS))
}

pub(crate) fn backdrop(path: String, tint: f32) -> impl IntoElement {
    let page = page_fill();
    // The tint and the fade are one layer: each layer over the picture repaints the whole page every frame.
    let top = page.opacity(tint);
    let bottom = page.alpha(top.a + page.a * (1. - top.a));
    let veil = linear_gradient(180., linear_color_stop(top, 0.45), linear_color_stop(bottom, 1.));
    div().absolute().inset_0().child(backdrop_image(path)).child(div().absolute().inset_0().rounded(px(CARD_RADIUS)).bg(veil))
}

/// A prompt page with a centred column over the wallpaper or the interactive dot field.
pub(crate) fn with_field<V: 'static>(
    field: &mut Field,
    aim: fn(&mut V) -> &mut Field,
    background: Option<String>,
    id: &'static str,
    content: Div,
    cx: &mut Context<V>,
) -> Div {
    let body = div().id(id).relative().flex_1().flex().flex_col().items_center().justify_center().pt(px(72.)).px(px(24.)).pb(px(56.));
    let content = content.relative().w_full().max_w(px(600.));
    let body = if let Some(path) = background {
        field.hide();
        field.free(cx);
        body.child(backdrop(path, PROMPT_PAGE_TINT)).child(content)
    } else {
        let moving = field.tick(Instant::now(), cx.reduce_motion());
        let bounds = Rc::new(Cell::new(None));
        let measured = bounds.clone();
        body.on_mouse_move(cx.listener(move |this, ev: &MouseMoveEvent, _, cx| {
            aim(this).aim(ev.position);
            cx.notify();
        }))
        .on_hover(cx.listener(move |this, over: &bool, _, cx| {
            if !over {
                aim(this).leave();
                cx.notify();
            }
        }))
        .child(field.view(bounds, moving, cx.weak_entity()))
        // Measured before the field paints, so its dots clear the content.
        .child(content.child(canvas(move |b, _, _| measured.set(Some(b)), |_, _, _, _| {}).absolute().inset_0()))
    };
    div().flex_1().flex().flex_col().child(body)
}

/// What a cell shows: nothing near the content, a dot, or under the lens a glyph of the map.
#[derive(Debug, PartialEq)]
enum Mark {
    Hidden,
    Dot {
        alpha: f32,
    },
    /// `shade` runs from the soft colour (0) to the strong one (1).
    Glyph {
        glyph: &'static str,
        shade: f32,
        alpha: f32,
    },
}

/// The mark for a cell at map `level`, lit `glow` by the lens, and `mask` from 0 at the content to 1 clear of it.
fn mark(level: f32, glow: f32, mask: f32) -> Mark {
    if mask < 0.02 {
        return Mark::Hidden;
    }
    let lit = glow * mask;
    let strength = level * lit;
    if strength < 0.06 {
        return Mark::Dot { alpha: mask * (0.35 + level * 0.65) };
    }
    let glyph = RAMP[((strength * RAMP.len() as f32) as usize).min(RAMP.len() - 1)];
    Mark::Glyph { glyph, shade: (strength * 1.3).min(1.), alpha: (0.25 + lit).min(1.) }
}

/// The cursor's lens, in window pixels, with `k` how far it has faded in; `t…` is where it's heading.
#[derive(Clone, Copy, Default)]
struct Lens {
    x: f32,
    y: f32,
    k: f32,
    tx: f32,
    ty: f32,
    tk: f32,
}

impl Lens {
    fn aim(&mut self, x: f32, y: f32, on: bool) {
        (self.tx, self.ty, self.tk) = (x, y, if on { 1. } else { 0. });
        // An unlit lens appears where the cursor is rather than sliding in from where it faded out.
        if self.k < 0.01 {
            (self.x, self.y) = (x, y);
        }
    }

    fn settle(&mut self) {
        (self.x, self.y, self.k) = (self.tx, self.ty, self.tk);
    }

    /// Eases toward the target over `dt` seconds; true until it's there.
    fn step(&mut self, dt: f32) -> bool {
        let (follow, fade) = (1. - (-23. * dt).exp(), 1. - (-13. * dt).exp());
        self.x += (self.tx - self.x) * follow;
        self.y += (self.ty - self.y) * follow;
        self.k += (self.tk - self.k) * fade;
        (self.tx - self.x).abs() + (self.ty - self.y).abs() > 0.4 || (self.tk - self.k).abs() > 0.004
    }

    /// The cells the lens may light in a grid at `origin`; none while it's unlit.
    fn cells(&self, origin: Point<Pixels>, cols: usize, rows: usize) -> Cells {
        if self.k < 0.01 {
            return (0..0, 0..0);
        }
        let span = |at: f32, cell: f32, count: usize| {
            let end = (((at + LENS_RADIUS) / cell).ceil().max(0.) as usize).min(count);
            (((at - LENS_RADIUS) / cell).floor().max(0.) as usize).min(end)..end
        };
        (span(self.x - f32::from(origin.x), CELL_W, cols), span(self.y - f32::from(origin.y), CELL_H, rows))
    }

    /// How brightly the lens lights a point: 1 at its centre, 0 from `LENS_RADIUS` out.
    fn glow(&self, x: f32, y: f32) -> f32 {
        let d = (x - self.x).hypot(y - self.y);
        if self.k < 0.01 || d >= LENS_RADIUS { 0. } else { smooth(1. - d / LENS_RADIUS) * self.k }
    }
}

/// Each cell's height on the hidden contour map, kept until the grid's size changes.
#[derive(Default)]
struct Levels {
    cols: usize,
    level: Vec<f32>,
}

impl Levels {
    fn sized(&mut self, cols: usize, rows: usize) -> &[f32] {
        if self.cols != cols || self.level.len() != cols * rows {
            self.cols = cols;
            self.level = (0..rows).flat_map(|r| (0..cols).map(move |c| level(c, r))).collect();
        }
        &self.level
    }
}

/// Near 1 on a contour line, rising gently with height in between.
fn level(col: usize, row: usize) -> f32 {
    let v = fbm(col as f32 * 0.035, row as f32 * 0.065) * 7.;
    let contour = 1. - ((v - v.round()).abs() * 4.5).min(1.);
    (contour * 0.8 + v / 7. * 0.35).clamp(0., 1.)
}

fn mask(distance: f32) -> f32 {
    smooth(((distance - 24.) / 110.).clamp(0., 1.))
}

/// How far `(x, y)` lies outside `(left, top, right, bottom)`; 0 inside.
fn outside((left, top, right, bottom): (f32, f32, f32, f32), x: f32, y: f32) -> f32 {
    (left - x).max(x - right).max(0.).hypot((top - y).max(y - bottom).max(0.))
}

fn mix(a: Hsla, b: Hsla, t: f32) -> Hsla {
    let lerp = |a: f32, b: f32| a + (b - a) * t;
    Hsla { h: b.h, s: lerp(a.s, b.s), l: lerp(a.l, b.l), a: lerp(a.a, b.a) }
}

fn smooth(t: f32) -> f32 {
    t * t * (3. - 2. * t)
}

fn fbm(x: f32, y: f32) -> f32 {
    noise(x, y) * 0.55 + noise(x * 2.1, y * 2.1) * 0.3 + noise(x * 4.3, y * 4.3) * 0.15
}

/// Smoothly interpolated value noise in 0..1.
fn noise(x: f32, y: f32) -> f32 {
    let (xi, yi) = (x.floor() as i32, y.floor() as i32);
    let (u, v) = (smooth(x - xi as f32), smooth(y - yi as f32));
    let (a, b, c, d) = (hash(xi, yi), hash(xi + 1, yi), hash(xi, yi + 1), hash(xi + 1, yi + 1));
    a + (b - a) * u + (c - a) * v + (a - b - c + d) * u * v
}

fn hash(x: i32, y: i32) -> f32 {
    let h = x.wrapping_mul(374761393).wrapping_add(y.wrapping_mul(668265263)) as u32;
    let h = (h ^ (h >> 13)).wrapping_mul(1274126177);
    (h ^ (h >> 16)) as f32 / 4294967296.
}

#[cfg(test)]
mod tests {
    use super::{Dots, Field, LENS_RADIUS, Lens, Levels, Mark, Picture, around, center, level, mark, mask, noise, outside};
    use gpui_kit::{RenderImage, point, px, rgba};
    use std::sync::Arc;
    use std::time::{Duration, Instant};

    #[test]
    fn noise_stays_within_zero_and_one() {
        for i in 0..2000 {
            let n = noise(i as f32 * 0.37 - 300., i as f32 * 0.91 - 700.);
            assert!((0. ..=1.).contains(&n), "{n}");
        }
    }

    #[test]
    fn the_map_is_the_same_wherever_the_grid_is_resized() {
        let mut levels = Levels::default();
        let wide = levels.sized(80, 10)[3 * 80 + 5];
        assert_eq!(levels.sized(40, 20)[3 * 40 + 5], wide);
        assert_eq!(wide, level(5, 3));
    }

    #[test]
    fn dots_fade_out_near_the_content() {
        let rect = (100., 100., 300., 200.);
        assert_eq!(mask(outside(rect, 200., 150.)), 0.);
        assert_eq!(mask(outside(rect, 310., 150.)), 0.);
        assert_eq!(mask(outside(rect, 450., 150.)), 1.);
        assert!(mask(outside(rect, 380., 150.)) > 0. && mask(outside(rect, 380., 150.)) < 1.);
    }

    #[test]
    fn a_lens_appears_where_the_cursor_enters_and_fades_in() {
        let mut lens = Lens::default();
        lens.aim(500., 300., true);
        assert_eq!((lens.x, lens.y), (500., 300.));
        assert_eq!(lens.glow(500., 300.), 0.);
        while lens.step(1. / 60.) {}
        assert!(lens.glow(500., 300.) > 0.99);
        assert_eq!(lens.glow(500. + LENS_RADIUS, 300.), 0.);
    }

    #[test]
    fn a_lit_lens_trails_the_cursor_then_catches_up() {
        let mut lens = Lens::default();
        lens.aim(0., 0., true);
        while lens.step(1. / 60.) {}
        lens.aim(100., 0., true);
        assert!(lens.step(1. / 60.));
        assert!(lens.x > 0. && lens.x < 100.);
        while lens.step(1. / 60.) {}
        assert!((lens.x - 100.).abs() < 0.4);
    }

    #[test]
    fn a_settled_lens_jumps_to_its_target() {
        let mut lens = Lens::default();
        lens.aim(10., 10., true);
        lens.aim(90., 40., false);
        lens.settle();
        assert!(!lens.step(0.));
        assert_eq!((lens.x, lens.y, lens.k), (90., 40., 0.));
    }

    #[test]
    fn the_lens_shows_the_map_as_glyphs_denser_where_it_is_higher() {
        assert_eq!(mark(1., 1., 0.), Mark::Hidden);
        assert!(matches!(mark(0.5, 0., 1.), Mark::Dot { .. }));
        assert!(matches!(mark(0.02, 1., 1.), Mark::Dot { .. }));
        assert!(matches!(mark(0.3, 1., 1.), Mark::Glyph { glyph: ":" | "-", .. }));
        assert!(matches!(mark(1., 1., 1.), Mark::Glyph { glyph: "#", alpha: 1., .. }));
    }

    #[test]
    fn a_field_eases_until_its_lens_settles_then_stops_asking_for_frames() {
        let mut field = Field::default();
        let start = Instant::now();
        field.aim(point(px(300.), px(200.)));
        let mut frames = 0;
        while field.tick(start + Duration::from_millis(16 * frames), false) {
            frames += 1;
        }
        assert!(frames > 1 && frames < 120, "{frames}");
        assert!(field.lens.glow(300., 200.) > 0.99);
        field.leave();
        assert!(!field.tick(start, true));
        assert_eq!(field.lens.glow(300., 200.), 0.);
    }

    #[test]
    fn a_hidden_field_is_unlit_when_its_page_returns() {
        let mut field = Field::default();
        field.aim(point(px(300.), px(200.)));
        field.tick(Instant::now(), true);
        field.hide();
        assert_eq!(field.lens.glow(300., 200.), 0.);
        assert!(!field.tick(Instant::now(), false));
    }

    fn dots(cols: usize) -> Dots {
        Dots { cols, rows: 20, scale: 2., content: (150., 100., 250., 200.), color: rgba(0x336699ff).into() }
    }

    fn picture() -> Arc<RenderImage> {
        Arc::new(RenderImage::new(Vec::new()))
    }

    #[test]
    fn the_picture_holds_a_round_dot_mid_cell_as_strong_as_its_mark() {
        let image = dots(40).image();
        assert_eq!(image.dimensions(), (800, 720));
        let Mark::Dot { alpha } = mark(level(0, 0), 0., 1.) else { panic!("no dot") };
        let full = (alpha * 255.).round() as u8;
        assert_eq!(image.get_pixel(10, 18).0, [0x99, 0x66, 0x33, full], "BGRA");
        let corner = image.get_pixel(8, 16).0[3];
        assert!(corner > 0 && corner < full, "{corner} of {full}");
        assert_eq!(image.get_pixel(12, 18).0[3], 0);
    }

    #[test]
    fn the_picture_snaps_dots_to_whole_pixels_as_gpui_does_its_quads() {
        let shown = |scale: f32, cell: std::ops::Range<u32>| -> Vec<u32> {
            let image = Dots { scale, ..dots(40) }.image();
            cell.filter(|x| (0..19).any(|y| image.get_pixel(*x, y).0[3] > 0)).collect()
        };
        assert_eq!((shown(1.25, 0..12), shown(1.25, 12..25)), (vec![5, 6], vec![17, 18, 19]), "a half rounds down");
        assert_eq!(shown(1.1, 0..11), vec![4, 5, 6]);
    }

    #[test]
    fn the_picture_is_clear_behind_the_content() {
        let image = dots(40).image();
        assert!((300..500).all(|x| (200..400).all(|y| image.get_pixel(x, y).0[3] == 0)));
    }

    #[test]
    fn the_blocks_around_the_lens_and_the_lens_cover_each_cell_once() {
        let origin = point(px(280.), px(8.));
        let mut lens = Lens::default();
        for at in [None, Some((600., 300.)), Some((280., 8.)), Some((5000., 5000.)), Some((-500., 300.))] {
            if let Some((x, y)) = at {
                lens.aim(x, y, true);
                lens.settle();
            }
            let lit = lens.cells(origin, 60, 30);
            let mut seen = [0; 60 * 30];
            for (across, down) in around(&lit, 60, 30).into_iter().chain([lit.clone()]) {
                down.for_each(|row| across.clone().for_each(|col| seen[row * 60 + col] += 1));
            }
            assert!(seen.iter().all(|n| *n == 1), "{at:?}");
            for (col, row) in (0..60).flat_map(|c| (0..30).map(move |r| (c, r))) {
                let (x, y) = center(col, row);
                assert!(lens.glow(280. + x, 8. + y) == 0. || (lit.0.contains(&col) && lit.1.contains(&row)), "{at:?} {col} {row}");
            }
        }
    }

    #[test]
    fn a_picture_shows_only_for_the_dots_it_was_drawn_from() {
        let mut held = Picture::default();
        assert!(held.claim(dots(40)));
        assert!(!held.claim(dots(41)), "one at a time");
        assert!(held.finish(dots(40), picture()).is_none());
        assert!(held.of(&dots(40)).is_some());
        assert!(held.of(&dots(41)).is_none());
        assert!(held.claim(dots(41)));
        assert!(held.finish(dots(41), picture()).is_some(), "hands back the one it replaces");
    }

    #[test]
    fn a_picture_finished_after_it_was_freed_is_let_go() {
        let mut held = Picture::default();
        held.claim(dots(40));
        held = Picture::default();
        held.finish(dots(40), picture());
        assert!(held.of(&dots(40)).is_none());
    }
}
