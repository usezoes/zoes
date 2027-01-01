//! The folders of the list: how each looks, and what the user does to them. The pocketds keep them.

use crate::desktop::Desktop;
use agents::folders::{Folder, FolderVerb};
use gpui_kit::*;
use hosts::session::untag;
use store::bots::Former;
use theme::*;

/// What a folder can be drawn in, as pocketd names them.
pub(super) const COLORS: [(&str, u32); 6] =
    [("blue", 0x3b76f6ff), ("red", 0xe5484dff), ("green", 0x30a46cff), ("amber", 0xf5a524ff), ("purple", 0x8e6cefff), ("gray", 0x8b8d98ff)];

pub(super) fn color_of(name: &str) -> u32 {
    COLORS.iter().find(|(n, _)| *n == name).unwrap_or(&COLORS[0]).1
}

/// A folder's emoji, or a folder in its color, in a box `side` wide.
pub(super) fn folder_mark(emoji: &str, color: &str, side: f32) -> Div {
    let mark = div().size(px(side)).flex().flex_none().items_center().justify_center();
    if emoji.is_empty() {
        return mark.child(icon("folder", side - 1., rgba(color_of(color))));
    }
    mark.text_size(px(side - 2.)).line_height(px(side)).child(emoji.to_string())
}

/// `f`, from when this desktop kept it, as pocketd has folders.
fn taken_over(f: Former) -> Folder {
    let color = COLORS.iter().find(|(_, c)| *c == f.color).unwrap_or(&COLORS[0]).0;
    Folder { name: f.name, color: color.into(), ..Folder::default() }
}

fn source_of(member: &str) -> &str {
    untag(member).0.unwrap_or_default()
}

impl Desktop {
    /// Moves the bot or group `member` into `folder`, or for "" out of its own.
    pub(super) fn put_in_folder(&self, member: &str, folder: &str, cx: &mut Context<Self>) {
        let source = source_of(member);
        for verb in self.agents.bots.filing(source, member, folder) {
            if !self.asked(member, self.outbox.folder(source, verb), cx) {
                return;
            }
        }
    }

    /// Changes the folder `was`, or makes one, with `member` in it when there is one.
    pub(super) fn save_folder_as(&self, was: Option<String>, to: Folder, member: Option<&str>, cx: &mut Context<Self>) {
        if let Some(was) = was {
            let Folder { name, color, icon, .. } = to;
            for source in self.agents.bots.folder_sources(&was) {
                let verb = FolderVerb::Set { was: was.clone(), name: name.clone(), color: color.clone(), icon: icon.clone() };
                self.asked(&hosted(&source), self.outbox.folder(&source, verb), cx);
            }
            return;
        }
        let source = member.map(source_of).unwrap_or_default();
        if self.asked(member.unwrap_or_default(), self.outbox.folder(source, to.made()), cx)
            && let Some(member) = member
        {
            self.outbox.folder(source, FolderVerb::Put { name: to.name, members: vec![member.into()] });
        }
    }

    pub(super) fn delete_folder(&self, name: &str, cx: &mut Context<Self>) {
        let sent = self.agents.bots.folder_sources(name).into_iter().all(|source| {
            let verb = FolderVerb::Delete { name: name.into() };
            self.asked(&hosted(&source), self.outbox.folder(&source, verb), cx)
        });
        if sent {
            self.tell(i18n::t("Folder deleted. Its bots stay"), cx);
        }
    }

    /// Gives `source`'s pocketd the folders this desktop kept of its bots before pocketd did.
    pub(super) fn hand_over_folders(&mut self, source: &str) {
        if self.agents.observe_only() {
            return;
        }
        let bots = &self.agents.bots;
        let was = self.store.bots.clone();
        let there = |m: &str| bots.get(m).is_some() || bots.group(m).is_some();
        let has = |name: &str| bots.has_folder(source, name);
        let filed = |m: &str| bots.folder_of(m).is_some() || !there(m);
        let left = self.store.bots.hand_over(source.is_empty(), |bot| source_of(bot) == source, has, filed);
        for (folder, mut members) in left {
            members.retain(|m| there(m));
            let folder = taken_over(folder);
            if !has(&folder.name) {
                self.outbox.folder(source, folder.made());
            }
            if !members.is_empty() {
                self.outbox.folder(source, FolderVerb::Put { name: folder.name, members });
            }
        }
        if self.store.bots != was {
            self.store.save();
        }
    }
}

/// An id on the computer `source`, to say which one it is that can't be reached.
fn hosted(source: &str) -> String {
    if source.is_empty() { String::new() } else { format!("{source}/") }
}

/// The colors to pick from, `on` among them.
pub(super) fn swatches(on: &str, cx: &mut Context<Desktop>) -> Div {
    let all = COLORS.into_iter().map(|(name, c)| {
        let ring = if name == on { TEXT.into() } else { transparent_black() };
        div()
            .id(SharedString::from(format!("folder-color-{name}")))
            .size(px(30.))
            .flex()
            .items_center()
            .justify_center()
            .rounded_full()
            .cursor_pointer()
            .border(px(1.5))
            .border_color(ring)
            .child(ui::swatch(c, 22., 11.))
            .on_click(cx.listener(move |this, _: &ClickEvent, _, cx| {
                this.set_folder(|_, color| *color = name.into());
                cx.notify();
            }))
    });
    div().flex().gap(px(10.)).children(all.collect::<Vec<_>>())
}

/// Puts the folder in the dialog back to having no emoji.
pub(super) fn plain_row(color: &str, cx: &mut Context<Desktop>) -> AnyElement {
    ui::menu_pick("folder-plain", folder_mark("", color, 15.), i18n::t("No emoji"), false)
        .on_click(cx.listener(|this, _: &ClickEvent, window, cx| {
            this.set_folder(|icon, _| icon.clear());
            this.shut_emoji(window, cx);
        }))
        .into_any_element()
}

#[cfg(test)]
mod tests {
    use super::{COLORS, color_of, taken_over};
    use store::bots::Former;

    #[test]
    fn a_folder_kept_here_goes_to_pocketd_in_the_color_it_had() {
        for (name, color) in COLORS {
            let f = taken_over(Former { id: 1, name: "Ops".into(), color, folded: false });
            assert_eq!((f.color.as_str(), color_of(&f.color)), (name, color));
        }
        assert_eq!(color_of("a newer one"), COLORS[0].1);
    }
}
