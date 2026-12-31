//! What `Window::prompt` shows on Linux, which has no alert of its own: the app's icon over the question and its answers, as
//! macOS lays one out.

use crate::app_icon;
use crate::desktop::Desktop;
use crate::desktop::chrome::Overlay;
use crate::modals::entrance;
use gpui_kit::component::{Root, window_paddings};
use gpui_kit::*;
use std::time::Duration;
use theme::*;
use ui::Variant;

const WIDTH: f32 = 280.;
const PAD: f32 = 16.;
/// Rounder than the app's sheets, to follow the pill buttons in its corners.
const RADIUS: f32 = 24.;
const ICON: f32 = 80.;
/// The empty margin the artwork leaves round the icon, which would otherwise read as uneven padding.
const ICON_MARGIN: f32 = ICON * 100. / 1024.;

struct Alert {
    level: PromptLevel,
    message: SharedString,
    detail: Option<SharedString>,
    answers: Vec<PromptButton>,
    focus: FocusHandle,
}

impl EventEmitter<PromptResponse> for Alert {}

impl Focusable for Alert {
    fn focus_handle(&self, _: &App) -> FocusHandle {
        self.focus.clone()
    }
}

pub(crate) fn init(cx: &mut App) {
    cx.set_prompt_builder(|level, message, detail, answers, handle, window, cx| {
        let alert = cx.new(|cx| Alert {
            level,
            message: message.to_string().into(),
            detail: detail.map(|d| d.to_string().into()),
            answers: answers.to_vec(),
            focus: cx.focus_handle(),
        });
        handle.with_view(alert, window, cx)
    });
}

/// The answer `key` gives: Escape cancels, and Enter takes the action unless it is a dangerous one.
fn answered(key: &Keystroke, level: PromptLevel, answers: &[PromptButton]) -> Option<usize> {
    match key.key.as_str() {
        _ if key.modifiers.modified() => None,
        "enter" => answers.iter().position(|a| variant(level, a) == Variant::Primary),
        "escape" => answers.iter().position(PromptButton::is_cancel),
        _ => None,
    }
}

fn variant(level: PromptLevel, answer: &PromptButton) -> Variant {
    match (answer, level) {
        (PromptButton::Ok(_), PromptLevel::Info) => Variant::Primary,
        (PromptButton::Ok(_), PromptLevel::Warning | PromptLevel::Critical) => Variant::Danger,
        _ => Variant::Secondary,
    }
}

impl Render for Alert {
    fn render(&mut self, window: &mut Window, cx: &mut Context<Self>) -> impl IntoElement {
        let desktop = window.root::<Root>().flatten().and_then(|root| root.read(cx).view().clone().downcast::<Desktop>().ok());
        let icon = desktop.map(|d| d.read(cx).store.appearance.app_icon).unwrap_or_default();
        // The answers come first to last, and the first belongs at the far end.
        let buttons = self.answers.iter().enumerate().rev().map(|(i, answer)| {
            ui::button(("alert-answer", i), variant(self.level, answer), None, answer.label().clone())
                .flex_1()
                .justify_center()
                .on_click(cx.listener(move |_, _: &ClickEvent, _, cx| cx.emit(PromptResponse(i))))
        });
        let card = ui::sheet(div())
            .w(px(WIDTH))
            .p(px(PAD))
            .rounded(px(RADIUS))
            .flex()
            .flex_col()
            .items_center()
            .text_center()
            .child(div().mt(px(6. - ICON_MARGIN)).child(app_icon::small_image(icon, ICON)))
            .child(div().mt(px(12. - ICON_MARGIN)).text_size(px(14.)).line_height(px(20.)).font_weight(FontWeight::SEMIBOLD).child(self.message.clone()))
            .children(self.detail.clone().map(|d| div().mt(px(4.)).text_size(px(13.)).line_height(px(18.)).text_color(TEXT_2).child(d)))
            .child(div().mt(px(18.)).w_full().flex().gap(px(8.)).children(buttons));
        let inset = window_paddings(window);
        let (ms, rise) = entrance(Overlay::Confirm, cx.reduce_motion()).unwrap_or_default();
        let enter = Animation::new(Duration::from_millis(ms)).with_easing(ease_out_quint());
        let scrim = ui::scrim("alert-scrim").with_animation("alert-scrim-in", enter.clone(), |d, t| d.opacity(t));
        let card = card.with_animation("alert-in", enter, move |d, t| d.opacity(t).mt(px(rise * (1. - t))));
        div()
            .size_full()
            .pt(inset.top)
            .pr(inset.right)
            .pb(inset.bottom)
            .pl(inset.left)
            .font_family(ui_font())
            .text_color(TEXT)
            .cursor_default()
            .track_focus(&self.focus)
            .on_key_down(cx.listener(|this, e: &KeyDownEvent, _, cx| {
                if let Some(i) = answered(&e.keystroke, this.level, &this.answers) {
                    cx.stop_propagation();
                    cx.emit(PromptResponse(i));
                }
            }))
            .child(div().relative().size_full().flex().items_center().justify_center().child(scrim).child(card))
    }
}

#[cfg(test)]
mod tests {
    use super::answered;
    use gpui_kit::{Keystroke, PromptButton, PromptLevel};

    #[test]
    fn enter_takes_the_action_and_escape_cancels_wherever_they_sit() {
        let (ok, cancel) = (PromptButton::ok("Quit"), PromptButton::cancel("Cancel"));
        let press = |key: &'static str, answers: &[PromptButton]| answered(&Keystroke::parse(key).unwrap(), PromptLevel::Info, answers);
        assert_eq!((press("enter", &[ok.clone(), cancel.clone()]), press("escape", &[ok.clone(), cancel.clone()])), (Some(0), Some(1)));
        assert_eq!((press("enter", &[cancel.clone(), ok.clone()]), press("escape", &[cancel, ok.clone()])), (Some(1), Some(0)));
        assert_eq!((press("ctrl-enter", std::slice::from_ref(&ok)), press("space", &[ok])), (None, None));
    }

    #[test]
    fn enter_leaves_a_dangerous_action_to_a_click() {
        let answers = [PromptButton::ok("Delete it"), PromptButton::cancel("Cancel")];
        let press = |key: &'static str| answered(&Keystroke::parse(key).unwrap(), PromptLevel::Warning, &answers);
        assert_eq!((press("enter"), press("escape")), (None, Some(1)));
    }
}
