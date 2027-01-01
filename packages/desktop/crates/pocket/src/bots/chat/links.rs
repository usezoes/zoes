//! A link in a message, led by the icon of what it opens.

use super::page_card::icon_of;
use super::preview::{LINGER, LinkKey, OpenCard, Previews, REST};
use crate::chat::markdown::{Open, Press, press};
use crate::chat::pr_link::PrRef;
use crate::git_ui::pull_requests::{PullRequests, glyph};
use agents::bot_chat::Message;
use gpui_kit::base::HoverCard;
use gpui_kit::base::text::{InlineElement, InlineRenderContext, MarkdownNode, MarkdownParseContext, MarkdownPlugin, markdown_ast};
use gpui_kit::component::tooltip::Tooltip;
use gpui_kit::prelude::FluentBuilder as _;
use gpui_kit::*;
use std::sync::Arc;
use std::time::{Duration, Instant};
use theme::*;

/// The longest text a link is drawn with its icon for. The two can't break over a line, so together they have to fit the
/// narrowest place a message is shown in; a longer one is a plain link, which can.
const LONGEST: usize = 44;

/// How much of its ink the line under a link has.
pub(super) const RULE: f32 = 0.35;

/// The icon of what `url` opens, for one no worktree knows more about.
pub(super) fn lead(url: &str) -> &'static str {
    let host = url.split_once("://").map_or(url, |(_, rest)| rest).trim_start_matches("www.");
    match PrRef::parse(url) {
        Some(_) => "pull-request",
        None if host == "github.com" || host.starts_with("github.com/") => "github-mark",
        None => "globe",
    }
}

/// An address without what every address has, its middle left out when it is long.
fn short(url: &str) -> String {
    let bare = url.split_once("://").map_or(url, |(_, rest)| rest).trim_start_matches("www.").trim_end_matches('/');
    if bare.chars().count() <= LONGEST {
        return bare.to_string();
    }
    let host = bare.split('/').next().unwrap_or(bare);
    let last = bare.rsplit('/').next().unwrap_or(bare);
    let whole = format!("{host}/…/{last}");
    match whole.chars().count() {
        n if n <= LONGEST && last != host => whole,
        _ => bare.chars().take(LONGEST - 1).chain(['…']).collect(),
    }
}

/// What a link to `url` reads as; `None` for one too long to be kept on a line.
fn label(url: &str, text: &str) -> Option<String> {
    let bare = text.is_empty() || text == url || url.strip_suffix(text).is_some_and(|scheme| scheme.ends_with("://"));
    let label = match PrRef::parse(url) {
        Some(pr) if bare => pr.label("", url),
        _ if bare => short(url),
        _ => text.to_string(),
    };
    (label.chars().count() <= LONGEST).then_some(label)
}

