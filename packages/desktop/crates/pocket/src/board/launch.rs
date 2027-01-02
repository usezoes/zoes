mod controls;

use super::logic::{column, priority_name};
use super::parts::{flush_textarea, priority_glyph, project_mark, status_glyph};
use super::values::Values;
use super::{Board, BoardEvent};
use crate::desktop::Desktop;
use crate::modals::new_session::{DetachedBoardLaunch, LaunchTicket};
use agents::tickets::{State, Status, Ticket, TicketDraft, TicketRun};
use gpui_kit::component::input::{Input, InputEvent, InputState, Textarea, TextareaState};
use gpui_kit::*;
use std::collections::HashSet;
use store::LaunchPick;
use theme::*;
use ui::Variant;

const ATTACHMENTS_SHOWN: usize = 3;

#[derive(Clone, Copy, PartialEq, Eq)]
enum Menu {
    Model,
    Access,
    Checkout,
    Base,
    Pr,
    Attach,
}

struct Attachment {
    draft: TicketDraft,
    branch: Entity<InputState>,
    reused: bool,
    fresh: bool,
    expanded: bool,
    _change: Subscription,
}

#[derive(Default)]
struct Choices {
    pick: LaunchPick,
    override_model: bool,
    override_access: bool,
    plan: bool,
    local: bool,
    base: Option<String>,
    pr: String,
}

struct CheckoutChoices {
    project: String,
    local: bool,
    base: Option<String>,
    pr: String,
}

#[derive(Default)]
pub(crate) struct LaunchSide {
    enabled: bool,
    default_access: &'static str,
    agents: Vec<LaunchAgent>,
    efforts: Vec<String>,
    models: Vec<LaunchModel>,
    locatable: bool,
    machine: String,
    branches: Vec<String>,
    default_branch: String,
    taken: HashSet<String>,
}

struct LaunchAgent {
    id: &'static str,
    name: String,
    installed: bool,
    plan: bool,
    never_asks: bool,
}

struct LaunchModel {
    provider: &'static str,
    value: String,
    name: String,
}

pub(super) struct Launch {
    active: bool,
    attachments: Vec<Attachment>,
    detached: Vec<Attachment>,
    saved_checkout: Option<CheckoutChoices>,
    message: Entity<TextareaState>,
    search: Entity<InputState>,
    choices: Choices,
    side: LaunchSide,
    menu: Option<Menu>,
    show_all: bool,
    pending: Option<(String, TicketDraft)>,
    focus_after_send: Option<String>,
}

impl Launch {
    pub(super) fn new(window: &mut Window, cx: &mut Context<Board>) -> (Self, Subscription) {
        let message = cx.new(|cx| TextareaState::new(window, cx).placeholder(i18n::t("Add a message, or send…")).auto_grow(2, 10));
        let search = cx.new(|cx| InputState::new(window, cx));
        let search_sub = cx.subscribe(&search, |_, _, _: &InputEvent, cx| cx.notify());
        let sub = cx.subscribe(&message, |_, _, _: &InputEvent, cx| cx.notify());
        (
            Self {
                active: false,
                attachments: Vec::new(),
                detached: Vec::new(),
                saved_checkout: None,
                message,
                search,
                choices: Choices::default(),
                side: LaunchSide::default(),
                menu: None,
                show_all: false,
                pending: None,
                focus_after_send: None,
            },
            Subscription::join(sub, search_sub),
        )
    }

    pub(super) fn open(&self) -> bool {
        self.active
    }

    pub(super) fn menu_open(&self) -> bool {
        self.menu.is_some()
    }

    pub(super) fn close_menu(&mut self) {
        self.menu = None;
    }

    fn project(&self) -> Option<&str> {
        self.attachments.first().map(|a| a.draft.folder.as_str())
    }

    fn ticket_base(&self) -> Option<&str> {
        self.attachments.first().map(|a| a.draft.base.as_str()).filter(|base| !base.is_empty())
    }

    fn update_checkout(&mut self, previous_project: Option<String>, was_batch: bool) {
        let batch = self.attachments.len() > 1;
        let project_changed = self.project() != previous_project.as_deref();
        if !batch && (was_batch || project_changed) && self.saved_checkout.as_ref().is_some_and(|saved| self.project() == Some(saved.project.as_str())) {
            if let Some(saved) = self.saved_checkout.take() {
                self.choices.local = saved.local;
                self.choices.base = saved.base;
                self.choices.pr = saved.pr;
            }
        } else if batch && !was_batch || project_changed {
            let checkout = previous_project.map(|project| CheckoutChoices {
                project,
                local: std::mem::take(&mut self.choices.local),
                base: self.choices.base.take(),
                pr: std::mem::take(&mut self.choices.pr),
            });
            if !was_batch && self.saved_checkout.is_none() {
                self.saved_checkout = checkout;
            }
        }
    }

    fn branch_error(&self, attachment: &Attachment, cx: &App) -> Option<&'static str> {
        if self.choices.local || attachment.reused || !self.side.enabled {
            return None;
        }
        let branch = attachment.branch.read(cx).value();
        let valid = !branch.is_empty()
            && branch.chars().all(|c| c.is_ascii_alphanumeric() || "-_.".contains(c))
            && !branch.starts_with(['-', '.'])
            && !branch.ends_with('.')
            && !branch.ends_with(".lock")
            && !branch.contains("..")
            && branch != "HEAD";
        if !valid {
            return Some(i18n::t("Use letters, digits, - _ or ."));
        }
        if self.project() == Some(attachment.draft.folder.as_str()) && self.side.taken.contains(branch.as_ref()) {
            return Some(i18n::t("A worktree or branch with this name already exists"));
        }
        self.attachments
            .iter()
            .any(|other| other.branch != attachment.branch && other.draft.folder == attachment.draft.folder && other.branch.read(cx).value() == branch)
            .then_some(i18n::t("Two tickets in this batch use the same branch name"))
    }

    fn ready(&self, cx: &App) -> bool {
        self.pending.is_none() && !self.attachments.is_empty() && self.attachments.iter().all(|a| self.branch_error(a, cx).is_none())
    }

    fn set_pick(&mut self, provider: &str, model: String) {
        let mut pick = self.choices.pick.switched(provider);
        if pick.model != model {
            pick.effort.clear();
            pick.options.clear();
        }
        pick.model = model;
        self.choices.pick = pick;
        self.choices.override_model = true;
    }
}

