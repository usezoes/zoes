//! What a new bot starts from: nothing, a template, a folder of plain files, or a copy of another bot.

use super::Desktop;
use super::create::{Draft, clipped};
use super::dialog::{Dialog, NAME_MAX};
use super::face::Looks;
use agents::bots::{Bot, FolderBot, LeftOut, Template, Why};
use gpui_kit::prelude::FluentBuilder as _;
use gpui_kit::*;
use theme::*;

#[derive(Clone, Debug, Default, PartialEq)]
pub(super) enum Start {
    #[default]
    Empty,
    /// The id of the template.
    Template(String),
    /// The folder at this path, while its pocketd reads it.
    Reading(String),
    Folder {
        path: String,
        read: Box<FolderBot>,
    },
    /// The bot with this id, and whether its memory comes along.
    Copy {
        of: String,
        memory: bool,
    },
}

impl Start {
    /// Whether the sheet asks for the bot's soul.
    pub(super) fn has_soul(&self) -> bool {
        matches!(self, Self::Template(_) | Self::Folder { .. })
    }
}

/// `soul` without the title it opens with, and the title when that names the bot.
fn titled(soul: &str) -> (Option<&str>, &str) {
    let soul = soul.trim();
    let Some(rest) = soul.strip_prefix("# ") else { return (None, soul) };
    let (title, body) = rest.split_once('\n').unwrap_or((rest, ""));
    let title = title.trim();
    let is_file = ["soul", "agents"].iter().any(|w| title.to_lowercase().contains(w));
    (Some(title).filter(|t| !t.is_empty() && !is_file), body.trim())
}

/// What `read`, from the folder at `path`, has the sheet open with: a name and a soul.
fn opens_with(path: &str, read: &FolderBot) -> (String, String) {
    let (title, soul) = titled(&read.soul);
    let folder = path.trim_end_matches('/').rsplit('/').next().unwrap_or_default();
    (clipped(title.unwrap_or(folder)), soul.to_string())
}

/// Whether the user typed `name` where the sheet had put `was`.
fn typed_over(name: &str, was: &str) -> bool {
    !name.trim().is_empty() && name != was
}

/// The first of `name 2`, `name 3` and so on that none of `taken` has, with `name` cut to leave the number room.
fn next_name(name: &str, taken: &[&str]) -> String {
    let base = name.trim_end_matches(|c: char| c.is_ascii_digit());
    let base = if base.ends_with(' ') && base.len() < name.len() { base.trim_end() } else { name };
    let numbered = |n: usize| {
        let number = format!(" {n}");
        base.chars().take(NAME_MAX - number.len()).chain(number.chars()).collect::<String>()
    };
    (2..).map(numbered).find(|n| !taken.contains(&n.as_str())).unwrap_or_default()
}

/// How many things `read` remembers, in words.
fn remembers(read: &FolderBot) -> String {
    let count = |n: usize, one: &str, many: &str| if n == 1 { i18n::t(one).to_string() } else { i18n::tf(many, &[&n.to_string()]) };
    format!("{} · {}", count(read.lines, "1 memory line", "{} memory lines"), count(read.notes, "1 note", "{} notes"))
}

fn why(left: &LeftOut) -> &'static str {
    match left.why {
        Why::Link => "A link",
        Why::Big => "Too big",
        Why::Key => "Looks like a key or a password",
        Why::Long => "The soul is too long from here on",
        Why::Unread => "Not read",
    }
}

fn small(text: impl Into<SharedString>, color: Token) -> Div {
    div().text_size(px(12.)).line_height(px(17.)).text_color(color).child(text.into())
}

pub(super) fn boxed(d: Div) -> Div {
    d.rounded(px(14.)).bg(FILL_1).border(px(0.5)).border_color(SEPARATOR_STRONG)
}

