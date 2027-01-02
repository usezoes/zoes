use super::logic::{Field, PRIORITIES, Surface, priority_name};
use super::parts::priority_glyph;
use super::side::PickModels;
use super::values::Picks;
use super::{Board, BoardEvent, Menu};
use crate::models::{by_upstream, couldnt_list, effort_label, listed_agents, model_or_default};
use agents::providers;
use gpui_kit::component::input::Input;
use gpui_kit::prelude::FluentBuilder as _;
use gpui_kit::*;
use std::rc::Rc;
use theme::*;

pub(super) type PickModel = Rc<dyn Fn(&mut Board, String, Vec<String>, &mut Context<Board>)>;
pub(super) type PickEffort = Rc<dyn Fn(&mut Board, String, &mut Context<Board>)>;

fn text_pick_row(id: impl Into<ElementId>, label: &str, chosen: bool) -> Stateful<Div> {
    ui::scale_menu_row(div().id(id).flex().flex_none().items_center().rounded(px(8.)).cursor_pointer().hover(|s| s.bg(FILL_2)), 1.)
        .child(div().flex_1().min_w_0().truncate().child(label.to_string()))
        .when(chosen, |d| d.child(icon("check", 13., TEXT_2)))
}

impl Board {
    pub(super) fn picks(&self, surface: Surface) -> &Picks {
        match surface {
            Surface::Composer => &self.composer.picks,
            Surface::Page => &self.form.picks,
        }
    }

    fn picks_mut(&mut self, surface: Surface) -> &mut Picks {
        match surface {
            Surface::Composer => &mut self.composer.picks,
            Surface::Page => &mut self.form.picks,
        }
    }

    pub(super) fn surface_models(&self, surface: Surface) -> &PickModels {
        match surface {
            Surface::Composer => &self.side.composer_models,
            Surface::Page => &self.side.page_models,
        }
    }

    pub(super) fn has_efforts(&self, surface: Surface) -> bool {
        !self.surface_models(surface).efforts.is_empty() || !self.picks(surface).values.effort.is_empty()
    }

    pub(super) fn model_display_name(&self, provider: &str, model: &str) -> String {
        self.side
            .model_names
            .get(&(provider.to_string(), model.to_string()))
            .cloned()
            .unwrap_or_else(|| if model.is_empty() { i18n::t("Agent default").to_string() } else { model_or_default(model) })
    }

    pub(super) fn model_rows(&self, provider: &str, current: &str, pick: PickModel, cx: &mut Context<Self>) -> Vec<AnyElement> {
        let query = self.filter_search.read(cx).value().trim().to_lowercase();
        let mut rows = vec![
            div().px(px(10.)).py(px(4.)).child(Input::new(&self.filter_search).appearance(false).p_0()).into_any_element(),
            ui::menu_divider().mx(px(0.)).into_any_element(),
        ];
        let menu = self.side.model_menu.as_ref().filter(|m| m.provider == provider);
        let default_label = i18n::t("Agent default");
        let matches = |text: &str| query.is_empty() || text.to_lowercase().contains(&query);
        if matches("Agent default") || matches(default_label) {
            let efforts = menu.map(|m| m.default_efforts.clone()).unwrap_or_default();
            let pick = pick.clone();
            rows.push(
                text_pick_row("board-model-default", default_label, current.is_empty())
                    .on_click(cx.listener(move |this, _: &ClickEvent, _, cx| pick(this, String::new(), efforts.clone(), cx)))
                    .into_any_element(),
            );
        }
        if let Some(menu) = menu {
            let filtered: Vec<_> =
                menu.models.iter().filter(|m| !m.value.is_empty() && (matches(&m.name) || matches(&m.value) || matches(&m.upstream))).collect();
            let mut idx = 0usize;
            for (who, group) in by_upstream(provider, filtered, |m| &m.upstream) {
                if let Some(who) = who {
                    rows.push(ui::menu_label(&who).into_any_element());
                }
                for m in group {
                    let (value, efforts, pick) = (m.value.clone(), m.efforts.clone(), pick.clone());
                    rows.push(
                        text_pick_row(("board-model-row", idx), &m.name, m.value == current)
                            .on_click(cx.listener(move |this, _: &ClickEvent, _, cx| pick(this, value.clone(), efforts.clone(), cx)))
                            .into_any_element(),
                    );
                    idx += 1;
                }
            }
            if menu.loading && idx == 0 {
                rows.push(
                    div()
                        .px(px(10.))
                        .py(px(6.))
                        .text_size(px(12.))
                        .text_color(TEXT_3)
                        .child(i18n::tf("Loading {} models\u{2026}", &[&self.agent_name(provider)]))
                        .into_any_element(),
                );
            } else if idx == 0 && rows.len() == 2 {
                rows.push(div().px(px(10.)).py(px(6.)).text_size(px(12.)).text_color(TEXT_3).child(i18n::t("No matching models")).into_any_element());
            }
            if let Some(why) = &menu.failure {
                rows.push(
                    div().px(px(10.)).py(px(6.)).text_size(px(11.5)).text_color(TEXT_3).child(couldnt_list(&self.agent_name(provider), why)).into_any_element(),
                );
            }
        }
        rows
    }

