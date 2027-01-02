use super::{NewForm, NewFormEvent, PR_REFERENCE, Source, Target};
use crate::chat::composer::drop_zone;
use crate::chat::composer::send_button::send_button;
use crate::chat::composer::suggest::{Press, launch_list};
use crate::chat::composer::voice;
use crate::composer::Frame;
use crate::composer::rich::rich_keys;
use crate::composer::well::{chevron, context_row, well};
use crate::field::{self, with_field};
use chat::Action;
use gpui_kit::component::input::{Enter, Escape, IndentInline, InlineTokenHoverEvent, MoveDown, MoveUp, Textarea};
use gpui_kit::prelude::FluentBuilder as _;
use gpui_kit::*;
use theme::*;

impl NewForm {
    fn suggesting(&self, cx: &App) -> (Option<String>, String) {
        (self.side.as_ref().and_then(|s| s.suggest_key.clone()), self.prompt.read(cx).value().to_string())
    }

    fn walk(&mut self, down: bool, cx: &mut Context<Self>) -> bool {
        let (key, text) = self.suggesting(cx);
        let taken = self.suggest.walk(key.as_deref(), &text, down);
        if taken {
            cx.notify();
        }
        taken
    }

    fn take_pick(&mut self, cx: &mut Context<Self>) -> bool {
        let (key, text) = self.suggesting(cx);
        let Some(i) = self.suggest.chosen(key.as_deref(), &text) else { return false };
        cx.emit(NewFormEvent::Suggest(i));
        true
    }

    pub(super) fn dismiss_list(&mut self, cx: &mut Context<Self>) -> bool {
        let (key, text) = self.suggesting(cx);
        let taken = self.suggest.dismiss(key.as_deref(), &text);
        if taken {
            cx.notify();
        }
        taken
    }

    /// Takes the list's keys while it shows, before the input's own bindings do.
    fn suggest_keys(&self, d: Div, cx: &mut Context<Self>) -> Div {
        let stop = |cx: &mut Context<Self>, taken: bool| {
            if taken {
                cx.stop_propagation();
            }
        };
        d.capture_action(cx.listener(move |this, _: &MoveUp, _, cx| {
            let taken = this.walk(false, cx);
            stop(cx, taken);
        }))
        .capture_action(cx.listener(move |this, _: &MoveDown, _, cx| {
            let taken = this.walk(true, cx);
            stop(cx, taken);
        }))
        .capture_action(cx.listener(move |this, _: &IndentInline, _, cx| {
            let taken = this.take_pick(cx);
            stop(cx, taken);
        }))
        .capture_action(cx.listener(move |this, e: &Enter, _, cx| {
            let taken = !e.secondary && !e.shift && this.take_pick(cx);
            stop(cx, taken);
        }))
        .capture_action(cx.listener(move |this, _: &Escape, _, cx| {
            let taken = this.dismiss_list(cx);
            stop(cx, taken);
        }))
    }
}

impl NewForm {
    fn ticket_cards(&self, cx: &mut Context<Self>) -> Vec<AnyElement> {
        self.tickets
            .iter()
            .enumerate()
            .map(|(i, t)| {
                let remove = ui::icon_button_sized(("form-ticket-remove", i), "x", 22., TEXT_3)
                    .on_mouse_down(MouseButton::Left, |_, _, cx| cx.stop_propagation())
                    .on_click(cx.listener(move |_, _: &ClickEvent, _, cx| cx.emit(NewFormEvent::RemoveTicket(i))));
                let head = div()
                    .flex()
                    .items_center()
                    .gap(px(6.))
                    .font_family(MONO)
                    .text_size(px(11.5))
                    .text_color(TEXT_3)
                    .children(t.key.clone())
                    .child(icon("branch", 11., TEXT_3))
                    .child(div().flex_1().min_w_0().truncate().child(t.branch.clone()))
                    .child(remove);
                let meta =
                    div()
                        .flex()
                        .flex_wrap()
                        .items_center()
                        .gap(px(8.))
                        .text_size(px(12.))
                        .text_color(TEXT_3)
                        .child(div().flex().items_center().gap(px(5.)).child(icon("folder", 12., TEXT_3)).child(t.project.clone()))
                        .children((!self.ticket_model_changed && !t.model.is_empty()).then(|| {
                            div().flex().items_center().gap(px(5.)).child(theme::provider_icon(&t.draft.provider, 12., TEXT_3)).child(t.model.clone())
                        }))
                        .children(
                            t.draft.labels.iter().map(|label| div().px(px(7.)).py(px(1.)).rounded(px(6.)).bg(FILL_3).text_color(TEXT_2).child(label.clone())),
                        );
                div()
                    .mb(px(8.))
                    .px(px(12.))
                    .py(px(10.))
                    .flex()
                    .flex_col()
                    .gap(px(6.))
                    .rounded(px(10.))
                    .bg(FILL_2)
                    .child(head)
                    .child(div().text_size(px(14.)).font_weight(FontWeight::SEMIBOLD).text_color(TEXT).truncate().child(t.draft.title.clone()))
                    .child(meta)
                    .into_any_element()
            })
            .collect()
    }
}