/// One thing to start from, `on` once it is picked.
fn card(id: impl Into<ElementId>, on: bool) -> Stateful<Div> {
    div()
        .id(id)
        .min_w_0()
        .px(px(12.))
        .py(px(9.))
        .rounded(px(12.))
        .border(px(if on { 1.5 } else { 0.5 }))
        .border_color(if on { TEXT_3 } else { SEPARATOR_STRONG })
        .bg(FILL_1)
        .when(!on, |d| d.hover(|s| s.bg(FILL_2)))
}

/// The templates two in a row, and the folder under them when this computer's pocketd makes the bot. `on` wires a
/// card's clicks.
pub(super) fn cards(templates: &[Template], start: &Start, folders: bool, on: impl Fn(Stateful<Div>, Option<String>) -> Stateful<Div>) -> Div {
    let named = |t: &Template| {
        let picked = matches!(start, Start::Template(id) if *id == t.id);
        let name = div().truncate().text_size(px(13.5)).child(i18n::t(&t.name).to_string());
        let card = card(SharedString::from(format!("bot-template-{}", t.id)), picked).flex_1().child(name).child(small(i18n::t(&t.line).to_string(), TEXT_3));
        on(card, Some(t.id.clone()))
    };
    let rows = templates.chunks(2).map(|pair| div().flex().gap(px(8.)).children(pair.iter().map(named)));
    let folder = folders.then(|| {
        let (path, picked) = match start {
            Start::Folder { path, .. } => (Some(path.clone()), true),
            Start::Reading(path) => (Some(path.clone()), false),
            _ => (None, false),
        };
        let label = path.unwrap_or_else(|| i18n::t("From a folder…").to_string());
        let row = card("bot-from-folder", picked).flex().items_center().gap(px(8.)).child(icon("folder", 14., TEXT_2));
        on(row.child(div().flex_1().min_w_0().truncate().text_size(px(13.5)).child(label)), None)
    });
    div().flex().flex_col().gap(px(8.)).children(rows).children(folder)
}

/// What comes with `t` beside its soul.
pub(super) fn template_note(t: &Template) -> Div {
    let text = match t.automations.as_slice() {
        [one] => i18n::tf("Comes with the automation “{}”, switched off.", &[&one.name]),
        all => i18n::tf("Comes with {} automations, switched off.", &[&all.len().to_string()]),
    };
    small(text, TEXT_3)
}

/// What the bot takes from its folder and, by name, all it doesn't.
pub(super) fn folder_note(read: &FolderBot) -> Div {
    let moved = (read.moved > 0).then(|| small(i18n::tf("{} lines go to a note, as the memory has no room for them.", &[&read.moved.to_string()]), TEXT_3));
    let rows = read.left_out.iter().map(|l| {
        let name = if l.line > 0 { i18n::tf("{}, line {}", &[&l.name, &l.line.to_string()]) } else { l.name.clone() };
        div()
            .flex()
            .gap(px(12.))
            .child(small(name, TEXT_2).flex_1().min_w_0().truncate())
            .child(small(i18n::t(why(l)).to_string(), if l.why == Why::Unread { TEXT_3 } else { WAITING_TEXT }).flex_none())
    });
    let more = (read.unnamed > 0).then(|| small(i18n::tf("and {} more", &[&read.unnamed.to_string()]), TEXT_3));
    let left = (!read.left_out.is_empty()).then(|| {
        let list = div().flex().flex_col().gap(px(3.)).children(rows).children(more);
        div().pt(px(8.)).flex().flex_col().gap(px(5.)).child(small(i18n::t("Left out").to_string(), TEXT_2).font_weight(FontWeight::MEDIUM)).child(list)
    });
    boxed(div()).px(px(14.)).py(px(10.)).flex().flex_col().child(small(remembers(read), TEXT_2)).children(moved).children(left)
}