    pub(super) fn effort_rows(&self, levels: &[String], current: &str, pick: PickEffort, cx: &mut Context<Self>) -> Vec<AnyElement> {
        let mut rows = Vec::with_capacity(levels.len() + 2);
        let default_pick = pick.clone();
        rows.push(
            text_pick_row("board-effort-default", i18n::t("Agent default"), current.is_empty())
                .on_click(cx.listener(move |this, _: &ClickEvent, _, cx| default_pick(this, String::new(), cx)))
                .into_any_element(),
        );
        let extra = (!current.is_empty() && !levels.iter().any(|l| l == current)).then(|| current.to_string());
        for (i, level) in extra.into_iter().chain(levels.iter().cloned()).enumerate() {
            let label = i18n::t(&effort_label(&level)).to_string();
            let chosen = level == current;
            let pick = pick.clone();
            rows.push(
                text_pick_row(("board-effort-row", i), &label, chosen)
                    .on_click(cx.listener(move |this, _: &ClickEvent, _, cx| pick(this, level.clone(), cx)))
                    .into_any_element(),
            );
        }
        rows
    }

    fn field_face(&self, surface: Surface, field: Field) -> (AnyElement, String) {
        let p = self.picks(surface);
        match field {
            Field::Project => (icon("folder", 12., TEXT_2).into_any_element(), self.repo_name(&p.values.folder)),
            Field::Agent => (theme::provider_icon(&p.values.provider, 13., TEXT_2).into_any_element(), self.agent_name(&p.values.provider)),
            Field::Model => {
                let sm = self.surface_models(surface);
                let label = if p.values.model.is_empty() {
                    i18n::t(if surface == Surface::Composer { "Model" } else { "Agent default" }).to_string()
                } else if !sm.model_name.is_empty() {
                    sm.model_name.clone()
                } else {
                    model_or_default(&p.values.model)
                };
                (icon("cpu", 12., TEXT_2).into_any_element(), label)
            }
            Field::Effort => {
                let label = if p.values.effort.is_empty() {
                    i18n::t(if surface == Surface::Composer { providers::known(&p.values.provider).effort_word } else { "Agent default" }).to_string()
                } else {
                    i18n::t(&effort_label(&p.values.effort)).to_string()
                };
                (icon("bulb", 12., TEXT_2).into_any_element(), label)
            }
            Field::Priority => (
                priority_glyph(p.values.priority).into_any_element(),
                if p.values.priority == 0 && surface == Surface::Composer {
                    i18n::t("Priority").to_string()
                } else {
                    priority_name(p.values.priority).to_string()
                },
            ),
            Field::Labels if surface == Surface::Page => (
                div()
                    .flex()
                    .flex_wrap()
                    .items_center()
                    .gap(px(5.))
                    .children(p.values.labels.iter().map(|label| self.label_tag(label)))
                    .child(
                        div()
                            .size(px(22.))
                            .flex()
                            .flex_none()
                            .items_center()
                            .justify_center()
                            .rounded(px(6.))
                            .border_1()
                            .border_color(SEPARATOR)
                            .child(icon("plus", 12., TEXT_2)),
                    )
                    .into_any_element(),
                String::new(),
            ),
            Field::Labels => {
                (icon("tag", 12., TEXT_2).into_any_element(), if p.values.labels.is_empty() { i18n::t("Labels").into() } else { p.values.labels.join(", ") })
            }
            Field::Base => (icon("branch", 12., TEXT_3).into_any_element(), p.values.base_label(p.branches())),
        }
    }

    fn pick_project(&mut self, surface: Surface, project: String, cx: &mut Context<Self>) {
        self.picks_mut(surface).values.set_folder(project.clone());
        cx.emit(BoardEvent::CloseMenus);
        cx.emit(BoardEvent::LoadBranches { surface, folder: project });
        self.picked(surface, cx);
    }

