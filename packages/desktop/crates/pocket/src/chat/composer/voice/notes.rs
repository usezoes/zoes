//! What a dictation says while its words can't show yet, and the cards it leaves over the box.
use super::{Phase, Target, clock_label};
use crate::chat::composer::{ComposerState, above};
use crate::composer::menu_list;
use crate::speech::{counted, guess, moving};
use dictation::packs::{LANGS, name, tagged};
use gpui_kit::prelude::FluentBuilder as _;
use gpui_kit::*;
use i18n::{t, tf};
use std::rc::Rc;
use theme::*;

type Host = Entity<ComposerState>;

fn act(id: &'static str, label: &str, press: impl Fn(&mut ComposerState, &mut Window, &mut Context<ComposerState>) + 'static, host: &Host) -> Stateful<Div> {
    let host = host.clone();
    div()
        .id(id)
        .h(px(24.))
        .px(px(7.))
        .flex_none()
        .flex()
        .items_center()
        .gap(px(4.))
        .rounded(px(7.))
        .cursor_pointer()
        .hover(|s| s.bg(FILL_3))
        .active(|s| s.bg(FILL_4))
        .text_color(TEXT)
        .font_weight(FontWeight::MEDIUM)
        .whitespace_nowrap()
        .child(label.to_string())
        .on_click(move |_, window, cx| host.update(cx, |this, cx| press(this, window, cx)))
}

