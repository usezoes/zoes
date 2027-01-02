//! The mic beside Send, by what a press on it would do: dictate, ask for a download first, or end the dictation.
use super::{Clock, Pill, Show, Target, clock_label};
use crate::chat::composer::send_button::stop_square;
use crate::chat::composer::{ComposerState, fade_in};
use crate::settings::monitor::chart::donut;
use crate::speech::{megabytes, moving};
use dictation::shelf::Gauge;
use gpui_kit::component::tooltip::Tooltip;
use gpui_kit::prelude::FluentBuilder as _;
use gpui_kit::*;
use i18n::{t, tf};
use std::sync::LazyLock;
use std::time::{Duration, Instant};
use theme::*;

/// How wide the mic is in a box with room for it.
pub(crate) const SIZE: f32 = 32.;

impl Pill {
    /// Names the view that draws it, which keeps the first content it was given.
    fn key(self, still: bool) -> usize {
        let clock = match self.clock {
            Clock::Running(_) => 0,
            Clock::Stopped(at) => 1 + at.as_millis() as usize,
        };
        clock * 2 + usize::from(still)
    }
}

/// Each bar's period and how far into it the bar starts, in seconds.
const BARS: [(f32, f32); 5] = [(0.74, 0.), (0.58, 0.17), (0.87, 0.32), (0.68, 0.46), (0.74, 0.61)];
const LIVELY: [(f32, f32); 5] = [(0., 1.), (0.32, 3.8), (0.68, 1.6), (0.82, 2.3), (1., 1.)];
const QUIET: [(f32, f32); 3] = [(0., 1.), (0.5, 1.32), (1., 1.)];
const BAR_REST: f32 = 3.;

/// How many times its resting height bar `bar` stands `secs` into the dance.
fn bar_scale(bar: usize, secs: f32, lively: bool) -> f32 {
    let (period, lead) = BARS[bar];
    let at = ((secs + lead) / period).fract();
    let keys: &[(f32, f32)] = if lively { &LIVELY } else { &QUIET };
    let i = keys.windows(2).position(|w| at <= w[1].0).unwrap_or(0);
    let ((from_at, from), (to_at, to)) = (keys[i], keys[i + 1]);
    let k = (at - from_at) / (to_at - from_at);
    from + (to - from) * k * k * (3. - 2. * k)
}

static DANCE_BEGAN: LazyLock<Instant> = LazyLock::new(Instant::now);

fn ink() -> Hsla {
    rgb(if is_dark() { 0xf4f4f4 } else { 0x222222 }).into()
}

fn meter(lively: bool, still: bool) -> Div {
    let secs = DANCE_BEGAN.elapsed().as_secs_f32();
    div().h(px(16.)).flex().items_center().gap(px(2.)).opacity(0.68).children((0..BARS.len()).map(|bar| {
        let scale = if still { 1. } else { bar_scale(bar, secs, lively) };
        div().w(px(2.)).h(px(BAR_REST * scale)).rounded(px(2.)).bg(ink())
    }))
}

fn timer(clock: Clock) -> Div {
    let at = match clock {
        Clock::Running(since) => since.elapsed(),
        Clock::Stopped(at) => at,
    };
    let digits = FontFeatures::new([(FontFeatureTag::expect_valid(*b"tnum"), 1)]);
    div().text_size(px(15.)).line_height(relative(1.)).font_features(digits).child(clock_label(at))
}

fn content(pill: Pill, still: bool) -> AnyElement {
    div()
        .flex()
        .items_center()
        .gap(px(6.))
        .text_color(ink())
        .child(stop_square(ink()))
        .child(div().flex().items_center().gap(px(6.)).with_animation(
            "voice-pill",
            Animation::new(Duration::from_secs(1)).repeat_synced().with_max_fps(30.),
            move |d, _| d.child(timer(pill.clock)).child(meter(pill.lively, still)),
        ))
        .into_any_element()
}

type Press = Box<dyn Fn(&ClickEvent, &mut Window, &mut App)>;

fn round(id: ElementId, side: f32, tip: String, press: Press) -> Stateful<Div> {
    div()
        .id(id)
        .size(px(side))
        .relative()
        .flex_none()
        .flex()
        .items_center()
        .justify_center()
        .rounded_full()
        .bg(FILL_2)
        .cursor_pointer()
        .hover(|s| s.bg(SEPARATOR_STRONG))
        .active(|s| s.bg(FILL_4))
        .tooltip(move |window, cx| Tooltip::new(tip.clone()).build(window, cx))
        .on_click(press)
}

fn pill(id: ElementId, pill: Pill, still: bool, press: impl Fn(&ClickEvent, &mut Window, &mut App) + 'static) -> Stateful<Div> {
    let (rest, hover) = if is_dark() { (0x303030, 0x383838) } else { (0xebebeb, 0xdedede) };
    div()
        .id(id)
        .h(px(28.))
        .px(px(10.))
        .flex_none()
        .flex()
        .items_center()
        .rounded(px(14.))
        .bg(rgb(rest))
        .cursor_pointer()
        .hover(move |s| s.bg(rgb(hover)))
        .tooltip(|window, cx| Tooltip::new(t("Stop and edit · ⏎")).build(window, cx))
        .on_click(press)
        .child(ui::own_view(("voice-pill", pill.key(still)), move || content(pill, still)))
}

