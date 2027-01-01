//! The card a link to a page opens while the pointer rests on it: what the page says it is.

use super::Desktop;
use super::preview::bar;
use gpui_kit::prelude::FluentBuilder as _;
use gpui_kit::*;
use std::io::Cursor;
use std::sync::Arc;
use std::time::{Duration, Instant};
use theme::*;
use web::card::{self, Card};

const WIDTH: f32 = 300.;
/// As wide for its height as a picture made for sharing is.
const PICTURE: f32 = 157.;
const ICON: f32 = 14.;
/// How long a page that couldn't be read is left alone, and how many are kept.
const AGAIN: Duration = Duration::from_secs(30);
const MOST: usize = 60;
const BEAT: Duration = Duration::from_millis(1400);
const COME: Duration = Duration::from_millis(200);

#[derive(Clone, Default)]
pub(super) enum Picture {
    #[default]
    Waiting,
    Missing,
    Drawn(Arc<RenderImage>),
}

impl From<Option<Arc<RenderImage>>> for Picture {
    fn from(drawn: Option<Arc<RenderImage>>) -> Self {
        drawn.map_or(Self::Missing, Self::Drawn)
    }
}

#[derive(Clone)]
pub(super) enum PageSeen {
    Reading,
    Known { card: Card, image: Picture, icon: Picture },
    Unread,
}

/// What the pages links lead to said they are, the last asked last.
#[derive(Default)]
pub(super) struct Pages(Vec<(String, Instant, PageSeen)>);

impl Pages {
    /// Whether to ask the page at `url` now; it then counts as asked.
    fn ask(&mut self, url: &str, now: Instant) -> bool {
        if let Some(i) = self.0.iter().position(|(u, ..)| u == url) {
            let (_, at, seen) = &self.0[i];
            if !matches!(seen, PageSeen::Unread) || now.duration_since(*at) < AGAIN {
                return false;
            }
            self.0.remove(i);
        }
        self.0.push((url.to_string(), now, PageSeen::Reading));
        true
    }

    /// Lets go of the page asked longest ago, when there are more than are kept, and gives its pictures.
    fn let_go(&mut self) -> Vec<Arc<RenderImage>> {
        if self.0.len() <= MOST {
            return Vec::new();
        }
        let PageSeen::Known { image, icon, .. } = self.0.remove(0).2 else { return Vec::new() };
        [image, icon].into_iter().filter_map(|p| if let Picture::Drawn(p) = p { Some(p) } else { None }).collect()
    }

    fn told(&mut self, url: &str, said: Option<Card>) {
        let Some((.., seen)) = self.0.iter_mut().find(|(u, ..)| u == url) else { return };
        *seen = said.map_or(PageSeen::Unread, |card| {
            let image = if card.image.is_some() { Picture::Waiting } else { Picture::Missing };
            PageSeen::Known { card, image, icon: Picture::Waiting }
        });
    }

    fn drew(&mut self, url: &str, draw: impl FnOnce(&mut Picture, &mut Picture)) {
        if let Some((.., PageSeen::Known { image, icon, .. })) = self.0.iter_mut().find(|(u, ..)| u == url) {
            draw(image, icon);
        }
    }

    pub(super) fn seen(&self, url: &str) -> PageSeen {
        self.0.iter().find(|(u, ..)| u == url).map_or(PageSeen::Reading, |(.., seen)| seen.clone())
    }

    /// The icon of each page that has one.
    pub(super) fn icons(&self) -> impl Iterator<Item = (&String, &Arc<RenderImage>)> {
        self.0.iter().filter_map(|(url, _, seen)| match seen {
            PageSeen::Known { icon: Picture::Drawn(icon), .. } => Some((url, icon)),
            _ => None,
        })
    }
}

