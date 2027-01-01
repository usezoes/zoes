//! The row of tabs over a pane of a chat's card: the chat's and the tools', in the order the user drags them to.

use super::beside::{Half, View};
use super::logic::{Tab, sort_like};
use crate::desktop::Desktop;
use crate::panels::pane_fill;
use crate::panels::strip::{GAP, slots};
use crate::slide::Slide;
use gpui_kit::*;
use std::time::Instant;

#[derive(Clone, Debug, PartialEq)]
pub(super) enum Item {
    Chat(Tab),
    Tool(View),
}

/// A tab as its row draws it.
pub(super) struct RowTab {
    pub(super) item: Item,
    /// What it narrows down to before the row scrolls; `None` keeps its width.
    pub(super) least: Option<f32>,
    pub(super) face: Stateful<Div>,
}

/// What a tab's drag carries. The held tab draws itself in its row, so the drag has no preview.
struct DragTab;

/// Where `item` is in `order`, last when it came since.
fn rank(order: &[Item], item: &Item) -> usize {
    order.iter().position(|o| o == item).unwrap_or(usize::MAX)
}

/// The order of `all` once tab `from` of `row`, which holds some of them, is put at `to` in it.
fn moved(all: &[Item], row: &[Item], from: usize, to: usize) -> Vec<Item> {
    let mut row = row.to_vec();
    let held = row.remove(from);
    row.insert(to, held);
    let mut next = row.clone().into_iter();
    all.iter().filter_map(|i| if row.contains(i) { next.next() } else { Some(i.clone()) }).collect()
}

impl Desktop {
    /// Every tab of the card, in order.
    fn card_tabs(&self) -> Vec<Item> {
        let chats: Vec<Tab> = match self.bot_shown() {
            Some(bot) => super::tabs_of(&self.bots, &self.agents, &bot.id).iter().cloned().collect(),
            None => vec![Tab::Chat],
        };
        let views = self.views();
        let tools = views.into_iter().flat_map(|v| v.open.iter().cloned());
        let mut all: Vec<Item> = chats.into_iter().map(Item::Chat).chain(tools.map(Item::Tool)).collect();
        if let Some(v) = views {
            all.sort_by_key(|i| rank(&v.order, i));
        }
        all
    }

    /// The tabs over `half`'s pane, which are all of them while one pane has the card.
    fn row_tabs(&self, half: Half) -> Vec<Item> {
        let mut row = self.card_tabs();
        if !self.tabs_joined() {
            row.retain(|i| matches!(i, Item::Tool(_)) == (half == Half::Tools));
        }
        row
    }

    fn row_scroll(&self, half: Half) -> &ScrollHandle {
        if half == Half::Chat || self.tabs_joined() { &self.bots.strip } else { &self.bots.beside.strip }
    }

    /// Scrolls the tab `half` is at into its row.
    pub(super) fn reveal_tab(&self, half: Half) {
        let at = match half {
            Half::Chat => Some(Item::Chat(self.bot_shown().map_or(Tab::Chat, |b| super::tabs_of(&self.bots, &self.agents, &b.id).at().clone()))),
            Half::Tools => self.views().and_then(|v| v.at()).map(Item::Tool),
        };
        if let Some(i) = at.and_then(|at| self.row_tabs(half).iter().position(|t| *t == at)) {
            self.row_scroll(half).scroll_to_item(i);
        }
    }

    fn grab_tab(&mut self, half: Half, item: Item, slide: Slide, window: &mut Window, cx: &mut Context<Self>) {
        match item {
            Item::Tool(view) => self.go_to_tool(view, window, cx),
            Item::Chat(tab) if self.bot_shown().is_some() => self.open_bot_tab(tab, window, cx),
            Item::Chat(_) => self.turn_to_chat(),
        }
        self.bots.beside.drag = Some((half, slide));
        cx.notify();
    }

    fn drop_tab(&mut self, cx: &mut Context<Self>) {
        let Some((half, slide)) = self.bots.beside.drag.as_mut() else { return };
        let (half, drop) = (*half, slide.release());
        cx.notify();
        let (all, row) = (self.card_tabs(), self.row_tabs(half));
        let Some((from, to)) = drop.filter(|(from, to)| from != to && *from.max(to) < row.len()) else { return };
        let order = moved(&all, &row, from, to);
        let chats: Vec<Tab> = order.iter().filter_map(|i| if let Item::Chat(t) = i { Some(t.clone()) } else { None }).collect();
        if let Some(bot) = self.bot_shown().map(|b| b.id.clone()) {
            self.bots.tabs.entry(bot).or_default().arrange(&chats);
        }
        if let Some(v) = self.views_mut() {
            let tools: Vec<View> = order.iter().filter_map(|i| if let Item::Tool(v) = i { Some(v.clone()) } else { None }).collect();
            sort_like(&mut v.open, &mut v.at, &tools);
            v.order = order;
        }
    }