fn ring(d: Div, side: f32, gauge: &Gauge, color: Token) -> Div {
    let part = gauge.part();
    d.size(px(side)).child(donut(vec![(part, color.into()), (1. - part, transparent_black())], transparent_black(), 2.))
}

/// `voice` is `host`'s own, passed in because the chat box draws this while `host` is being updated. The mic is `side` wide.
pub(crate) fn control(host: &Entity<ComposerState>, c: &ComposerState, target: Target, id: ElementId, side: f32, still: bool, cx: &App) -> Option<AnyElement> {
    let speech = c.mic.speech.read(cx);
    let glyph_side = if side < SIZE { 16. } else { 18. };
    let (begin, of) = (host.clone(), target.clone());
    let press: Press = Box::new(move |_, window, cx| begin.update(cx, |this, cx| this.press_mic(of.clone(), window, cx)));
    match c.voice.show(&target) {
        Show::Hidden => None,
        Show::Ask(lang) => {
            let host = host.clone();
            let label = tf("Start talking \u{b7} {} MB", &[&megabytes(speech.first_cost(lang)).to_string()]);
            let button = div()
                .id(id)
                .h(px(side))
                .pl(px(9.))
                .pr(px(13.))
                .flex_none()
                .flex()
                .items_center()
                .gap(px(6.))
                .rounded_full()
                .bg(TEXT)
                .text_color(ON_TEXT)
                .text_size(px(13.))
                .font_weight(FontWeight::MEDIUM)
                .whitespace_nowrap()
                .cursor_pointer()
                .hover(|s| s.opacity(0.9))
                .active(|s| s.opacity(0.8))
                .child(icon("mic", 16., ON_TEXT))
                .child(label)
                .on_click(move |_, window, cx| host.update(cx, |this, cx| this.start_talking(target.clone(), lang, window, cx)));
            Some(fade_in("voice-ask-in".into(), button).into_any_element())
        }
        Show::Pill(shown) => {
            let end = host.clone();
            Some(
                pill(id, shown, still, move |_, window, cx| {
                    end.update(cx, |this, cx| {
                        this.focus_target(&target, window, cx);
                        this.stop_dictation(&target, window, cx);
                    })
                })
                .into_any_element(),
            )
        }
        Show::Mic => {
            let Some(lang) = speech.awaited() else {
                let unasked = speech.writes().is_empty();
                let tip = if unasked {
                    let cost = speech.first_cost(crate::speech::guess());
                    tf("Dictate \u{b7} {} MB download first", &[&megabytes(cost).to_string()])
                } else {
                    t("Dictate").into()
                };
                let glyph = if c.mic.came { "check" } else { "mic" };
                return Some(round(id, side, tip, press).child(icon(glyph, glyph_side, TEXT)).into_any_element());
            };
            let gauge = speech.shelf().gauge(lang);
            let stopped = speech.shelf().stopped().is_some();
            let cancel = c.mic.speech.clone();
            let tip = if stopped { t("Dictate and resume the download").into() } else { tf("Dictate while {} downloads", &[t(dictation::packs::name(lang))]) };
            let mic = round(id, side, tip, press)
                .child(moving(if stopped { "voice-ring-stopped" } else { "voice-ring" }, gauge.clone(), move |d, g| {
                    ring(d, side, g, if stopped { DANGER } else { ACCENT })
                }))
                .child(div().absolute().inset_0().flex().items_center().justify_center().child(icon("mic", glyph_side, TEXT)));
            let percent = moving("voice-percent", gauge, |d, g| d.child(format!("{}%", (g.part() * 100.) as u32)));
            let row = div()
                .flex_none()
                .flex()
                .items_center()
                .pl(px(8.))
                .gap(px(4.))
                .text_size(px(12.))
                .text_color(TEXT_3)
                .when(!stopped, |d| d.child(percent))
                .child(
                    ui::icon_button_sized("voice-download-cancel", "x", 24., TEXT_3)
                        .tooltip(|window, cx| Tooltip::new(t("Stop downloading dictation")).build(window, cx))
                        .on_click(move |_, _, cx| cancel.update(cx, |s, cx| s.cancel(cx))),
                )
                .child(mic);
            Some(row.into_any_element())
        }
    }
}

#[cfg(test)]
mod tests {
    use super::{BARS, bar_scale};

    #[test]
    fn lively_bars_reach_far_above_rest_and_quiet_ones_barely_move() {
        let scales = |lively| (0..BARS.len()).flat_map(move |bar| (0..400).map(move |i| bar_scale(bar, i as f32 * 0.01, lively))).collect::<Vec<_>>();
        let (lively, quiet) = (scales(true), scales(false));
        assert!(lively.iter().all(|s| (0.9999..=3.8001).contains(s)));
        assert!(lively.iter().any(|s| *s > 3.5));
        assert!(quiet.iter().all(|s| (0.9999..=1.3201).contains(s)));
        assert!(quiet.iter().any(|s| *s > 1.3));
    }

    #[test]
    fn bars_do_not_move_in_step() {
        let heights: Vec<f32> = (0..BARS.len()).map(|bar| bar_scale(bar, 0.3, true)).collect();
        assert!(heights.windows(2).any(|w| (w[0] - w[1]).abs() > 0.1));
    }
}