/// What comes along with a copy, and the box, wired by `on`, that has its memory come too.
pub(super) fn copy_note(memory: bool, on: impl FnOnce(Stateful<Div>) -> Stateful<Div>) -> Div {
    let tick = div()
        .id("bot-copy-memory")
        .flex()
        .items_center()
        .gap(px(9.))
        .text_size(px(13.5))
        .child(ui::checkbox(memory))
        .child(i18n::t("Copy its memory").to_string());
    let text = i18n::t("Its soul, settings and automations come along. The automations start switched off, and its chats stay behind.");
    boxed(div()).px(px(14.)).py(px(11.)).flex().flex_col().gap(px(8.)).child(on(tick)).child(small(text.to_string(), TEXT_3))
}

impl Draft {
    /// A copy of `bot`, when these are the names taken.
    fn copy_of(bot: &Bot, taken: &[&str]) -> Self {
        let looks = Looks::of(bot);
        let color = looks.colors().map(|(one, _)| one).skip_while(|one| *one != looks).nth(1).or_else(|| looks.colors().next().map(|(one, _)| one));
        let start = Start::Copy { of: bot.id.clone(), memory: false };
        let host = hosts::session::untag(&bot.id).0.map(str::to_string);
        Self { host, name: next_name(&bot.name, taken), looks: color.unwrap_or(looks), start, ..Self::after(0) }
    }
}

impl Desktop {
    pub(super) fn duplicates(&self, bot: &str) -> bool {
        self.agents.bots.templates(hosts::session::untag(bot).0.unwrap_or_default()).is_some()
    }

    pub(super) fn duplicate_bot(&mut self, bot: &str, window: &mut Window, cx: &mut Context<Self>) {
        let taken: Vec<&str> = self.agents.bots.iter().map(|b| b.name.as_str()).collect();
        let Some(draft) = self.agents.bots.get(bot).map(|b| Draft::copy_of(b, &taken)) else { return };
        self.open_bot_dialog(Dialog::New(draft), window, cx);
    }

    /// What a bot made on the computer of `d` can start from; none for a copy.
    pub(super) fn draft_templates(&self, d: &Draft) -> Vec<Template> {
        let source = d.host.as_deref().unwrap_or_default();
        self.agents.bots.templates(source).filter(|_| !matches!(d.start, Start::Copy { .. })).unwrap_or_default().to_vec()
    }

    /// Fills the sheet in from `start`. A name the user typed stays.
    fn start_from(&mut self, start: Start, name: String, soul: String, window: &mut Window, cx: &mut Context<Self>) {
        let Some(Dialog::New(d)) = &mut self.bots.dialog else { return };
        let fields = &self.bots.fields;
        let typed = typed_over(&fields.name.read(cx).value(), &d.name);
        (d.start, d.name, d.error) = (start, name.clone(), None);
        if !typed {
            fields.name.update(cx, |s, cx| s.set_value(name, window, cx));
        }
        fields.text.update(cx, |s, cx| s.set_value(soul, window, cx));
        cx.notify();
    }

    pub(super) fn pick_template(&mut self, id: &str, window: &mut Window, cx: &mut Context<Self>) {
        let Some(Dialog::New(d)) = &self.bots.dialog else { return };
        if d.start == Start::Template(id.into()) {
            return self.start_from(Start::Empty, String::new(), String::new(), window, cx);
        }
        let Some(t) = self.draft_templates(d).into_iter().find(|t| t.id == id) else { return };
        self.start_from(Start::Template(t.id), i18n::t(&t.name).to_string(), t.soul, window, cx);
    }

    /// Has the user pick a folder for the bot to start from, or lets go of the one picked.
    pub(super) fn pick_bot_folder(&mut self, window: &mut Window, cx: &mut Context<Self>) {
        if matches!(&self.bots.dialog, Some(Dialog::New(Draft { start: Start::Folder { .. }, .. }))) {
            return self.start_from(Start::Empty, String::new(), String::new(), window, cx);
        }
        let picked = cx.prompt_for_paths(PathPromptOptions { files: false, directories: true, multiple: false, prompt: None });
        cx.spawn_in(window, async move |this, cx| {
            let Ok(Ok(Some(paths))) = picked.await else { return };
            let Some(path) = paths.first().map(|p| p.to_string_lossy().into_owned()) else { return };
            this.update_in(cx, |this, window, cx| this.read_bot_folder(path, window, cx)).ok();
        })
        .detach();
    }

