//! The images of the bots' chats, and the preview a press on one opens over the window.

use super::Desktop;
use crate::chat::files::Files;
use crate::chat::images::{Drawn, Previews, pictured, pictures};
use crate::lightbox::{Gallery, Lightbox, Loaded, Picture};
use gpui_kit::*;
use std::collections::HashMap;
use std::path::PathBuf;

pub(super) struct Pictures {
    lightbox: Option<Lightbox>,
    opened: HashMap<String, Loaded>,
    drawn: Drawn,
    /// Where a host's images are copied to.
    copies: PathBuf,
}

impl Pictures {
    pub(super) fn new(copies: PathBuf) -> Self {
        Self { lightbox: None, opened: HashMap::new(), drawn: Drawn::default(), copies }
    }

    /// What draws the image `key`.
    pub(super) fn source(&self, key: &str) -> ImageSource {
        Files::of(key, self.copies.clone()).source(key)
    }
}

impl Gallery for Pictures {
    fn lightbox(&mut self) -> &mut Option<Lightbox> {
        &mut self.lightbox
    }

    fn image(&self, picture: &Picture, _: &App) -> Loaded {
        self.opened.get(&picture.url).cloned().unwrap_or(Loaded::Waiting)
    }

    fn thumb(&self, group: &SharedString, at: usize) -> Option<Bounds<Pixels>> {
        self.drawn.borrow().get(&(group.clone(), at)).copied()
    }

    fn links(&self) -> bool {
        false
    }

    fn open_link(&mut self, _: String, _: &mut Window, _: &mut Context<Self>) {}
}

impl Previews for Pictures {
    fn opened(&mut self) -> &mut HashMap<String, Loaded> {
        &mut self.opened
    }

    fn files_of(&self, key: &str) -> Files {
        Files::of(key, self.copies.clone())
    }
}

impl Render for Pictures {
    fn render(&mut self, window: &mut Window, cx: &mut Context<Self>) -> impl IntoElement {
        div().absolute().children(self.lightbox_view(window, cx))
    }
}

impl Desktop {
    /// `child` drawn as the image `at` of `keys`, which `group` names, a press on it previewing them from there.
    pub(super) fn picture(&self, group: &str, keys: &[String], at: usize, child: impl IntoElement, cx: &App) -> Stateful<Div> {
        let view = self.bots.pictures.clone();
        let (all, name) = (pictures(keys), SharedString::from(group.to_string()));
        pictured(&view.read(cx).drawn, &name.clone(), at, child, move |window, cx| {
            view.update(cx, |v, cx| v.open_pictures(name.clone(), all.clone(), at, window, cx));
        })
    }
}