fn ticket_pick(last: LaunchPick, draft: &TicketDraft, default_model: &str, default_effort: &str) -> LaunchPick {
    let mut pick = last.switched(&draft.provider);
    let model = if draft.model.is_empty() { default_model } else { draft.model.as_str() };
    if pick.model != model {
        pick.options.clear();
    }
    pick.model = model.to_string();
    pick.effort = if !draft.effort.is_empty() {
        draft.effort.clone()
    } else if draft.model.is_empty() {
        default_effort.to_string()
    } else {
        String::new()
    };
    pick
}

fn ticket_key_pick(draft: &TicketDraft) -> (&str, &str, &str) {
    (draft.provider.as_str(), draft.model.as_str(), draft.effort.as_str())
}

fn drafts_mixed_models(items: &[(TicketDraft, String, bool)]) -> bool {
    items.first().is_some_and(|(first, _, _)| items.iter().any(|(d, _, _)| ticket_key_pick(d) != ticket_key_pick(first)))
}

fn review_seed_pick(last: LaunchPick, draft: &TicketDraft, default_model: &str, default_effort: &str, mixed: bool, kept_access: Option<String>) -> LaunchPick {
    let mut pick = ticket_pick(last, draft, default_model, default_effort);
    if mixed {
        pick.options.clear();
        pick.access.clear();
    }
    if let Some(access) = kept_access {
        pick.access = access;
    }
    pick
}

#[derive(Clone, Copy)]
struct LaunchEnv<'a> {
    mixed: bool,
    board_model_offered: bool,
    default_access: &'a str,
    default_model: &'a str,
    default_effort: &'a str,
    provider_never_asks: bool,
    provider_plan: bool,
}

fn plan_ticket_launch(mut draft: TicketDraft, name: String, message: &str, choices: &Choices, env: LaunchEnv<'_>) -> (TicketDraft, TicketRun) {
    let resolved_model = if draft.model.is_empty() { env.default_model } else { draft.model.as_str() };
    let matches_pick = !env.mixed && choices.pick.provider == draft.provider && choices.pick.model == resolved_model;
    let (run_model, run_effort, run_options) = if choices.override_model {
        draft.provider = choices.pick.provider.clone();
        if env.board_model_offered {
            draft.model = choices.pick.model.clone();
            draft.effort = choices.pick.effort.clone();
        } else {
            draft.model.clear();
            draft.effort.clear();
        }
        (choices.pick.model.clone(), choices.pick.effort.clone(), choices.pick.options.clone())
    } else {
        let own = if matches_pick { choices.pick.clone() } else { ticket_pick(LaunchPick::default(), &draft, env.default_model, env.default_effort) };
        if !env.board_model_offered {
            draft.model.clear();
            draft.effort.clear();
        }
        (own.model, own.effort, own.options)
    };
    if let Some(base) = &choices.base {
        draft.base = base.clone();
    }
    let access = if env.provider_never_asks {
        "full".to_string()
    } else if (choices.override_model || choices.override_access || matches_pick) && !choices.pick.access.is_empty() {
        choices.pick.access.clone()
    } else {
        env.default_access.to_string()
    };
    let run = TicketRun {
        model: run_model,
        effort: run_effort,
        access,
        plan: choices.plan && env.provider_plan,
        options: run_options,
        name: if choices.local { String::new() } else { name },
        pr: choices.pr.clone(),
        local: choices.local,
        message: message.to_string(),
    };
    (draft, run)
}

fn can_review(t: &Ticket) -> bool {
    t.state == State::Todo || (t.state == State::Live && (t.status == Status::Stopped || t.status == Status::Failed && t.agent_id.is_empty()))
}

fn branch_name(draft: &TicketDraft, key: Option<&str>) -> String {
    let suffix: String = draft
        .title
        .to_ascii_lowercase()
        .split(|c: char| !c.is_ascii_alphanumeric())
        .filter(|w| !w.is_empty())
        .take(5)
        .collect::<Vec<_>>()
        .join("-")
        .chars()
        .take(48)
        .collect();
    let name = format!("{}{}", key.map_or_else(String::new, |key| format!("{}-", key.to_ascii_lowercase())), suffix);
    if name.is_empty() { "ticket".to_string() } else { name }
}

fn make_attachment(draft: TicketDraft, ticket: Option<&Ticket>, project_name: &str, window: &mut Window, cx: &mut Context<Board>) -> Attachment {
    let key = ticket.and_then(|t| super::logic::ticket_key(project_name, t.number));
    let name = branch_name(&draft, key.as_deref());
    let branch = cx.new(|cx| {
        let mut input = InputState::new(window, cx);
        input.set_value(name, window, cx);
        input
    });
    let change = cx.subscribe(&branch, |_, _, _: &InputEvent, cx| cx.notify());
    Attachment { fresh: draft.id.is_none(), draft, branch, _change: change, reused: ticket.is_some_and(|t| !t.worktree.is_empty()), expanded: false }
}

impl Board {
    pub(super) fn reset_board_overlays(&mut self) {
        self.hide_composer();
        self.preview = None;
        self.launch.active = false;
        self.launch.attachments.clear();
        self.launch.detached.clear();
        self.launch.saved_checkout = None;
        self.launch.focus_after_send = None;
        self.launch.close_menu();
    }