/// Decodes `bytes`, no larger than fills `width` by `height` on a sharp screen.
fn drawn(bytes: &[u8], width: f32, height: f32) -> Option<Arc<RenderImage>> {
    let mut read = image::ImageReader::new(Cursor::new(bytes)).with_guessed_format().ok()?;
    let mut limits = image::Limits::default();
    (limits.max_image_width, limits.max_image_height) = (Some(8192), Some(8192));
    limits.max_alloc = Some(256 << 20);
    read.limits(limits);
    let whole = read.decode().ok()?;
    let (w, h) = ((width * 2.) as u32, (height * 2.) as u32);
    let fits = whole.width() <= w || whole.height() <= h;
    let mut rgba = if fits { whole } else { whole.resize_to_fill(w, h, image::imageops::FilterType::Triangle) }.into_rgba8();
    for px in rgba.as_chunks_mut::<4>().0 {
        px.swap(0, 2);
    }
    Some(Arc::new(RenderImage::new(vec![image::Frame::new(rgba)])))
}

impl Desktop {
    /// Asks the page at `url` what it is, then for its pictures.
    pub(super) fn read_page(&mut self, url: &str, cx: &mut Context<Self>) {
        if !card::is_open(url) || !self.bots.previews.pages.ask(url, Instant::now()) {
            return;
        }
        for picture in self.bots.previews.pages.let_go() {
            cx.drop_image(picture, None);
        }
        let url = url.to_string();
        cx.spawn(async move |this, cx| {
            let of = url.clone();
            let said = cx.background_spawn(async move { card::read(&of) }).await;
            let links = said.as_ref().map(|c| (c.icon.clone(), c.image.clone()));
            let told = this.update(cx, |this, cx| {
                this.bots.previews.pages.told(&url, said);
                cx.notify();
            });
            let (Ok(()), Some((icon, image))) = (told, links) else { return };
            let icon = cx.background_spawn(async move { drawn(&card::picture(&icon)?, ICON, ICON) });
            let image = cx.background_spawn(async move { drawn(&card::picture(&image?)?, WIDTH, PICTURE) });
            let icon = icon.await.into();
            let drew = this.update(cx, |this, cx| {
                this.bots.previews.pages.drew(&url, |_, held| *held = icon);
                cx.notify();
            });
            let image = image.await.into();
            if drew.is_ok() {
                this.update(cx, |this, cx| {
                    this.bots.previews.pages.drew(&url, |held, _| *held = image);
                    cx.notify();
                })
                .ok();
            }
        })
        .detach();
    }
}

/// `content`, fading in and out while what it stands for is on its way.
fn waits(id: &'static str, still: bool, content: fn() -> Div) -> AnyElement {
    if still {
        return content().into_any_element();
    }
    let beat = move || {
        let beat = Animation::new(BEAT).repeat_synced().with_max_fps(30.);
        content().with_animation(id, beat, |d, t| d.opacity(0.7 + 0.3 * (t * std::f32::consts::TAU).cos())).into_any_element()
    };
    ui::own_view(id, beat).into_any_element()
}

fn place() -> Div {
    div().w_full().h(px(PICTURE)).bg(FILL_3)
}

fn words() -> Div {
    div().flex().flex_col().child(bar(200., 18.)).child(bar(260., 17.)).child(bar(170., 17.))
}

pub(super) fn icon_of(drawn: Arc<RenderImage>, size: f32) -> Img {
    img(ImageSource::Render(drawn)).flex_none().size(px(size)).rounded(px(3.)).object_fit(ObjectFit::Cover)
}