    pub(crate) fn read_bot_folder(&mut self, path: String, window: &mut Window, cx: &mut Context<Self>) {
        // The system's picker may outlast the sheet it was opened from.
        let takes = |d: &Draft| d.host.is_none() && !matches!(d.start, Start::Copy { .. });
        if matches!(&self.bots.dialog, Some(Dialog::New(d)) if takes(d)) {
            self.outbox.local.bot_folder(&path);
            self.start_from(Start::Reading(path), String::new(), String::new(), window, cx);
        }
    }

    pub(super) fn bot_folder_read(&mut self, path: String, read: Result<Box<FolderBot>, String>, window: &mut Window, cx: &mut Context<Self>) {
        let Some(Dialog::New(d)) = &mut self.bots.dialog else { return };
        if d.start != Start::Reading(path.clone()) {
            return;
        }
        match read {
            Ok(read) => {
                let (name, soul) = opens_with(&path, &read);
                self.start_from(Start::Folder { path, read }, name, soul, window, cx);
            }
            Err(reason) => (d.start, d.error) = (Start::Empty, Some(reason)),
        }
    }
}

#[cfg(test)]
mod tests {
    use super::{Bot, Draft, FolderBot, Looks, NAME_MAX, Start, next_name, opens_with, typed_over};

    #[test]
    fn a_folders_title_names_the_bot_unless_it_only_names_the_file() {
        let read = |soul: &str| FolderBot { soul: soul.into(), ..FolderBot::default() };
        let opens = |path: &str, soul: &str| opens_with(path, &read(soul));
        assert_eq!(opens("/b/x1", "# Scout\n\nYou help."), ("Scout".into(), "You help.".into()));
        assert_eq!(opens("/b/scout/", "# SOUL.md - who you are\nYou help."), ("scout".into(), "You help.".into()));
        assert_eq!(opens("/b/scout", "You help.\n# Later"), ("scout".into(), "You help.\n# Later".into()));
        assert_eq!(opens("/b/scout", ""), ("scout".into(), String::new()));
    }

    #[test]
    fn a_name_the_user_typed_outlives_the_one_a_template_gave() {
        assert!(typed_over("Rex", "Bug triage"));
        assert!(typed_over("Rex", ""));
        assert!(!typed_over("Bug triage", "Bug triage"));
        assert!(!typed_over(" ", "Bug triage"));
    }

    #[test]
    fn a_copy_takes_the_next_free_name_and_another_colour_and_leaves_the_memory() {
        assert_eq!(next_name("Scout", &["Scout"]), "Scout 2");
        assert_eq!(next_name("Scout 2", &["Scout", "Scout 2", "Scout 3"]), "Scout 4");
        assert_eq!(next_name("R2D2", &["R2D2"]), "R2D2 2");
        let long = "é".repeat(NAME_MAX);
        let second = next_name(&long, &[&long]);
        assert_eq!(second, format!("{} 2", "é".repeat(NAME_MAX - 2)));
        assert!(next_name(&long, &[&long, &second]).ends_with(" 3"));
        for color in Looks::nth(0).colors().map(|(one, _)| one.color()) {
            let bot = Bot { id: "devbox/b1".into(), name: "Scout".into(), color: color.into(), ..Bot::default() };
            let copy = Draft::copy_of(&bot, &["Scout"]);
            assert_ne!(copy.looks.color(), color);
            assert_eq!((copy.host.as_deref(), copy.name.as_str()), (Some("devbox"), "Scout 2"));
            assert_eq!(copy.start, Start::Copy { of: bot.id, memory: false });
        }
    }
}
