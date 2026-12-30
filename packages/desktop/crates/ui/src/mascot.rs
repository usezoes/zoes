//! Zoe on the update and creation pages. The paper cuts share a 256px square artboard,
//! so the textured eyes can move independently of the two sheets behind the face.
use gpui_kit::*;
use std::sync::{Arc, LazyLock};
use std::time::Duration;

type Sheet = LazyLock<Arc<RenderImage>>;

fn decode(bytes: &[u8]) -> Arc<RenderImage> {
    let mut pixels = image::load_from_memory_with_format(bytes, image::ImageFormat::WebP).expect("bundled mascot sheet").into_rgba8();
    for pixel in pixels.pixels_mut() {
        pixel.0.swap(0, 2); // GPUI expects BGRA.
    }
    Arc::new(RenderImage::new(vec![image::Frame::new(pixels)]))
}

static BASE: Sheet = LazyLock::new(|| decode(include_bytes!("mascot/base.webp")));
static MIDDLE: Sheet = LazyLock::new(|| decode(include_bytes!("mascot/middle.webp")));
static HEAD: Sheet = LazyLock::new(|| decode(include_bytes!("mascot/head.webp")));
static EYES: Sheet = LazyLock::new(|| decode(include_bytes!("mascot/eyes.webp")));
static HAPPY: Sheet = LazyLock::new(|| decode(include_bytes!("mascot/happy.webp")));
static OOPS: Sheet = LazyLock::new(|| decode(include_bytes!("mascot/oops.webp")));
static STARS: Sheet = LazyLock::new(|| decode(include_bytes!("mascot/stars.webp")));

const WATCH: Duration = Duration::from_millis(4260);

#[derive(Clone, Copy)]
struct Pose {
    eyes: &'static Sheet,
    glance: f32,
    lid: f32,
    flutter: f32,
    sparkle: f32,
}

const STILL: Pose = Pose { eyes: &EYES, glance: 0., lid: 1., flutter: 0., sparkle: 0.75 };

fn watch(t: f32) -> Pose {
    let ease = |u: f32| 0.5 - 0.5 * (std::f32::consts::PI * u.clamp(0., 1.)).cos();
    let glance = ease((t - 0.32) / 0.06) - ease((t - 0.88) / 0.06);
    let flutter = ease((t - 0.36) / 0.07) - ease((t - 0.54) / 0.07);
    let lid = 0.1 + 0.9 * ((t - 0.82).abs() / 0.02).min(1.);
    let sparkle = 0.65 + 0.35 * (1. - ease((t - 0.11).abs() / 0.11));
    Pose { glance, flutter, lid, sparkle, ..STILL }
}

pub fn oops(size: f32) -> Div {
    draw(Pose { eyes: &OOPS, sparkle: 0., ..STILL }, size)
}

pub fn happy(size: f32) -> Div {
    draw(Pose { eyes: &HAPPY, sparkle: 1., ..STILL }, size)
}

pub fn watching(id: &'static str, size: f32, still: bool) -> AnyElement {
    if still {
        return draw(STILL, size).into_any_element();
    }
    let key = SharedString::from(format!("{id}:{size}:watching"));
    let content = move || {
        let animation = Animation::new(WATCH).repeat().with_max_fps(24.);
        div().size(px(size)).with_animation("mascot-watch", animation, move |d, t| d.child(draw(watch(t), size))).into_any_element()
    };
    div().id(id).size(px(size)).flex_none().child(crate::own_view(key, content)).into_any_element()
}

fn draw(p: Pose, side: f32) -> Div {
    let k = side / 256.;
    let sheet = |image: &Sheet, x: f32, y: f32| img(Arc::clone(image)).absolute().left(px(x * k)).top(px(y * k)).size(px(side)).object_fit(ObjectFit::Fill);
    // Keep the eyes centred at y=118 as the lids close.
    let eyes = sheet(p.eyes, p.glance * 10., (1. - p.lid) * 118. + p.glance * 2.).h(px(side * p.lid));
    div()
        .relative()
        .flex_none()
        .size(px(side))
        .child(sheet(&BASE, 1.5 * p.flutter, 7. * p.flutter))
        .child(sheet(&MIDDLE, -2. * p.flutter, 4. * p.flutter))
        .child(sheet(&HEAD, 0., 0.))
        .child(eyes)
        .child(sheet(&STARS, 0., 0.).opacity(p.sparkle))
}

#[cfg(test)]
mod tests {
    use super::{BASE, EYES, HAPPY, HEAD, MIDDLE, OOPS, STARS, watch};

    #[test]
    fn all_paper_layers_share_the_same_artboard() {
        for sheet in [&BASE, &MIDDLE, &HEAD, &EYES, &HAPPY, &OOPS, &STARS] {
            let size = sheet.size(0);
            assert_eq!((i32::from(size.width), i32::from(size.height)), (256, 256));
        }
    }

    #[test]
    fn paper_settles_and_eyes_reopen_before_the_next_beat() {
        assert_eq!(watch(0.5).flutter, 1.);
        assert_eq!(watch(0.82).lid, 0.1);
        let end = watch(1.);
        assert_eq!((end.flutter, end.glance, end.lid), (0., 0., 1.));
    }
}