/// The card of the page at `url`. While it is read it is as tall as one with a picture, so that most don't grow.
pub(super) fn card(url: &str, seen: &PageSeen, still: bool) -> Stateful<Div> {
    let title = |text: &str| {
        div().text_size(px(13.5)).line_height(px(18.)).font_weight(FontWeight::MEDIUM).text_color(TEXT).line_clamp(2).text_ellipsis().child(text.to_string())
    };
    let about = |text: &str| div().text_size(px(12.5)).line_height(px(17.)).text_color(TEXT_3).line_clamp(3).text_ellipsis().child(text.to_string());
    let host = web::host(url);
    let (picture, said, mark) = match seen {
        PageSeen::Reading => (Some(waits("page-picture", still, place)), waits("page-words", still, words), None),
        PageSeen::Unread => (None, div().child(title(host)).child(about(i18n::t("Couldn't read this page"))).into_any_element(), None),
        PageSeen::Known { card, image, icon } => {
            let picture = match image {
                Picture::Waiting => Some(waits("page-picture", still, place)),
                Picture::Missing => None,
                Picture::Drawn(image) => {
                    let image = img(ImageSource::Render(image.clone())).size_full().object_fit(ObjectFit::Cover);
                    let come = Animation::new(COME).with_easing(ui::ease::cubic_bezier(0.23, 1., 0.32, 1.));
                    Some(place().child(image.with_animation("page-picture-in", come, |d, t| d.opacity(t))).into_any_element())
                }
            };
            let said = div().child(title(&card.title)).when(!card.about.is_empty(), |d| d.child(about(&card.about)));
            let mark = if let Picture::Drawn(icon) = icon { Some(icon_of(icon.clone(), ICON).into_any_element()) } else { None };
            (picture, said.into_any_element(), mark)
        }
    };
    let foot = div()
        .flex()
        .items_center()
        .gap(px(6.))
        .text_size(px(12.))
        .line_height(px(16.))
        .text_color(TEXT_3)
        .child(mark.unwrap_or_else(|| icon("globe", ICON, TEXT_3).into_any_element()))
        .child(div().flex_1().min_w_0().truncate().child(host.to_string()))
        .child(icon("arrow-up-right", 13., TEXT_3));
    ui::pop(div().id("page-card"))
        .w(px(WIDTH))
        .overflow_hidden()
        .cursor_pointer()
        .children(picture)
        .child(div().p(px(12.)).flex().flex_col().gap(px(10.)).child(said).child(foot))
}

#[cfg(test)]
mod tests {
    use super::{AGAIN, Card, MOST, PageSeen, Pages, Picture, drawn};
    use std::io::Cursor;
    use std::time::Instant;

    fn png(w: u32, h: u32) -> Vec<u8> {
        let mut bytes = Cursor::new(Vec::new());
        image::RgbaImage::from_pixel(w, h, image::Rgba([255, 0, 0, 255])).write_to(&mut bytes, image::ImageFormat::Png).unwrap();
        bytes.into_inner()
    }

    #[test]
    fn a_page_is_asked_once_and_again_only_some_time_after_it_failed() {
        let (mut p, t) = (Pages::default(), Instant::now());
        assert!(p.ask("a", t) && !p.ask("a", t + AGAIN), "it still waits");
        p.told("a", None);
        assert!(matches!(p.seen("a"), PageSeen::Unread));
        assert!(!p.ask("a", t + AGAIN / 2) && p.ask("a", t + AGAIN));
        p.told("a", Some(Card::default()));
        assert!(!p.ask("a", t + AGAIN * 9));
    }

    #[test]
    fn a_picture_is_waited_for_only_where_the_page_names_one() {
        let (mut p, t) = (Pages::default(), Instant::now());
        for (url, image) in [("a", None), ("b", Some("https://b.dev/i.png".to_string()))] {
            p.ask(url, t);
            p.told(url, Some(Card { image, ..Card::default() }));
        }
        assert!(matches!(p.seen("a"), PageSeen::Known { image: Picture::Missing, .. }));
        assert!(matches!(p.seen("b"), PageSeen::Known { image: Picture::Waiting, .. }));
        p.drew("b", |_, icon| *icon = drawn(&png(4, 4), 14., 14.).into());
        assert_eq!(p.icons().map(|(url, _)| url.as_str()).collect::<Vec<_>>(), ["b"]);
    }

    #[test]
    fn the_page_asked_longest_ago_makes_room() {
        let (mut p, t) = (Pages::default(), Instant::now());
        (0..MOST).for_each(|i| _ = p.ask(&i.to_string(), t));
        p.told("0", Some(Card::default()));
        p.drew("0", |_, icon| *icon = drawn(&png(4, 4), 14., 14.).into());
        assert!(p.let_go().is_empty() && p.ask("last", t));
        assert_eq!(p.let_go().len(), 1, "its pictures are given back, to be freed");
        assert!(p.ask("0", t) && !p.ask("2", t));
    }

    #[test]
    fn a_large_picture_is_drawn_no_larger_than_its_place_and_what_is_none_is_not() {
        let size = |bytes: &[u8]| drawn(bytes, 300., 157.).map(|i| (i.size(0).width.0, i.size(0).height.0));
        assert_eq!(size(&png(1200, 1200)), Some((600, 314)));
        assert_eq!(size(&png(64, 64)), Some((64, 64)));
        assert_eq!(size(b"<svg/>"), None);
    }
}