type Pick = Rc<dyn Fn(&mut ComposerState, &'static str, &mut Window, &mut Context<ComposerState>)>;

/// The languages to pick from: this computer's own and English first, then every other by name.
fn choices(own: Vec<&'static str>) -> Vec<&'static str> {
    let mut first = own;
    first.push("en");
    let mut langs: Vec<&'static str> = Vec::new();
    for lang in first.into_iter().chain(LANGS.map(|(code, _)| code)) {
        if !langs.contains(&lang) {
            langs.push(lang);
        }
    }
    langs
}

/// `label` opening the menu of languages, with `chosen` ticked.
fn chooser(id: &'static str, label: &str, chosen: &'static str, host: &Host, open: bool, pick: Pick) -> Div {
    let toggle = host.clone();
    let trigger = ui::popover_trigger(act(id, label, |_, _, _| {}, host).child(icon("chevron-down", 11., TEXT_3)), open, move |_, _, cx| {
        toggle.update(cx, |this, cx| {
            this.mic.choosing = true;
            cx.notify();
        });
    });
    let menu = open.then(|| {
        let own = std::iter::once(guess()).chain(i18n::system_tags().iter().filter_map(|tag| tagged(tag))).collect();
        let rows = choices(own).into_iter().map(|lang| {
            let (host, pick) = (host.clone(), pick.clone());
            ui::menu_pick_text(SharedString::from(format!("voice-lang:{lang}")), t(name(lang)), lang == chosen)
                .flex_none()
                .on_click(move |_, window, cx| host.update(cx, |this, cx| pick(this, lang, window, cx)))
        });
        let shut = host.clone();
        let menu = menu_list("voice-langs", "Language you speak", 220., rows).occlude().on_mouse_down_out(move |_, _, cx| {
            shut.update(cx, |this, cx| {
                this.mic.choosing = false;
                cx.notify();
            })
        });
        above(ui::menu_in("voice-langs-in", menu))
    });
    div().relative().flex_none().child(trigger).children(menu)
}

fn resume(host: &Host) -> Stateful<Div> {
    act("voice-resume", t("Resume"), |this, _, cx| this.mic.speech.update(cx, |s, cx| s.resume(cx)), host)
}

/// The line in the box under what is typed.
pub(crate) fn hint(host: &Host, c: &ComposerState, target: &Target, cx: &App) -> Option<Div> {
    let speech = c.mic.speech.read(cx);
    let line = div().flex().flex_wrap().items_center().gap_x(px(6.)).text_size(px(12.5)).line_height(px(24.)).text_color(TEXT_3);
    if let Phase::Asking { target: of, lang } = &c.voice.phase {
        if of != target {
            return None;
        }
        let here = t(channel::this_machine!(lower));
        let text = if *lang == "en" {
            tf("{}, kept on {}. Start now, it catches up.", &[t(name(lang)), here])
        } else {
            tf("{} and English, kept on {}. Start now, it catches up.", &[t(name(lang)), here])
        };
        let of = of.clone();
        let pick: Pick = Rc::new(move |this, lang, _, cx| {
            this.voice.ask(of.clone(), lang);
            this.mic.choosing = false;
            cx.notify();
        });
        return Some(line.child(text).child(chooser("voice-change", t("Change"), lang, host, c.mic.choosing, pick)));
    }
    let lang = speech.awaited()?;
    let stopped = speech.shelf().stopped().is_some();
    if !c.voice.owns(target) {
        return (stopped && c.voice.free()).then(|| line.child(t("Dictation stopped downloading.").to_string()).child(resume(host)));
    }
    let held = matches!(c.voice.phase, Phase::Finishing { .. });
    let of = target.clone();
    let discard = held.then(|| act("voice-discard", t("Discard"), move |this, window, cx| _ = this.cancel_dictation(&of, window, cx), host));
    if stopped {
        let text = if held { "The download stopped. Your recording is kept." } else { "The download stopped. Keep talking, nothing is lost." };
        return Some(line.child(t(text).to_string()).child(resume(host)).children(discard));
    }
    let text = if held { "Your words appear here when {} is ready" } else { "Listening. Words appear when {} is ready" };
    Some(line.child(tf(text, &[t(name(lang))])).child("\u{b7}").child(moving("voice-coming", speech.shelf().gauge(lang), counted)).children(discard))
}

/// Folds a mic that asks when a press lands outside the box it is in.
pub(crate) fn folds<E: InteractiveElement>(the_box: E, host: &Host, c: &ComposerState, target: &Target) -> E {
    if !matches!(&c.voice.phase, Phase::Asking { target: of, .. } if of == target) {
        return the_box;
    }
    let (host, target) = (host.clone(), target.clone());
    the_box.on_mouse_down_out(move |_, _, cx| {
        host.update(cx, |this, cx| {
            // The menu of languages hangs outside the box and shuts itself.
            if !this.mic.choosing && this.voice.fold(&target) {
                cx.notify();
            }
        })
    })
}

/// `input` over its `hint`: in the second of the two lines an empty input keeps, else on a line of its own.
pub(crate) fn hinted(input: impl IntoElement, hint: Option<Div>, empty: bool) -> Div {
    let hint = hint.map(|h| h.px(px(10.)).map(|h| if empty { h.absolute().left_0().right_0().bottom(px(6.)) } else { h.pb(px(4.)) }));
    div().relative().child(input).children(hint)
}

/// What a dictation left to answer over the box: words it couldn't write, or the language it wrote the first ones in.
pub(crate) fn card(host: &Host, c: &ComposerState, target: &Target, cx: &App) -> Option<Div> {
    let row = div().flex().items_center().gap(px(8.)).text_size(px(12.5)).text_color(TEXT_3);
    let title = |text: String| div().flex_none().font_weight(FontWeight::SEMIBOLD).text_color(TEXT).child(text);
    let rest = |text: String| div().flex_1().min_w_0().truncate().child(text);
    if let Some(elapsed) = c.voice.failed(target) {
        let (of, again) = (target.clone(), target.clone());
        return Some(
            row.child(icon("warning", 14., DANGER))
                .child(title(t("Couldn\u{2019}t write that down").into()))
                .child(rest(tf("Your {} recording is kept", &[&clock_label(elapsed)])))
                .child(act("voice-drop", t("Discard"), move |this, _, cx| this.drop_kept(&of, cx), host))
                .child(act("voice-retry", t("Try again"), move |this, window, cx| this.retry_take(&again, window, cx), host)),
        );
    }
    let said_card = c.mic.said.as_ref().filter(|s| s.target == *target && c.still_said(target, cx))?;
    let speech = c.mic.speech.read(cx);
    let Some(again) = &said_card.again else {
        let pick: Pick = Rc::new(|this, lang, window, cx| this.spoke(lang, window, cx));
        let shut = host.clone();
        return Some(
            row.child(icon("mic", 14., TEXT_3))
                .child(title(tf("Written as {}", &[t(name(said_card.lang))])))
                .child(div().flex_1())
                .child(chooser("voice-other", t("I spoke another language"), said_card.lang, host, c.mic.choosing, pick))
                .child(ui::icon_button_sized("voice-said-close", "x", 24., TEXT_3).on_click(move |_, _, cx| {
                    shut.update(cx, |this, cx| {
                        this.mic.said = None;
                        cx.notify();
                    })
                })),
        );
    };
    let coming = !speech.shelf().ready(again.lang);
    let stopped = coming && speech.shelf().stopped().is_some();
    let text = if stopped { "The {} download stopped" } else { "Writing it again in {}" };
    Some(
        row.child(icon("mic", 14., TEXT_3))
            .child(title(tf(text, &[t(name(again.lang))])))
            .when(coming, |d| d.child(moving("voice-again", speech.shelf().gauge(again.lang), counted)))
            .child(div().flex_1())
            .when(stopped, |d| d.child(resume(host)))
            .child(act("voice-again-cancel", t("Cancel"), |this, _, cx| this.keep_as_written(cx), host)),
    )
}

#[cfg(test)]
mod tests {
    use super::{LANGS, choices};

    #[test]
    fn a_computers_own_languages_and_english_lead_the_menu_once() {
        let langs = choices(vec!["vi", "en"]);
        assert_eq!(langs[..3], ["vi", "en", "af"]);
        assert_eq!(langs.len(), LANGS.len());
        assert_eq!(langs.iter().filter(|l| **l == "vi").count(), 1);
    }
}