    pub(super) fn set_launch_side(&mut self, side: LaunchSide) {
        self.launch.side = side;
    }

    pub(super) fn launch_key(&mut self, key: &Keystroke, window: &mut Window, cx: &mut Context<Self>) -> bool {
        if key.key == "escape" {
            if self.launch.menu_open() {
                self.launch.close_menu();
                self.launch.message.update(cx, |s, cx| s.focus(window, cx));
                cx.notify();
            } else {
                cx.emit(BoardEvent::FinishReview(false));
            }
            return true;
        }
        if key.key == "enter" && self.launch.menu == Some(Menu::Pr) {
            self.pick_launch_pr(window, cx);
            return true;
        }
        if key.key != "enter"
            || key.modifiers.shift
            || self.launch.menu_open()
            || !(key.modifiers.secondary(cx) || self.launch.message.focus_handle(cx).is_focused(window))
        {
            return false;
        }
        if self.launch.ready(cx) {
            cx.emit(BoardEvent::FinishReview(true));
        }
        true
    }

    fn detach_launch_ticket(&mut self, index: usize, window: &mut Window, cx: &mut Context<Self>) {
        let project = self.launch.project().map(str::to_owned);
        let was_batch = self.launch.attachments.len() > 1;
        self.launch.detached.push(self.launch.attachments.remove(index));
        self.launch.update_checkout(project, was_batch);
        self.launch.message.update(cx, |s, cx| s.focus(window, cx));
        cx.notify();
    }

    fn attach_launch_ticket(&mut self, id: &str, window: &mut Window, cx: &mut Context<Self>) {
        let project = self.launch.project().map(str::to_owned);
        let was_batch = self.launch.attachments.len() > 1;
        if let Some(at) = self.launch.detached.iter().position(|a| a.draft.id.as_deref() == Some(id)) {
            self.launch.attachments.push(self.launch.detached.remove(at));
        } else if let Some(t) = self.ticket(id).filter(|t| can_review(t)).cloned() {
            let draft = Values::of(&t).draft(&t.title, &t.prompt);
            self.launch.attachments.push(make_attachment(draft, Some(&t), &self.repo_name(&t.folder), window, cx));
        }
        self.launch.update_checkout(project, was_batch);
        self.finish_launch_picker(window, cx);
    }

    fn launch_attachment(&self, index: usize, item: &Attachment, cx: &mut Context<Self>) -> Div {
        let draft = &item.draft;
        let ticket = draft.id.as_deref().and_then(|id| self.ticket(id));
        let key = ticket.and_then(|t| self.extra(t).key.clone());
        let branch_error = self.launch.branch_error(item, cx);
        let branch = if self.launch.choices.local {
            div().text_color(TEXT_3).child(i18n::t("Local · shares the project's checkout"))
        } else if item.reused {
            div().text_color(TEXT_3).child(i18n::t("Existing worktree"))
        } else {
            div()
                .flex()
                .items_center()
                .gap(px(4.))
                .min_w_0()
                .w(px(320.))
                .font_family(MONO)
                .child(icon("branch", 11., TEXT_3))
                .child(Input::new(&item.branch).appearance(false).aria_label("Worktree branch").p_0().h(px(24.)).text_size(px(11.5)))
        };
        let details = ui::icon_button_sized(("board-launch-expand", index), if item.expanded { "chevron-up" } else { "chevron-down" }, 22., TEXT_2).on_click(
            cx.listener(move |this, _: &ClickEvent, _, cx| {
                let a = &mut this.launch.attachments[index];
                a.expanded = !a.expanded;
                cx.notify();
            }),
        );
        let detach = draft.id.as_ref().map(|_| {
            ui::icon_button_sized(("board-launch-detach", index), "x", 22., TEXT_3)
                .on_click(cx.listener(move |_, _: &ClickEvent, _, cx| cx.emit(BoardEvent::DetachReviewTicket(index))))
        });
        let title = div()
            .flex()
            .items_center()
            .gap(px(6.))
            .text_size(px(11.5))
            .text_color(TEXT_2)
            .font_family(MONO)
            .children(key)
            .child(branch)
            .child(div().flex_1())
            .child(details)
            .children(detach);
        let meta = div()
            .flex()
            .items_center()
            .gap(px(8.))
            .text_size(px(11.5))
            .text_color(TEXT_2)
            .children(ticket.filter(|t| t.state != State::Todo).map(|t| {
                let col = column(t);
                div().flex().items_center().gap(px(4.)).child(status_glyph(col, t.status)).child(match t.status {
                    Status::Failed => i18n::t("Failed"),
                    Status::Stopped => i18n::t("Stopped"),
                    _ => i18n::t(col.name()),
                })
            }))
            .child(project_mark(self.repo_name(&draft.folder)))
            .children(
                (draft.priority > 0)
                    .then(|| div().flex().items_center().gap(px(4.)).child(priority_glyph(draft.priority)).child(priority_name(draft.priority))),
            )
            .children(draft.labels.iter().map(|label| self.label_tag(label)));
        let prompt = item.expanded.then(|| {
            let note = self.launch.message.read(cx).value();
            let description = draft.prompt.strip_prefix(&draft.title).filter(|s| s.is_empty() || s.starts_with('\n')).unwrap_or(&draft.prompt).trim();
            div()
                .pt(px(8.))
                .border_t_1()
                .border_color(HAIRLINE)
                .flex()
                .flex_col()
                .gap(px(6.))
                .child(div().text_size(px(11.5)).text_color(TEXT_3).child(i18n::t("Sent to the agent")))
                .child(div().font_weight(FontWeight::SEMIBOLD).child(draft.title.clone()))
                .child(if description.is_empty() {
                    div().text_color(TEXT_3).child(i18n::t("No description. The agent gets the title alone."))
                } else {
                    div().text_color(TEXT_BODY).child(description.to_string())
                })
                .children((!note.trim().is_empty()).then(|| div().pl(px(8.)).border_l_1().border_color(SEPARATOR).child(note.to_string())))
        });
        div()
            .p(px(10.))
            .rounded(px(14.))
            .bg(FILL_2)
            .border(px(0.5))
            .border_color(if branch_error.is_some() { FAILED } else { SEPARATOR })
            .flex()
            .flex_col()
            .gap(px(4.))
            .child(title)
            .child(div().text_size(px(14.)).font_weight(FontWeight::SEMIBOLD).child(draft.title.clone()))
            .child(meta)
            .children(branch_error.map(|error| div().text_color(FAILED_TEXT).text_size(px(12.)).child(error)))
            .children(prompt)
    }