impl Render for NewForm {
    fn render(&mut self, window: &mut Window, cx: &mut Context<Self>) -> impl IntoElement {
        if crate::util::language_changed(&mut self.placeholder_locale) {
            let prompt = self.composer.read(cx).prompt.clone();
            prompt.update(cx, |s, cx| s.set_placeholder(i18n::t(super::PLACEHOLDER), window, cx));
        }
        let Some(side) = &self.side else { return div() };
        let f = &self.draft;
        let on_sandbox = side.sandbox.as_ref().filter(|s| s.on);
        let machine = self.machine_select(side, cx);
        let notice = match on_sandbox {
            Some(sandbox) => Some(self.sandbox_line(side, sandbox, cx)),
            None => self.machine_notice(side, cx),
        };
        let project = self.project_select(side, cx);
        let scratch = f.scratch;
        let checkout = (!scratch && on_sandbox.is_none()).then(|| self.checkout_select(side, cx));
        let pr = f.linked_pr();
        let branch = match pr {
            Some(n) => Some(
                div()
                    .h(px(30.))
                    .px(px(6.))
                    .flex()
                    .flex_none()
                    .items_center()
                    .gap(px(7.))
                    .text_color(TEXT_3)
                    .child(icon("pull-request", 14., TEXT_3))
                    .child(i18n::tf("based off PR #{}", &[&n.to_string()]))
                    .child(ui::icon_button_sized("pr-unlink", "x", 20., TEXT_3).aria_label(i18n::t("Unlink pull request")).on_click(cx.listener(
                        |this, _: &ClickEvent, window, cx| {
                            this.unlink_pr(window, cx);
                            this.focus_prompt(window, cx);
                        },
                    ))),
            ),
            None => (!scratch && f.target() == Target::Worktree).then(|| self.branch_select(side, cx)),
        };
        let here = self.here.is_some();
        let link = (!scratch && !here && on_sandbox.is_none() && pr.is_none() && side.opens).then(|| self.pr_select(cx));
        let prompt = &self.prompt;
        let empty = self.empty(cx);
        let typing = !empty || prompt.read(cx).focus_handle(cx).is_focused(window);
        let ready = self.ready()
            && on_sandbox.is_none_or(|s| s.blocker.is_none())
            && side.blocker.is_none()
            && side.preparation.as_ref().is_none_or(|p| matches!(p.phase, agents::setup::Phase::Ready(_)));
        let dictating = side.composer.read(cx).voice.owns(&voice::Target::Prompt(prompt.clone()));
        let send = send_button("form-start".into(), Action::Send, empty, !ready || dictating)
            .when(ready && !empty && !dictating, |d| d.on_click(cx.listener(|_, _: &ClickEvent, _, cx| cx.emit(NewFormEvent::Start))));
        let focus = self.review_focus.clone();
        let preview = self.review_hover || focus.is_focused(window);
        let review = match &f.source {
            Source::Pr { typed, review_title } if typed.contains('/') => Some((typed.clone(), review_title.clone())),
            _ => None,
        };
        let textarea = Textarea::new(&self.prompt)
            .on_token_hover(cx.listener(|this, event: &InlineTokenHoverEvent, _, cx| {
                if event.token().id() == PR_REFERENCE {
                    this.review_hover = event.is_hovered();
                    cx.notify();
                }
            }))
            .token(move |t, _, _| {
                if t.token().id() != PR_REFERENCE {
                    return crate::composer::pills::token(t).into_any_element();
                }
                let label = t.token().label().clone();
                let link = div()
                    .id("form-pr-reference")
                    .h(t.line_height())
                    .line_height(t.line_height())
                    .text_color(MD_LINK)
                    .when(t.is_selected(), |d| d.bg(FILL_3))
                    .child(div().when(preview && review.is_some(), |d| d.underline()).child(label.clone()));
                let Some((url, title)) = &review else { return link.into_any_element() };
                let clicked = focus.clone();
                link.relative()
                    .cursor_pointer()
                    .track_focus(&focus)
                    .aria_label(format!("{label} {} {url}", title.as_deref().unwrap_or_default()))
                    .on_mouse_down(MouseButton::Left, move |_, window, cx| {
                        window.focus(&clicked, cx);
                        cx.stop_propagation();
                    })
                    .when(preview, |d| {
                        let tip = ui::pop(div().id("form-pr-preview"))
                            .bg(POPOVER)
                            .role(Role::Tooltip)
                            .w(px(360.))
                            .p(px(10.))
                            .whitespace_normal()
                            .line_height(px(18.))
                            .child(div().text_size(px(12.)).text_color(TEXT_3).font_family(MONO).child(url.clone()))
                            .when_some(title.clone(), |d, title| d.child(div().mt(px(3.)).text_size(px(13.)).text_color(TEXT).child(title)));
                        let tip = anchored().anchor(Anchor::BottomLeft).snap_to_window_with_margin(px(8.)).child(tip);
                        d.child(div().absolute().left_0().top(px(-6.)).child(deferred(tip).with_priority(1)))
                    })
                    .into_any_element()
            });
        let trailing = link.map(IntoElement::into_any_element).into_iter().collect();
        let mut cards = self.ticket_cards(cx);
        let (host, target) = (&side.composer, voice::Target::Prompt(self.prompt.clone()));
        let dictation = host.read(cx);
        let hint = voice::hint(host, dictation, &target, cx);
        cards.extend(voice::card(host, dictation, &target, cx).map(|row| div().pt(px(10.)).px(px(14.)).child(row).into_any_element()));
        let voice = voice::control(host, dictation, target.clone(), "form-mic".into(), cx.reduce_motion(), cx);
        let frame = Frame { project: f.repo.clone(), typing, chips: &side.chips, attachments: &side.attachments, cards, trailing, voice, hint, send };
        let composer = self.composer.update(cx, |c, cx| c.frame(textarea, frame, cx));
        let composer = voice::folds(composer, host, host.read(cx), &target);
        let (key, text) = self.suggesting(cx);
        let list = launch_list(
            &self.suggest,
            key.as_deref(),
            &text,
            &side.chips.launch.pick.provider,
            |i| -> Press { Box::new(cx.listener(move |_, _: &ClickEvent, _, cx| cx.emit(NewFormEvent::Suggest(i)))) },
            cx.listener(|this, _: &MouseDownEvent, _, cx| {
                this.suggest.forget_list();
                cx.notify();
            }),
        );
        let composer = self.suggest_keys(composer, cx);
        let composer = rich_keys(&self.prompt, composer, cx).children(list);
        let error = f.error.clone().map(|(message, detail)| ui::failure(message, detail).w_full().max_w(px(600.)).mt(px(10.)));
        let composer = if here {
            composer
        } else {
            let left = [Some(project.into_any_element()), branch.is_some().then(chevron), branch.map(IntoElement::into_any_element)];
            let right = [Some(machine.into_any_element()), checkout.map(IntoElement::into_any_element)];
            // Over a background image the well's own tint would let the picture through.
            well(context_row(left.into_iter().flatten(), right.into_iter().flatten()), composer).when(side.background.is_some(), |d| d.bg(field::veil()))
        };
        let review = f.source.review().is_some();
        let escape = (!side.idle || review).then(|| {
            div()
                .w_full()
                .mt(px(8.))
                .flex()
                .items_center()
                .when(review, |d| {
                    d.child(
                        ui::button("form-pr-back", ui::Variant::Ghost, Some("back"), i18n::t("Back to pull requests"))
                            .tab_index(0)
                            .focus_visible(|s| s.bg(FILL_3))
                            .on_click(cx.listener(|_, _: &ClickEvent, _, cx| cx.emit(NewFormEvent::BackToPullRequests))),
                    )
                })
                .child(div().ml_auto().text_size(px(12.)).text_color(TEXT_4).child(i18n::t("esc to cancel")))
        });
        let content = div()
            .flex()
            .flex_col()
            .items_center()
            .child(
                div().text_size(px(21.)).line_height(px(25.)).font_weight(FontWeight::SEMIBOLD).text_color(TEXT).child(i18n::t("What should we build next?")),
            )
            .child(div().w_full().max_w(px(600.)).mt(px(20.)).child(composer))
            .children(error)
            .children(escape)
            .children(notice);
        let background = side.background.clone();
        let prompt = self.prompt.clone();
        // Not a `cx.listener`: the prompt's drop handler updates the composer.
        let drop = drop_zone(move |paths, window, cx| prompt.update(cx, |s, cx| s.drop_paths(paths, window, cx)));
        with_field(&mut self.field, |this| &mut this.field, background, "new-session-body", content, cx).relative().child(drop)
    }
}