type Glyph = (&'static str, Token);
/// Told that the card of a link opened or shut.
pub(super) type Turn = Arc<dyn Fn(&LinkKey, bool, &mut App) + Send + Sync>;

pub(super) struct Links {
    /// The id of the message they are in.
    message: String,
    open: Open,
    /// What a link is written in.
    pub(super) ink: Hsla,
    /// The pull requests that are known, each as the icon of where it stands.
    prs: Arc<[(PrRef, Glyph)]>,
    /// The pages that were read, each with its icon.
    pages: Arc<[(String, Arc<RenderImage>)]>,
    turn: Turn,
    card: Option<OpenCard>,
    /// Whether a card opens without a wait.
    warm: bool,
}

impl Links {
    pub(super) fn new(m: &Message, ink: Hsla, prs: &PullRequests, previews: &Previews, card: Option<OpenCard>, turn: Turn, open: Open) -> Self {
        let text = &m.text;
        let named = |url: &str| PrRef::parse(url).filter(|_| text.contains("/pull/"));
        let trees = prs.all().filter_map(|(_, pr)| Some((named(&pr.url)?, glyph(pr))));
        let read = previews.known().filter(|_| text.contains("/pull/")).map(|(at, pr)| (at.clone(), glyph(pr)));
        let pages = previews.pages.icons().filter(|(url, _)| text.contains(url.as_str())).map(|(url, icon)| (url.clone(), icon.clone())).collect();
        Self { message: m.id.clone(), open, ink, pages, prs: trees.chain(read).collect(), turn, card, warm: previews.warm(Instant::now()) }
    }
}

struct Link {
    url: String,
    label: SharedString,
    pr: Option<PrRef>,
    at: usize,
}

impl MarkdownPlugin for Links {
    fn name(&self) -> &str {
        "bot-link"
    }

    fn parse(&self, node: &markdown_ast::Node, _: &MarkdownParseContext<'_>) -> Option<MarkdownNode> {
        let markdown_ast::Node::Link(link) = node else { return None };
        let web = link.url.starts_with("https://") || link.url.starts_with("http://");
        if !web || !link.children.iter().all(|c| matches!(c, markdown_ast::Node::Text(_))) {
            return None;
        }
        let text: String = link.children.iter().map(|c| c.to_string()).collect();
        let label = label(&link.url, &text)?;
        // What a copy gets: the words written, or the whole address where they were one.
        let copied = if label == text { text } else { link.url.clone() };
        Some(
            MarkdownNode::new(
                "bot-link",
                Link { pr: PrRef::parse(&link.url), at: link.position.as_ref().map_or(0, |p| p.start.offset), url: link.url.clone(), label: label.into() },
            )
            .text(copied),
        )
    }

    fn render_inline(&self, node: &MarkdownNode, cx: &InlineRenderContext, window: &mut Window, app: &mut App) -> Option<InlineElement> {
        let link = node.data::<Link>()?;
        let known = link.pr.as_ref().and_then(|at| self.prs.iter().find(|(pr, _)| pr.same(at)));
        let (name, ink) = known.map_or((lead(&link.url), TEXT_3), |(_, glyph)| *glyph);
        let text = window.text_system();
        let face = text.resolve_font(&cx.text_style().font());
        let (ascent, descent) = (text.ascent(face, cx.font_size()), px(f32::from(text.descent(face, cx.font_size())).abs()));
        let (open, url) = (self.open.clone(), link.url.clone());
        let (menu, menu_url) = (self.open.clone(), link.url.clone());
        let (tip, carded) = (SharedString::from(link.url.clone()), link.pr.is_some() || web::card::is_open(&link.url));
        let mark = match self.pages.iter().find(|(url, _)| *url == link.url) {
            Some((_, mark)) => icon_of(mark.clone(), 13.).into_any_element(),
            None => icon(name, 13., ink).into_any_element(),
        };
        let words = div()
            .underline()
            .text_decoration_1()
            .text_color(self.ink)
            .text_decoration_color(self.ink.opacity(RULE))
            .group_hover("bot-link", |s| s.text_decoration_color(self.ink))
            .child(link.label.clone());
        let drawn = div()
            .id(SharedString::from(format!("link-{}", link.url)))
            .group("bot-link")
            .flex()
            .items_center()
            .gap(px(4.))
            .line_height(ascent + descent)
            .whitespace_nowrap()
            .cursor_pointer()
            .child(mark)
            .child(words)
            .when(!carded, |d| d.tooltip(move |window, cx| Tooltip::new(tip.clone()).build(window, cx)))
            .on_click(move |_, window, cx| open(&url, Press::Follow, window, cx))
            .on_aux_click(move |event, window, cx| {
                cx.stop_propagation();
                menu(&menu_url, press(event), window, cx);
            });
        if !carded {
            return Some(InlineElement::new(drawn).with_baseline(ascent));
        }
        let key = LinkKey { message: self.message.clone(), at: link.at, url: link.url.clone() };
        let card = self.card.clone().filter(|c| c.link == key);
        let (turn, open, still) = (self.turn.clone(), self.open.clone(), app.reduce_motion());
        let hover = HoverCard::new(SharedString::from(format!("link-card-{} {}", key.at, key.url)))
            .anchor(Anchor::BottomLeft)
            .open_delay(if self.warm { Duration::ZERO } else { REST })
            .close_delay(LINGER)
            .on_open_change(move |open, _, cx| turn(&key, *open, cx))
            .trigger(drawn)
            // One that another took over from is still to shut.
            .content(move |_, _, _| div().id("link-card").children(card.map(|c| c.drawn(&open, still))));
        Some(InlineElement::new(hover).with_baseline(ascent))
    }
}

#[cfg(test)]
mod tests {
    use super::{LONGEST, label, lead, short};

    #[test]
    fn a_link_is_led_by_what_it_opens() {
        assert_eq!(lead("https://github.com/o/r/pull/7"), "pull-request");
        assert_eq!(lead("https://www.github.com/o/r/issues/7"), "github-mark");
        assert_eq!(lead("https://github.community/o"), "globe");
        assert_eq!(lead("https://zoes.dev/docs"), "globe");
    }

    #[test]
    fn a_bare_address_drops_its_scheme_and_a_long_one_its_middle() {
        assert_eq!(short("https://www.zoes.dev/docs/"), "zoes.dev/docs");
        assert_eq!(short("https://github.com/o/r/blob/main/packages/pocketd/internal/bots/threads.go"), "github.com/…/threads.go");
    }

    #[test]
    fn an_address_with_no_short_end_is_cut_to_what_fits_a_line() {
        for url in [format!("https://x.dev/{}", "é".repeat(90)), format!("https://{}.dev", "a".repeat(90))] {
            let cut = short(&url);
            assert_eq!(cut.chars().count(), LONGEST);
            assert!(cut.ends_with('…'));
        }
    }

    #[test]
    fn a_link_keeps_its_own_words_and_a_bare_pull_request_is_its_number() {
        let pr = "https://github.com/o/zoes/pull/7";
        assert_eq!(label(pr, "#7").as_deref(), Some("#7"));
        assert_eq!(label(pr, pr).as_deref(), Some("zoes#7"));
        assert_eq!(label("http://zoes.dev", "zoes.dev").as_deref(), Some("zoes.dev"));
        assert_eq!(label("https://zoes.dev", &"word ".repeat(12)), None, "one that long wraps, so it is a plain link");
    }
}