    pub(super) fn launch_page(&self, cx: &mut Context<Self>) -> Option<AnyElement> {
        let launch = &self.launch;
        if !launch.open() {
            return None;
        }
        let count = launch.attachments.len();
        let heading = match launch.attachments.as_slice() {
            [item] => item
                .draft
                .id
                .as_deref()
                .and_then(|id| self.ticket(id))
                .and_then(|t| self.extra(t).key.as_ref())
                .map_or_else(|| i18n::t("New session").to_string(), |key| i18n::tf("Start {}", &[key])),
            _ => i18n::tf("Start {} tickets", &[&count.to_string()]),
        };
        let shown = if launch.show_all { count } else { count.min(ATTACHMENTS_SHOWN) };
        let more = (count > ATTACHMENTS_SHOWN).then(|| {
            let label = if launch.show_all { i18n::t("Show fewer").to_string() } else { i18n::tf("+{} more", &[&(count - ATTACHMENTS_SHOWN).to_string()]) };
            ui::button("board-launch-more", Variant::Secondary, None, label).h(px(24.)).on_click(cx.listener(|this, _: &ClickEvent, _, cx| {
                this.launch.show_all = !this.launch.show_all;
                cx.notify();
            }))
        });
        let message = flush_textarea(div().mx(px(2.)).my(px(0.)))
            .child(Textarea::new(&launch.message).appearance(false).aria_label("Message to the agent").text_size(px(13.)).line_height(px(19.)));
        let room = self.tickets.limit.saturating_sub(self.busy);
        let queue = if count <= room {
            None
        } else if count == 1 {
            Some(i18n::tf("{} of {} working, so it will wait in Queued", &[&self.busy.to_string(), &self.tickets.limit.to_string()]))
        } else if room == 0 {
            Some(i18n::tf("{} of {} working, so all {} will wait in Queued", &[&self.busy.to_string(), &self.tickets.limit.to_string(), &count.to_string()]))
        } else {
            Some(i18n::tf(
                "{} start now, {} will wait in Queued · {} of {} working",
                &[&room.to_string(), &(count - room).to_string(), &self.busy.to_string(), &self.tickets.limit.to_string()],
            ))
        };
        let detached = launch.detached.last().and_then(|a| {
            let id = a.draft.id.as_deref()?;
            let key = self.ticket(id).and_then(|t| self.extra(t).key.clone())?;
            let id = id.to_string();
            Some(
                div().flex().items_center().gap(px(4.)).child(i18n::tf("{} detached ·", &[&key])).child(
                    ui::button("board-launch-reattach", Variant::Ghost, None, i18n::t("Attach again"))
                        .h(px(21.))
                        .p_0()
                        .on_click(cx.listener(move |this, _: &ClickEvent, window, cx| this.attach_launch_ticket(&id, window, cx))),
                ),
            )
        });
        let body = div()
            .w_full()
            .max_w(px(640.))
            .flex()
            .flex_col()
            .gap(px(14.))
            .child(div().mb(px(12.)).text_center().text_size(px(18.)).line_height(px(24.)).font_weight(FontWeight::SEMIBOLD).child(heading))
            .child(
                div()
                    .p(px(8.))
                    .rounded(px(22.))
                    .bg(POPOVER)
                    .shadow(vec![ui::ring(SEPARATOR_STRONG, 1.), ui::shadow(rgba(0x0000002e), 10., 28.)])
                    .flex()
                    .flex_col()
                    .gap(px(4.))
                    .children(launch.attachments.iter().take(shown).enumerate().map(|(i, a)| self.launch_attachment(i, a, cx)))
                    .children(more)
                    .child(message)
                    .child(self.launch_toolbar(cx)),
            )
            .child(self.launch_properties(cx))
            .child(
                div()
                    .min_h(px(18.))
                    .flex()
                    .flex_col()
                    .gap(px(4.))
                    .text_size(px(12.))
                    .text_color(TEXT_2)
                    .children(queue)
                    .children(detached)
                    .children(launch.pending.is_some().then_some(i18n::t("Adding the ticket to To do…")))
                    .children((!launch.side.enabled).then_some(i18n::t("Update pocketd to choose how Board tickets run."))),
            );
        Some(
            div()
                .relative()
                .flex_1()
                .min_h_0()
                .bg(WINDOW_SOLID)
                .child(launch_dots())
                .child(
                    div()
                        .id("board-start-review")
                        .size_full()
                        .overflow_y_scroll()
                        .p(px(16.))
                        .child(div().min_h(relative(1.)).flex().items_center().justify_center().pt(px(16.)).pb(px(136.)).child(body)),
                )
                .into_any_element(),
        )
    }
}

fn launch_dots() -> impl IntoElement {
    canvas(
        |_, _, _| {},
        |bounds, _, window, _| {
            let (width, height) = (bounds.size.width.as_f32(), bounds.size.height.as_f32());
            if width == 0. || height == 0. {
                return;
            }
            for y in (0..height as usize).step_by(18) {
                for x in (0..width as usize).step_by(18) {
                    let (x, y) = (x as f32, y as f32);
                    let distance = ((x / width - 0.5) / 0.63).hypot((y / height - 0.42) / 0.58);
                    let alpha = ((distance - 0.28) / 0.64).clamp(0., 1.);
                    if alpha > 0. {
                        let at = bounds.origin + point(px(x), px(y));
                        window.paint_quad(fill(Bounds::new(at, size(px(1.5), px(1.5))), Hsla::from(TEXT_5).opacity(alpha * 0.65)).corner_radii(px(0.75)));
                    }
                }
            }
        },
    )
    .absolute()
    .inset_0()
}

