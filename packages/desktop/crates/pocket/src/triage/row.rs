use super::detail::{label, state};
use super::{Triage, now};
use crate::models::capitalised;
use crate::status::Status;
use crate::util::ago_long;
use git::github::PrState;
use git::triage::plain_title;
use gpui_kit::component::tooltip::Tooltip;
use gpui_kit::prelude::FluentBuilder as _;
use gpui_kit::*;
use theme::*;

impl Triage {
    pub(super) fn row(&self, ix: usize, cx: &mut Context<Self>) -> AnyElement {
        let Some(item) = self.list.rows.get(ix) else { return div().into_any_element() };
        let on = self.open_url() == Some(&item.url);
        let (glyph, status, tone) = state(item.state, item.draft);
        let session = self.side.sessions.get(&item.url).and_then(|s| {
            let (mark, said) = match s.status {
                Status::Working => {
                    (ui::own_view(("triage-working", ix), || spinner("triage-working", 12., TEXT_3).into_any_element()).into_any_element(), i18n::t("Working"))
                }
                Status::NeedsYou => (ui::dot(6., WAITING).into_any_element(), i18n::t("Needs you")),
                Status::Done => (ui::dot(6., SUCCESS).into_any_element(), i18n::t("Answered")),
                _ => return None,
            };
            Some(
                div()
                    .id(("triage-session", ix))
                    .flex()
                    .flex_none()
                    .items_center()
                    .gap(px(4.))
                    .child(mark)
                    .when(self.list_width().unwrap_or(self.side.page) >= 360., |d| d.child(said))
                    .tooltip(move |window, cx| Tooltip::new(said).build(window, cx)),
            )
        });
        let author = item.author.clone();
        let avatar = self.pr.read(cx).face(&author, 18.).id(("triage-author", ix)).tooltip(move |window, cx| Tooltip::new(author.clone()).build(window, cx));
        let age = ago_long(item.updated as i64, now() as i64);
        let identity = div()
            .flex()
            .items_center()
            .gap(px(6.))
            .text_size(px(12.))
            .line_height(px(18.))
            .text_color(TEXT_3)
            .whitespace_nowrap()
            .child(avatar)
            .child(div().min_w_0().truncate().text_color(TEXT_2).child(item.repo.clone()))
            .child(div().flex_none().child(format!("#{}", item.number)))
            .children(session)
            .child(div().flex_none().ml_auto().child(age));
        let name = capitalised(plain_title(&item.title));
        let title = div()
            .id(("triage-title", ix))
            .truncate()
            .text_size(px(13.5))
            .line_height(px(19.))
            .font_weight(FontWeight::MEDIUM)
            .text_color(TEXT)
            .child(name.clone())
            .tooltip(move |window, cx| Tooltip::new(name.clone()).build(window, cx));
        let tags = div()
            .flex()
            .h(px(20.))
            .items_center()
            .gap(px(6.))
            .text_size(px(11.))
            .whitespace_nowrap()
            .child(div().flex().flex_none().mr_auto().items_center().gap(px(4.)).text_color(tone).child(icon(glyph, 12., tone)).child(status))
            .children(item.labels.iter().take(2).map(|l| label(&l.name, l.color)));
        let row = div()
            .id(("triage-row", ix))
            .px(px(12.))
            .py(px(8.))
            .flex()
            .flex_col()
            .gap(px(6.))
            .rounded(px(12.))
            .cursor_pointer()
            .when(on, |d| d.bg(FILL_3))
            .when(!on, |d| d.hover(|s| s.bg(FILL_2)))
            .active(|s| s.bg(FILL_3))
            .child(identity)
            .child(title)
            .child(tags)
            .on_click(cx.listener(move |this, _: &ClickEvent, window, cx| {
                this.reading = true;
                this.open_row(ix, window, cx);
            }));
        let section = match item.state {
            PrState::Open => None,
            _ if ix > 0 && self.list.rows[ix - 1].state == item.state => None,
            PrState::Merged => Some(i18n::t("Recently merged")),
            PrState::Closed => Some(i18n::t("Closed")),
        };
        let last = (ix + 1 == self.list.rows.len()).then(|| {
            let more = self.list.capped().then(|| {
                div().px(px(10.)).py(px(8.)).text_size(px(12.)).text_color(TEXT_3).child(i18n::t("Only the latest are listed. Older ones are on GitHub."))
            });
            div().pb(px(10.)).children(more)
        });
        div()
            .px(px(10.))
            .pb(px(4.))
            .when_some(section, |d, title| {
                d.child(div().px(px(10.)).pt(px(if ix == 0 { 4. } else { 14. })).pb(px(6.)).text_size(px(12.)).text_color(TEXT_3).child(title))
            })
            .child(row)
            .children(last)
            .into_any_element()
    }
}
