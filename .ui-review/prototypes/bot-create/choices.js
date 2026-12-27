import { $, $$, h, ic, esc, menu } from './kit.js';
import { COATS, LAMPS, WEARS, lamp, mascot } from './mascot.js';

export const COMPUTERS = [{ id: 'This Mac', icon: 'machine-laptop' }, { id: 'Mac mini', icon: 'machine-mini' }, { id: 'build-01', icon: 'machine-server' }];
export const PROJECTS = [{ id: '', t: 'No project', icon: 'folder' }, ...['field-notes', 'notes-api', 'website', 'design-kit'].map((id) => ({ id, icon: 'folder' }))];
export const AGENTS = [{ id: 'Claude Code', icon: 'claude' }, { id: 'Codex', icon: 'openai' }];
export const ACCESS = [{ id: 'Ask', s: 'Ask before commands and file changes.' }, { id: 'Edits', s: 'Auto-approve edits, ask before other actions.' }, { id: 'Auto', s: 'A reviewer model approves or denies actions.' }, { id: 'Full', s: 'Skip every approval.', warn: true }].map((a) => ({ ...a, icon: 'shield' }));
export const FIELDS = [['computer', 'Computer', COMPUTERS], ['project', 'Project', PROJECTS], ['agent', 'Agent', AGENTS], ['access', 'Access', ACCESS]];
export const DEFAULTS = { computer: 'This Mac', project: '', agent: 'Claude Code', access: 'Auto' };
const named = (list, id) => list.find((o) => o.id === id);
export const shown = (key, id) => { const o = named(FIELDS.find((f) => f[0] === key)[2], id); return { text: o.t || o.id, icon: o.icon, warn: o.warn }; };
export const summary = (b) => FIELDS.map(([k]) => shown(k, b[k]).text).join(' · ');

export const optionMenu = (trigger, key, bot, changed, o) => menu(trigger, FIELDS.find((f) => f[0] === key)[2].map((c) => ({ t: c.t || c.id, s: c.s, icon: c.icon, warn: c.warn, on: bot[key] === c.id, pick: () => { bot[key] = c.id; changed(key); } })), o);

/** Computer, project, agent and access, one per row. */
export function optionRows(bot, changed) {
  const box = h('<div class="opts"></div>');
  const draw = () => { for (const [k] of FIELDS) { const s = shown(k, bot[k]), b = $(`[data-k=${k}]`, box); $('.ov', b).innerHTML = `${ic(s.icon, 14)}<span>${esc(s.text)}</span>`; b.classList.toggle('warn', !!s.warn); } };
  box.innerHTML = FIELDS.map(([k, t]) => `<button class="opt" data-k="${k}" aria-haspopup="menu"><span class="ot">${t}</span><span class="ov"></span>${ic('chevron-down', 13)}</button>`).join('');
  box.addEventListener('click', (e) => { const b = e.target.closest('.opt'); if (b) optionMenu(b, b.dataset.k, bot, (k) => { draw(); changed?.(k); }, { align: 'end' }); });
  draw(); box.redraw = draw;
  return box;
}

const pickOne = (o) => Object.keys(o)[Math.floor(Math.random() * Object.keys(o).length)];
export function shuffled(not) {
  let l; do l = { body: pickOne(COATS), light: pickOne(LAMPS), wear: pickOne(WEARS) }; while (l.body === not?.body || l.wear === not?.wear);
  return l;
}

/** Coat, light and what it wears, all in one small panel. `look` is changed in place. */
export function wardrobe(look, changed) {
  const box = h('<div class="wardrobe"></div>');
  const row = (key, title, names, cell) => `<section><h4>${title}<em data-name="${key}"></em></h4><div class="cells ${key}" role="radiogroup" aria-label="${title}">${Object.entries(names).map(([id, t]) => `<button role="radio" class="cell" data-key="${key}" data-id="${id}" data-t="${t}" aria-label="${t}">${cell(id)}</button>`).join('')}</div></section>`;
  const wears = () => Object.keys(WEARS).map((w) => mascot({ ...look, wear: w }, 36, 'still tight poke="off"'));
  box.innerHTML = row('body', 'Coat', COATS, (id) => mascot({ body: id, light: look.light, wear: 'none' }, 34, 'still tight poke="off"'))
    + row('light', 'Light', LAMPS, (id) => `<i class="bulb" style="--c:${lamp(id)}"></i>`) + row('wear', 'Wears', WEARS, () => '')
    + `<button class="btn sm secondary shuffle">${ic('regenerate', 13)}Surprise me</button>`;
  const mark = () => {
    for (const c of $$('.cell', box)) { const on = look[c.dataset.key] === c.dataset.id; c.setAttribute('aria-checked', on); c.tabIndex = on ? 0 : -1; }
    for (const [k, names] of [['body', COATS], ['light', LAMPS], ['wear', WEARS]]) $(`[data-name=${k}]`, box).textContent = names[look[k]];
    const m = wears(); $$('.cell[data-key=wear]', box).forEach((c, i) => { c.innerHTML = m[i]; });
  };
  const pick = (c) => { look[c.dataset.key] = c.dataset.id; mark(); changed(); };
  box.addEventListener('click', (e) => {
    const c = e.target.closest('.cell'); if (c) pick(c);
    if (e.target.closest('.shuffle')) { Object.assign(look, shuffled(look)); mark(); changed(); }
  });
  box.addEventListener('pointerover', (e) => { const c = e.target.closest('.cell'); if (c) $(`[data-name=${c.dataset.key}]`, box).textContent = c.dataset.t; });
  box.addEventListener('pointerout', (e) => { const c = e.target.closest('.cell'); if (c) $(`[data-name=${c.dataset.key}]`, box).textContent = { body: COATS, light: LAMPS, wear: WEARS }[c.dataset.key][look[c.dataset.key]]; });
  box.addEventListener('keydown', (e) => {
    const c = e.target.closest('.cell'), d = { ArrowRight: 1, ArrowLeft: -1, ArrowDown: 7, ArrowUp: -7 }[e.key];
    if (!c || !d) return;
    e.preventDefault(); e.stopPropagation();
    const all = $$(`.cell[data-key=${c.dataset.key}]`, box), at = all.indexOf(c) + d;
    const next = all[at]; if (next) { next.focus(); pick(next); }
  });
  mark(); box.redraw = mark;
  return box;
}