impl Desktop {
    pub(super) fn board_launch_side(&self, cx: &App) -> LaunchSide {
        let launch = &self.board.read(cx).launch;
        if !launch.open() {
            return LaunchSide::default();
        }
        let project = launch.project();
        let provider = &launch.choices.pick.provider;
        let mut side = LaunchSide {
            enabled: self.agents.board_run_offered(),
            default_access: self.store.agents.access(),
            efforts: self.launch_efforts(provider, &launch.choices.pick.model),
            locatable: launch.attachments.len() <= 1 && !launch.attachments.iter().any(|a| a.reused),
            machine: project.and_then(|path| hosts::split(path).0).map_or_else(|| channel::this_machine!().to_string(), |host| self.host_name(host)),
            branches: launch.side.branches.clone(),
            default_branch: launch.side.default_branch.clone(),
            taken: launch.side.taken.clone(),
            ..Default::default()
        };
        for provider in crate::models::listed_agents(&self.offered_in(project), &[provider]) {
            let info = self.agents.provider_info(provider);
            let installed = self.installed(provider);
            side.agents.push(LaunchAgent { id: provider, name: self.agent_name(provider), installed, plan: info.plan, never_asks: info.never_asks() });
            side.models.extend(crate::models::model_options(self.offered_models(provider), "").map(|(value, name, _)| LaunchModel {
                provider,
                value: value.to_string(),
                name: name.to_string(),
            }));
        }
        side
    }

    pub(super) fn review_existing_tickets(&mut self, ids: &[String], window: &mut Window, cx: &mut Context<Self>) {
        let drafts = ids.iter().filter_map(|id| self.ticket(id)).filter(|t| can_review(t)).map(|t| Values::of(t).draft(&t.title, &t.prompt)).collect();
        self.review_tickets(drafts, window, cx);
    }

    pub(super) fn review_ticket(&mut self, draft: TicketDraft, window: &mut Window, cx: &mut Context<Self>) {
        if draft.id.is_none() {
            if self.board.read(cx).launch.pending.is_some() {
                return;
            }
            let request = self.outbox.local.board_prepare(draft.clone());
            self.board.update(cx, |b, _| b.launch.pending = Some((request, draft.clone())));
        }
        self.review_tickets(vec![draft], window, cx);
    }

    pub(crate) fn board_prepared(&mut self, request: &str, result: Result<String, String>, window: &mut Window, cx: &mut Context<Self>) {
        let applied = self.board.update(cx, |b, cx| {
            if !b.launch.pending.as_ref().is_some_and(|(id, _)| id == request) {
                return false;
            }
            let (_, draft) = b.launch.pending.take().expect("matching pending ticket");
            match &result {
                Ok(id) => {
                    if let Some(item) = b.launch.attachments.first_mut().filter(|a| a.draft.id.is_none()) {
                        item.draft.id = Some(id.clone());
                    }
                    let id = id.clone();
                    self.new_form.update(cx, |f, _| {
                        if let Some(t) = f.tickets.iter_mut().find(|t| t.draft.id.is_none() && t.draft == draft) {
                            t.draft.id = Some(id);
                        }
                    });
                    if b.composer_draft(true, cx).as_ref() == Some(&draft) {
                        b.clear_reviewed_composer(window, cx);
                    }
                }
                Err(_) if b.launch.attachments.first().is_some_and(|a| a.draft.id.is_none()) => {
                    b.launch.active = false;
                    b.launch.attachments.clear();
                }
                Err(_) => {}
            }
            cx.notify();
            true
        });
        if applied {
            if let Err(message) = result {
                self.fail(message, cx);
            }
            cx.notify();
        }
    }

    fn ticket_model_label(&self, draft: &TicketDraft) -> String {
        let name = if draft.model.is_empty() {
            self.agent_name(&draft.provider)
        } else {
            crate::composer::model_menu::listed_name(&draft.model, self.offered_models(&draft.provider))
        };
        if draft.effort.is_empty() { name } else { format!("{name} \u{b7} {}", i18n::t(&crate::models::effort_label(&draft.effort))) }
    }

    pub(crate) fn remove_review_ticket(&mut self, index: usize, cx: &mut Context<Self>) {
        let reseed = self.new_form.update(cx, |f, cx| {
            if index < f.tickets.len() {
                f.tickets.remove(index);
            }
            cx.notify();
            if f.ticket_model_changed {
                return None;
            }
            let first = f.tickets.first()?.draft.clone();
            let mixed = f.tickets_mixed_models();
            let repo = f.draft_repo().map(str::to_owned);
            let kept_access = f.ticket_access_changed.then(|| f.composer.read(cx).draft.pick(repo.as_deref(), LaunchPick::default).access);
            Some((first, mixed, repo, kept_access))
        });
        if let Some((first, mixed, repo, kept_access)) = reseed {
            let provider = first.provider.clone();
            let config = self.store.agents.provider(&provider);
            let pick = review_seed_pick(self.last_pick(Some(&first.folder)), &first, &config.model, &config.effort, mixed, kept_access);
            self.new_form.update(cx, |f, cx| {
                f.composer.update(cx, |c, _| c.draft.choose(repo, pick));
                cx.notify();
            });
            self.load_models_of(&provider, cx);
        }
        cx.notify();
    }

