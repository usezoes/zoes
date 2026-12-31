use super::catalog::Setting;
use super::dropdown::{dropdown, picks};
use super::{Section, Settings, action, card, footnote, row};
use crate::speech::{counted, guess, megabytes, moving};
use dictation::packs::{LANGS, known, name};
use dictation::shelf::{Gauge, State};
use gpui_kit::*;
use i18n::{t, tf};
use theme::*;

pub(super) const ROWS: &[Setting] = &[
    Setting::custom("dictation-languages", "Languages", "Languages", |d, _, cx| d.dictation_languages(cx)).bare(),
    Setting::custom("dictation-speak", "Speech", "Language you speak", |d, _, cx| d.dictation_speak(cx)),
];

fn track(d: Div, gauge: &Gauge) -> Div {
    let bar = div().w(px(72.)).h(px(4.)).rounded(px(2.)).bg(FILL_3).child(div().h_full().w(relative(gauge.part())).rounded(px(2.)).bg(ACCENT));
    counted(d.flex().items_center().gap(px(10.)).text_size(px(12.)).text_color(TEXT_3).child(bar), gauge)
}

fn menu_button(id: &'static str, label: &str) -> Stateful<Div> {
    action(id, div().flex().items_center().gap(px(5.)).child(label.to_string()).child(icon("chevron-down", 11., TEXT_3)))
}

impl Settings {
    pub(super) fn dictation_settings(&mut self, cx: &mut Context<Self>) -> Div {
        let several = self.speech.read(cx).shelf().langs().len() > 1;
        let foot = footnote(tf(
            "Speech is turned into text on {} and never sent anywhere. It works in sessions on your other machines too, with nothing to install there.",
            &[t(channel::this_machine!(lower))],
        ));
        let languages = self.setting_group(Section::Dictation, "Languages", cx);
        let speech = several.then(|| self.setting_group(Section::Dictation, "Speech", cx)).flatten();
        div().flex().flex_col().gap(px(22.)).children(languages).child(foot).children(speech)
    }

    fn dictation_languages(&mut self, cx: &mut Context<Self>) -> Div {
        let langs = self.speech.read(cx).shelf().langs().to_vec();
        let mut rows: Vec<Div> = langs.iter().map(|lang| self.dictation_language(lang, cx)).collect();
        if langs.is_empty() {
            let lang = guess();
            let label = if lang == "en" { t(name(lang)).to_string() } else { tf("{} and English", &[t(name(lang))]) };
            let cost = self.speech.read(cx).first_cost(lang);
            let hint = tf("{} MB download", &[&megabytes(cost).to_string()]);
            let get = action("dictation-download", t("Download")).on_click(cx.listener(move |this, _: &ClickEvent, _, cx| {
                this.speech.update(cx, |s, cx| s.start(lang, cx));
            }));
            rows.push(row(label, Some(&hint), get));
        }
        let more = LANGS.iter().filter(|(lang, _)| !langs.contains(lang)).map(|(lang, name)| (lang.to_string(), t(name).to_string())).collect();
        let add = dropdown(
            "dictation-add",
            menu_button("dictation-add", t("Add")),
            langs.clone(),
            move || picks(more),
            "",
            self,
            |this, lang, cx| {
                if let Some(lang) = known(&lang) {
                    this.speech.update(cx, |s, cx| s.add(lang, false, cx));
                }
            },
            cx,
        );
        rows.push(row(t("Another language"), None, add));
        card(rows)
    }

    fn dictation_language(&self, lang: &'static str, cx: &mut Context<Self>) -> Div {
        let speech = self.speech.read(cx);
        let (state, gauge) = (speech.shelf().state(lang), speech.shelf().gauge(lang));
        let hint = match state {
            State::Ready if gauge.total > 0 => tf("{} MB on {}", &[&megabytes(gauge.total).to_string(), t(channel::this_machine!(lower))]),
            State::Ready => tf("On {}", &[t(channel::this_machine!(lower))]),
            State::Waiting | State::Missing => t("Next to download").into(),
            State::Getting => t("Downloading").into(),
            State::Stopped => tf("The download stopped: {}", &[speech.shelf().stopped().unwrap_or_default()]),
        };
        let remove = action(SharedString::from(format!("dictation-remove:{lang}")), t(if speech.shelf().ready(lang) { "Remove" } else { "Cancel" }))
            .on_click(cx.listener(move |this, _: &ClickEvent, _, cx| this.speech.update(cx, |s, cx| s.remove(lang, cx))));
        let resume = (state == State::Stopped).then(|| {
            action(SharedString::from(format!("dictation-resume:{lang}")), t("Resume"))
                .on_click(cx.listener(|this, _: &ClickEvent, _, cx| this.speech.update(cx, |s, cx| s.resume(cx))))
        });
        let progress = (state == State::Getting).then(|| moving("dictation-progress", gauge, track));
        row(t(name(lang)).to_string(), Some(&hint), div().flex().items_center().gap(px(8.)).children(progress).children(resume).child(remove))
    }

    fn dictation_speak(&mut self, cx: &mut Context<Self>) -> Div {
        let speech = self.speech.read(cx);
        let (langs, speak) = (speech.shelf().langs().to_vec(), speech.speak());
        let options =
            std::iter::once((String::new(), t("Automatic").to_string())).chain(langs.iter().map(|l| (l.to_string(), t(name(l)).to_string()))).collect();
        let pick = dropdown(
            "dictation-speak",
            menu_button("dictation-speak", speak.map_or(t("Automatic"), |lang| t(name(lang)))),
            langs,
            move || picks(options),
            speak.unwrap_or_default(),
            self,
            |this, lang, cx| this.speech.update(cx, |s, cx| s.set_speak(known(&lang), cx)),
            cx,
        );
        row(t("Language you speak"), Some("Automatic picks one language for each dictation, by its sound"), pick)
    }
}