    /// The row of `tabs` over `half`'s pane, or over the whole card.
    pub(super) fn tab_row(&mut self, half: Half, mut tabs: Vec<RowTab>, window: &mut Window, cx: &mut Context<Self>) -> AnyElement {
        let all = self.card_tabs();
        tabs.sort_by_key(|t| rank(&all, &t.item));
        if let Some(v) = self.views_mut() {
            v.order.retain(|i| all.contains(i));
        }
        let (scroll, many) = (self.row_scroll(half).clone(), tabs.len() > 1);
        let drag = &mut self.bots.beside.drag;
        if let Some((_, slide)) = drag.as_mut().filter(|(at, _)| *at == half) {
            // A drag ends on any mouse up, even one the row never sees; a hold outliving it would keep its tab lifted.
            let held = slide.lay(slots(&scroll, tabs.len())) && (slide.released || cx.has_active_drag());
            let moving = held && slide.ease(Instant::now(), cx.reduce_motion());
            let over = !held || slide.released && !moving;
            if moving || over {
                window.request_animation_frame();
            }
            if over {
                *drag = None;
            }
        }
        let slide = drag.as_ref().filter(|(at, _)| *at == half).map(|(_, slide)| slide);
        let tabs = tabs.into_iter().enumerate().map(|(i, RowTab { item, least, face })| {
            let offset = slide.and_then(|s| s.offsets.get(i)).copied().unwrap_or(0.);
            let this = cx.weak_entity();
            let face = face.flex_auto().min_w_0();
            let face = if many {
                face.on_drag(DragTab, move |_, grab, window, cx| {
                    let slide = Slide::new(i, grab.x.into(), window.mouse_position().x.into(), GAP);
                    this.update(cx, |this, cx| this.grab_tab(half, item.clone(), slide, window, cx)).ok();
                    cx.new(|_| EmptyView)
                })
            } else {
                face
            };
            // The slot keeps the tab's place while it slides; deferred, the held tab draws over the rest.
            let slot = div().flex();
            let slot = match least {
                Some(least) => slot.flex_initial().min_w(px(least)),
                None => slot.flex_none(),
            };
            let lifted = slide.and_then(Slide::held) == Some(i);
            let face = div().relative().left(px(offset)).flex_auto().min_w_0().flex().child(face);
            // A tab's own fill is see-through, so those it passes would show under it.
            slot.child(if lifted { deferred(face.rounded(px(7.)).bg(pane_fill())).into_any_element() } else { face.into_any_element() })
        });
        div()
            .id(if half == Half::Chat { "bot-tabs" } else { "beside-tabs" })
            .min_w_0()
            .flex()
            .items_center()
            .gap(px(GAP))
            .overflow_x_scroll()
            .track_scroll(&scroll)
            .on_drag_move(cx.listener(move |this, e: &DragMoveEvent<DragTab>, _, cx| {
                let pointer = f32::from(e.event.position.x);
                // A drag move comes every frame, moved or not; notifying on each would redraw forever.
                if let Some((_, slide)) = this.bots.beside.drag.as_mut().filter(|(at, s)| *at == half && s.pointer != pointer) {
                    slide.pointer = pointer;
                    cx.notify();
                }
            }))
            .capture_any_mouse_up(cx.listener(|this, e: &MouseUpEvent, _, cx| {
                if e.button == MouseButton::Left {
                    this.drop_tab(cx);
                }
            }))
            .on_mouse_up_out(MouseButton::Left, cx.listener(|this, _: &MouseUpEvent, _, cx| this.drop_tab(cx)))
            .children(tabs)
            .into_any_element()
    }
}

#[cfg(test)]
mod tests {
    use super::{Item, Tab, View, moved, rank};

    const CHAT: Item = Item::Chat(Tab::Chat);
    const CODE: Item = Item::Tool(View::Changes);
    const PRS: Item = Item::Tool(View::Prs);
    const PAGE: Item = Item::Tool(View::Web(1));

    #[test]
    fn a_tab_moves_past_the_chats_own_in_a_row_of_them_all() {
        let all = [CHAT, CODE, PRS];
        assert_eq!(moved(&all, &all, 0, 2), [CODE, PRS, CHAT]);
        assert_eq!(moved(&all, &all, 2, 0), [PRS, CHAT, CODE]);
    }

    #[test]
    fn a_tab_moved_in_a_row_of_only_the_tools_leaves_the_chat_where_it_was() {
        assert_eq!(moved(&[CODE, CHAT, PRS, PAGE], &[CODE, PRS, PAGE], 2, 0), [PAGE, CHAT, CODE, PRS]);
    }

    #[test]
    fn a_tab_opened_since_the_last_move_comes_last() {
        let mut row = [CHAT, CODE, PAGE, PRS];
        row.sort_by_key(|i| rank(&[PRS, CHAT, CODE], i));
        assert_eq!(row, [PRS, CHAT, CODE, PAGE]);
    }
}