    fn review_tickets(&mut self, drafts: Vec<TicketDraft>, window: &mut Window, cx: &mut Context<Self>) {
        let Some(first) = drafts.first() else { return };
        let folder = first.folder.clone();
        let provider = first.provider.clone();
        let base = first.base.clone();
        let mixed = drafts.iter().any(|d| ticket_key_pick(d) != ticket_key_pick(first));
        let config = self.store.agents.provider(&provider);
        let pick = review_seed_pick(self.last_pick(Some(&folder)), first, &config.model, &config.effort, mixed, None);
        let plan = self.store.agents.plan;
        let providers: Vec<String> = {
            let mut list = drafts.iter().map(|d| d.provider.clone()).collect::<Vec<_>>();
            list.sort();
            list.dedup();
            list
        };
        let pairs = drafts
            .into_iter()
            .map(|draft| {
                let ticket = draft.id.as_deref().and_then(|id| self.ticket(id)).cloned();
                (draft, ticket)
            })
            .collect::<Vec<_>>();
        let tickets = pairs
            .into_iter()
            .map(|(draft, t)| {
                let project = self.repo_name(&draft.folder);
                let key = t.as_ref().and_then(|t| super::logic::ticket_key(&project, t.number));
                let model = self.ticket_model_label(&draft);
                LaunchTicket { branch: branch_name(&draft, key.as_deref()), fresh: draft.id.is_none(), key, project, model, draft }
            })
            .collect::<Vec<_>>();
        self.board.update(cx, |b, _| b.hide_composer());
        self.new_session(None, true, window, cx);
        if self.new_form.read(cx).draft_repo() != Some(folder.as_str()) {
            self.pick_repo(folder.clone(), window, cx);
        }
        self.new_form.update(cx, |f, cx| {
            let repo = f.draft_repo().map(str::to_owned).or(Some(folder));
            f.composer.update(cx, |c, _| c.draft.choose(repo, pick));
            f.set_detached_plan(plan);
            if !base.is_empty() {
                f.want_base(base);
            }
            f.tickets = tickets;
            f.ticket_model_changed = false;
            f.ticket_access_changed = false;
            f.run_here();
            cx.notify();
        });
        for provider in providers {
            self.load_models_of(&provider, cx);
        }
    }

    /// Starts the New session page's tickets with what the page picked.
    pub(crate) fn start_form_tickets(&mut self, window: &mut Window, cx: &mut Context<Self>) {
        let pick = self.new_form_pick(cx);
        let (items, message, checkout, override_model, override_access) = self.new_form.update(cx, |f, cx| {
            let items = std::mem::take(&mut f.tickets).into_iter().map(|t| (t.draft, t.branch, t.fresh)).collect::<Vec<_>>();
            (items, f.prompt.read(cx).value().trim().to_string(), f.ticket_checkout(), f.ticket_model_changed, f.ticket_access_changed)
        });
        let plan = checkout.plan.unwrap_or(self.store.agents.plan);
        let choices = Choices { pick, override_model, override_access, plan, local: checkout.local, base: checkout.base, pr: checkout.pr };
        self.clear_new_form(window, cx);
        self.leave_new_session(window, cx);
        self.open_board(window, cx);
        self.run_tickets(items, message, choices, true, window, cx);
    }

    pub(super) fn detach_review_ticket(&mut self, index: usize, window: &mut Window, cx: &mut Context<Self>) {
        let launch = &self.board.read(cx).launch;
        let Some(item) = launch.attachments.get(index).filter(|item| item.draft.id.is_some()) else { return };
        if launch.attachments.len() > 1 {
            self.board.update(cx, |b, cx| b.detach_launch_ticket(index, window, cx));
            return;
        }
        if !self.can_open_detached_session(cx) {
            self.fail(i18n::t("Finish or clear your other New session draft before moving this draft there."), cx);
            return;
        }
        let project = item.draft.folder.clone();
        let base = launch.ticket_base().map(str::to_owned);
        let (message, choices) = self.board.update(cx, |b, cx| {
            let launch = &mut b.launch;
            let message = launch.message.read(cx).value().to_string();
            launch.active = false;
            launch.attachments.clear();
            launch.detached.clear();
            launch.saved_checkout = None;
            launch.close_menu();
            cx.notify();
            (message, std::mem::take(&mut launch.choices))
        });
        self.open_detached_board_session(
            message,
            DetachedBoardLaunch { project, pick: choices.pick, plan: choices.plan, local: choices.local, base: choices.base.or(base), pr: choices.pr },
            window,
            cx,
        );
    }

    pub(super) fn finish_review(&mut self, send: bool, window: &mut Window, cx: &mut Context<Self>) {
        let launched = self.board.update(cx, |b, cx| {
            let launch = &mut b.launch;
            if !launch.open() || send && !launch.ready(cx) {
                return None;
            }
            launch.active = false;
            let message = launch.message.read(cx).value().trim().to_string();
            let items =
                std::mem::take(&mut launch.attachments).into_iter().map(|a| (a.draft, a.branch.read(cx).value().to_string(), a.fresh)).collect::<Vec<_>>();
            let choices = std::mem::take(&mut launch.choices);
            launch.close_menu();
            launch.detached.clear();
            launch.saved_checkout = None;
            Some((items, message, choices))
        });
        let Some((items, message, choices)) = launched else { return };
        self.run_tickets(items, message, choices, send, window, cx);
    }