    fn field_rows(&self, surface: Surface, field: Field, cx: &mut Context<Self>) -> Vec<AnyElement> {
        let p = self.picks(surface);
        let pick = move |this: &mut Self, cx: &mut Context<Self>| {
            cx.emit(BoardEvent::CloseMenus);
            this.picked(surface, cx);
        };
        match field {
            Field::Project => self
                .side
                .pickable
                .iter()
                .cloned()
                .enumerate()
                .map(|(i, folder)| {
                    let chosen = folder == p.values.folder;
                    ui::menu_pick(("ticket-project-row", i), self.repo_tile_for(&folder, 14.), &self.repo_name(&folder), chosen)
                        .on_click(cx.listener(move |this, _: &ClickEvent, _, cx| this.pick_project(surface, folder.clone(), cx)))
                        .into_any_element()
                })
                .collect(),
            Field::Agent => listed_agents(&self.side.offered, &[&p.values.provider])
                .into_iter()
                .enumerate()
                .map(|(i, id)| {
                    let id = id.to_string();
                    self.agent_row(
                        &id,
                        ui::menu_pick(("ticket-agent-row", i), theme::provider_icon(&id, 13., TEXT_2), &self.agent_name(&id), id == p.values.provider),
                    )
                    .on_click(cx.listener(move |this, _: &ClickEvent, _, cx| {
                        this.picks_mut(surface).values.set_provider(id.clone());
                        cx.emit(BoardEvent::LaunchModels(id.clone()));
                        pick(this, cx);
                    }))
                    .into_any_element()
                })
                .collect(),
            Field::Model => {
                let choose: PickModel = Rc::new(move |this, model, efforts, cx| {
                    this.picks_mut(surface).values.set_model(model, &efforts);
                    pick(this, cx);
                });
                self.model_rows(&p.values.provider, &p.values.model, choose, cx)
            }
            Field::Effort => {
                let choose: PickEffort = Rc::new(move |this, level, cx| {
                    this.picks_mut(surface).values.effort = level;
                    pick(this, cx);
                });
                self.effort_rows(&self.surface_models(surface).efforts, &p.values.effort, choose, cx)
            }
            Field::Priority => PRIORITIES
                .into_iter()
                .enumerate()
                .map(|(i, n)| {
                    ui::menu_pick(("ticket-priority-row", i), priority_glyph(n), priority_name(n), n == p.values.priority)
                        .on_click(cx.listener(move |this, _: &ClickEvent, _, cx| {
                            this.picks_mut(surface).values.priority = n;
                            pick(this, cx);
                        }))
                        .into_any_element()
                })
                .collect(),
            Field::Labels => {
                let toggle = Rc::new(move |this: &mut Self, label: String, on: bool, cx: &mut Context<Self>| {
                    this.picks_mut(surface).values.set_label(&label, on);
                    this.picked(surface, cx);
                });
                self.label_rows(&|label| p.values.labels.iter().any(|l| l == label), toggle, cx)
            }
            Field::Base => {
                let current = p.values.base_label(p.branches());
                p.branches()
                    .iter()
                    .enumerate()
                    .map(|(i, b)| {
                        let b = b.clone();
                        ui::menu_pick(("ticket-base-row", i), icon("branch", 12., TEXT_3), &b, b == current)
                            .on_click(cx.listener(move |this, _: &ClickEvent, _, cx| {
                                this.picks_mut(surface).values.base = b.clone();
                                pick(this, cx);
                            }))
                            .into_any_element()
                    })
                    .collect()
            }
        }
    }

    fn picked(&mut self, surface: Surface, cx: &mut Context<Self>) {
        if surface == Surface::Page {
            self.save_page_soon(cx);
        }
        cx.notify();
    }

    /// The field and its anchored choices.
    pub(super) fn field_chip(&self, surface: Surface, field: Field, cx: &mut Context<Self>) -> Div {
        let menu = Menu::Pick(surface, field);
        let open = self.menu.as_ref() == Some(&menu);
        let (lead, value) = self.field_face(surface, field);
        let id = SharedString::from(format!("ticket-chip-{surface:?}-{field:?}"));
        let chip = match surface {
            Surface::Composer => div()
                .h(px(24.))
                .px(px(8.))
                .flex()
                .flex_none()
                .items_center()
                .gap(px(6.))
                .max_w(px(180.))
                .rounded(px(12.))
                .bg(FILL_2)
                .border_1()
                .border_color(SEPARATOR)
                .text_size(px(12.))
                .line_height(px(16.))
                .text_color(TEXT_BODY)
                .whitespace_nowrap(),
            Surface::Page => div()
                .min_h(px(24.))
                .w_full()
                .px(px(6.))
                .flex()
                .items_center()
                .gap(px(7.))
                .rounded(px(8.))
                .text_size(px(12.))
                .line_height(px(16.))
                .text_color(TEXT_BODY),
        };
        let chip = chip
            .id(id)
            .cursor_pointer()
            .when(surface == Surface::Composer, |d| d.hover(|s| s.bg(FILL_2).text_color(TEXT)).when(open, |d| d.bg(FILL_2).text_color(TEXT)))
            .child(lead)
            .children((!value.is_empty()).then(|| div().min_w_0().truncate().when(field == Field::Base, |d| d.font_family(MONO)).child(value)));
        let chip = ui::popover_trigger(chip, open, cx.listener(move |this, _: &MouseDownEvent, _, cx| this.toggle_board_menu(menu.clone(), cx)));
        let width = if field == Field::Model { 280. } else { 240. };
        let popup = open.then(|| {
            ui::dropdown(
                30.,
                ui::menu_in(
                    "ticket-pick-in",
                    self.popup("ticket-pick-menu", width, cx).max_h(px(320.)).overflow_y_scroll().children(self.field_rows(surface, field, cx)),
                ),
            )
        });
        div().relative().when(surface == Surface::Page, |d| d.flex_1().min_w_0()).child(chip).children(popup)
    }
}