    fn run_tickets(
        &mut self,
        items: Vec<(TicketDraft, String, bool)>,
        message: String,
        choices: Choices,
        send: bool,
        window: &mut Window,
        cx: &mut Context<Self>,
    ) {
        let enabled = self.agents.board_run_offered();
        let board_model_offered = self.agents.board_model_offered();
        let single = items.len() == 1;
        let mixed = !choices.override_model && drafts_mixed_models(&items);
        let default_access = self.store.agents.access().to_string();
        let mut open = None;
        for (mut draft, name, fresh) in items {
            let available = fresh || draft.id.as_deref().is_some_and(|id| self.ticket(id).is_some_and(can_review));
            if send && available && single {
                open = draft.id.clone();
            }
            if send && available && enabled {
                let effective_provider = if choices.override_model { choices.pick.provider.as_str() } else { draft.provider.as_str() };
                let info = self.agents.provider_info(effective_provider);
                let config = self.store.agents.provider(&draft.provider);
                let (draft, run) = plan_ticket_launch(
                    draft,
                    name,
                    &message,
                    &choices,
                    LaunchEnv {
                        mixed,
                        board_model_offered,
                        default_access: &default_access,
                        default_model: &config.model,
                        default_effort: &config.effort,
                        provider_never_asks: info.never_asks(),
                        provider_plan: info.plan,
                    },
                );
                self.outbox.local.board_run(draft, run);
            } else if send && available {
                let restarting = draft.id.as_deref().and_then(|id| self.ticket(id)).filter(|t| t.state == State::Live).map(|t| t.id.clone());
                if let Some(id) = restarting {
                    self.outbox.local.board_start(&id);
                } else {
                    if !board_model_offered {
                        draft.model.clear();
                        draft.effort.clear();
                    }
                    self.outbox.local.board_save(draft, true);
                }
            }
        }
        self.board.update(cx, |b, cx| {
            if send {
                b.close_page();
                if open.is_some() || b.preview.as_ref().is_some_and(|p| p.full) {
                    b.preview = None;
                }
                b.selection.picked.clear();
            }
            cx.notify();
        });
        window.focus(&self.root, cx);
        self.board_changed(cx);
        if let Some(id) = open {
            if self.ticket(&id).is_some() {
                self.open_preview(id, true, window, cx);
            } else {
                self.board.update(cx, |b, _| b.launch.focus_after_send = Some(id));
            }
        }
        cx.notify();
    }

    pub(crate) fn board_sent_selection(&mut self, window: &mut Window, cx: &mut Context<Self>) {
        let Some(id) = self.board.read(cx).launch.focus_after_send.clone().filter(|id| self.ticket(id).is_some()) else { return };
        self.board.update(cx, |b, _| b.launch.focus_after_send = None);
        if self.screen == crate::desktop::chrome::Screen::Board {
            self.open_preview(id, true, window, cx);
        }
    }
}

#[cfg(test)]
mod tests {
    use super::{Choices, LaunchEnv, drafts_mixed_models, plan_ticket_launch, review_seed_pick, ticket_pick};
    use agents::tickets::TicketDraft;
    use std::collections::BTreeMap;
    use store::LaunchPick;

    fn draft(provider: &str, model: &str, effort: &str) -> TicketDraft {
        TicketDraft {
            id: None,
            title: "T".into(),
            prompt: "P".into(),
            provider: provider.into(),
            model: model.into(),
            effort: effort.into(),
            folder: "/app".into(),
            base: String::new(),
            priority: 0,
            labels: Vec::new(),
        }
    }

    #[test]
    fn ticket_model_and_effort_override_last_pick_and_settings() {
        let opts = BTreeMap::from([("fast".into(), "true".into())]);
        let last = LaunchPick { provider: "claude".into(), model: "sonnet".into(), effort: "low".into(), options: opts.clone(), ..LaunchPick::default() };
        let pick = ticket_pick(last.clone(), &draft("claude", "opus", "max"), "haiku", "medium");
        assert_eq!((pick.provider.as_str(), pick.model.as_str(), pick.effort.as_str()), ("claude", "opus", "max"));
        assert!(pick.options.is_empty());

        let pick = ticket_pick(last.clone(), &draft("claude", "haiku", ""), "sonnet", "high");
        assert_eq!((pick.model.as_str(), pick.effort.as_str()), ("haiku", ""));
        assert!(pick.options.is_empty());

        let pick = ticket_pick(last.clone(), &draft("claude", "sonnet", ""), "haiku", "high");
        assert_eq!((pick.model.as_str(), pick.effort.as_str()), ("sonnet", ""));
        assert_eq!(pick.options, opts);

        // Agent default resolves against Settings' default model rather than inheriting the previous launch model.
        let last_haiku = LaunchPick { provider: "claude".into(), model: "haiku".into(), effort: "low".into(), options: opts, ..LaunchPick::default() };
        let pick = ticket_pick(last_haiku.clone(), &draft("claude", "", "max"), "opus", "medium");
        assert_eq!((pick.model.as_str(), pick.effort.as_str()), ("opus", "max"));
        assert!(pick.options.is_empty());

        let pick = ticket_pick(last_haiku, &draft("claude", "", ""), "opus", "medium");
        assert_eq!((pick.model.as_str(), pick.effort.as_str()), ("opus", "medium"));
        assert!(pick.options.is_empty());

        let pick = ticket_pick(LaunchPick::default(), &draft("claude", "", ""), "sonnet", "medium");
        assert_eq!((pick.model.as_str(), pick.effort.as_str()), ("sonnet", "medium"));

        let pick = ticket_pick(LaunchPick::default(), &draft("claude", "", "high"), "sonnet", "low");
        assert_eq!((pick.model.as_str(), pick.effort.as_str()), ("sonnet", "high"));
    }

    #[test]
    fn bulk_review_preserves_each_tickets_model_unless_changed_in_review() {
        let a = draft("claude", "opus", "high");
        let b = draft("claude", "haiku", "");
        let items = vec![(a.clone(), "a".into(), false), (b.clone(), "b".into(), false)];
        assert!(drafts_mixed_models(&items));

        let choices = Choices {
            pick: LaunchPick {
                provider: "claude".into(),
                model: "opus".into(),
                effort: "high".into(),
                access: "auto".into(),
                options: BTreeMap::from([("fast".into(), "true".into())]),
                ..LaunchPick::default()
            },
            override_model: false,
            override_access: false,
            plan: true,
            ..Choices::default()
        };
        let env = LaunchEnv {
            mixed: true,
            board_model_offered: true,
            default_access: "ask",
            default_model: "sonnet",
            default_effort: "medium",
            provider_never_asks: false,
            provider_plan: true,
        };
        let (da, ra) = plan_ticket_launch(a.clone(), "a".into(), "", &choices, LaunchEnv { ..env });
        let (db, rb) = plan_ticket_launch(b.clone(), "b".into(), "", &choices, LaunchEnv { ..env });
        assert_eq!((da.model.as_str(), da.effort.as_str(), ra.model.as_str(), ra.effort.as_str()), ("opus", "high", "opus", "high"));
        assert_eq!((db.model.as_str(), db.effort.as_str(), rb.model.as_str(), rb.effort.as_str()), ("haiku", "", "haiku", ""));
        assert!(ra.options.is_empty() && rb.options.is_empty());
        assert_eq!((ra.access.as_str(), rb.access.as_str()), ("ask", "ask"));

        // Explicitly picking a model in Review applies that choice and its options to every ticket in the batch.
        let picked = Choices {
            pick: LaunchPick {
                provider: "claude".into(),
                model: "sonnet".into(),
                effort: "medium".into(),
                access: "auto".into(),
                options: BTreeMap::from([("fast".into(), "true".into())]),
                ..LaunchPick::default()
            },
            override_model: true,
            override_access: false,
            plan: true,
            ..Choices::default()
        };
        let (db2, rb2) = plan_ticket_launch(b, "b".into(), "", &picked, LaunchEnv { mixed: false, ..env });
        assert_eq!((db2.model.as_str(), db2.effort.as_str(), rb2.model.as_str(), rb2.effort.as_str()), ("sonnet", "medium", "sonnet", "medium"));
        assert_eq!(rb2.options.get("fast").map(String::as_str), Some("true"));
        assert_eq!(rb2.access.as_str(), "auto");

        // Mixed providers keep per-provider access and plan capability when unchanged.
        let pi = draft("pi", "", "");
        let claude = draft("claude", "haiku", "");
        let mixed_choices = Choices {
            pick: LaunchPick { provider: "pi".into(), access: "full".into(), ..LaunchPick::default() },
            override_model: false,
            override_access: false,
            plan: true,
            ..Choices::default()
        };
        let (_, r_pi) = plan_ticket_launch(
            pi,
            "p".into(),
            "",
            &mixed_choices,
            LaunchEnv { default_model: "", default_effort: "", provider_never_asks: true, provider_plan: false, ..env },
        );
        let (d_cl, r_cl) = plan_ticket_launch(claude, "c".into(), "", &mixed_choices, LaunchEnv { default_model: "opus", default_effort: "high", ..env });
        assert_eq!((r_pi.access.as_str(), r_pi.plan), ("full", false));
        assert_eq!(
            (d_cl.provider.as_str(), d_cl.model.as_str(), r_cl.model.as_str(), r_cl.access.as_str(), r_cl.plan),
            ("claude", "haiku", "haiku", "ask", true)
        );
    }

    #[test]
    fn unchanged_single_agent_default_ticket_preserves_empty_saved_model() {
        let d = draft("claude", "", "max");
        let choices = Choices {
            pick: LaunchPick { provider: "claude".into(), model: "opus".into(), effort: "max".into(), ..LaunchPick::default() },
            override_model: false,
            override_access: false,
            ..Choices::default()
        };
        let (saved, run) = plan_ticket_launch(
            d,
            "t".into(),
            "",
            &choices,
            LaunchEnv {
                mixed: false,
                board_model_offered: true,
                default_access: "ask",
                default_model: "opus",
                default_effort: "medium",
                provider_never_asks: false,
                provider_plan: true,
            },
        );
        assert_eq!((saved.model.as_str(), saved.effort.as_str()), ("", "max"));
        assert_eq!((run.model.as_str(), run.effort.as_str()), ("opus", "max"));
    }

    #[test]
    fn mixed_review_seed_clears_inherited_access_unless_user_picked_access() {
        let last = LaunchPick {
            provider: "claude".into(),
            model: "opus".into(),
            effort: "high".into(),
            access: "auto".into(),
            options: BTreeMap::from([("fast".into(), "true".into())]),
            ..LaunchPick::default()
        };
        let d = draft("claude", "opus", "high");
        let mixed = review_seed_pick(last.clone(), &d, "sonnet", "medium", true, None);
        assert_eq!((mixed.access.as_str(), mixed.options.is_empty()), ("", true));

        let with_kept = review_seed_pick(last, &d, "sonnet", "medium", true, Some("edits".into()));
        assert_eq!((with_kept.access.as_str(), with_kept.options.is_empty()), ("edits", true));
    }

    #[test]
    fn mismatched_form_pick_never_leaks_another_provider_into_unchanged_ticket() {
        let d = draft("claude", "opus", "high");
        let choices = Choices {
            pick: LaunchPick {
                provider: "codex".into(),
                model: "gpt-5".into(),
                effort: "low".into(),
                access: "full".into(),
                options: BTreeMap::from([("k".into(), "v".into())]),
                ..LaunchPick::default()
            },
            override_model: false,
            override_access: false,
            ..Choices::default()
        };
        let (saved, run) = plan_ticket_launch(
            d,
            "t".into(),
            "",
            &choices,
            LaunchEnv {
                mixed: false,
                board_model_offered: true,
                default_access: "ask",
                default_model: "sonnet",
                default_effort: "medium",
                provider_never_asks: false,
                provider_plan: true,
            },
        );
        assert_eq!((saved.provider.as_str(), saved.model.as_str(), saved.effort.as_str()), ("claude", "opus", "high"));
        assert_eq!((run.model.as_str(), run.effort.as_str(), run.access.as_str()), ("opus", "high", "ask"));
        assert!(run.options.is_empty());
    }
}
