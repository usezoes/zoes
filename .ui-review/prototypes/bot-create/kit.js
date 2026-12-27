import { ICONS } from '../zoes-bot/icons.js';

const OWN = {
  home: '<path d="M4 10.6 10.7 4.7a2 2 0 0 1 2.6 0L20 10.6V18a2.5 2.5 0 0 1-2.5 2.5h-11A2.5 2.5 0 0 1 4 18ZM9.5 20.5V15.5a1.5 1.5 0 0 1 1.5-1.5h2a1.5 1.5 0 0 1 1.5 1.5v5"/>',
  'sidebar-right': '<path d="M6 3H18C19.6569 3 21 4.34315 21 6V18C21 19.6569 19.6569 21 18 21H6C4.34315 21 3 19.6569 3 18V6C3 4.34315 4.34315 3 6 3ZM15 3V21"/>',
  'sidebar-collapse': '<path d="M6 3H18C19.6569 3 21 4.34315 21 6V18C21 19.6569 19.6569 21 18 21H6C4.34315 21 3 19.6569 3 18V6C3 4.34315 4.34315 3 6 3ZM9 3V21M16 9L13 12L16 15"/>',
};
export const ic = (n, s = 16) => {
  const i = ICONS[n] || (OWN[n] && [ICONS.x[0], OWN[n]]);
  if (!i) { console.error('no icon', n); return ''; }
  return `<svg class="ico" data-i="${n}" width="${s}" height="${s}" ${i[0]} aria-hidden="true">${i[1]}</svg>`;
};
export const esc = (s) => String(s).replace(/[&<>"]/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' }[c]));
export const h = (html) => { const t = document.createElement('template'); t.innerHTML = html.trim(); return t.content.firstElementChild; };
export const $ = (s, r = document) => r.querySelector(s);
export const $$ = (s, r = document) => [...r.querySelectorAll(s)];
export const clamp = (v, a, b) => Math.min(b, Math.max(a, v));
export const lerp = (a, b, t) => a + (b - a) * t;
export const calm = matchMedia('(prefers-reduced-motion: reduce)');
export const project = (v, d = .998) => (v / 1000) * d / (1 - d);
export const rubber = (over, size, c = .55) => (over * size * c) / (size + c * Math.abs(over));

/** What a variant started and has to stop when it is swapped out. */
export class Scope {
  undo = [];
  on(target, type, fn, opts) { target.addEventListener(type, fn, opts); this.undo.push(() => target.removeEventListener(type, fn, opts)); }
  after(ms, fn) { const id = setTimeout(fn, ms); this.undo.push(() => clearTimeout(id)); return id; }
  add(fn) { this.undo.push(fn); return fn; }
  end() { for (const fn of this.undo.splice(0).reverse()) fn(); }
}

const moving = new Set(); let raf = 0, last = 0;
function step(now) {
  const dt = Math.min(1 / 30, (now - last) / 1000 || 1 / 120); last = now;
  for (const s of [...moving]) s.step(dt);
  raf = moving.size ? requestAnimationFrame(step) : 0;
}
/** A spring in Apple's two words: damping (1 = no bounce) and response in seconds. It starts from where it is, at the speed it has. */
export class Spring {
  v = 0;
  constructor(x, draw, { damping = 1, response = .38 } = {}) { Object.assign(this, { x, to: x, draw, damping, response, damp: damping, resp: response }); }
  go(to, { v, damping = this.damping, response = this.response, done } = {}) {
    this.to = to; this.done = done; this.damp = damping; this.resp = response;
    if (v != null) this.v = v;
    if (calm.matches) { this.set(to); done?.(); return this; }
    moving.add(this); if (!raf) { last = performance.now(); raf = requestAnimationFrame(step); }
    return this;
  }
  set(x) { moving.delete(this); this.x = this.to = x; this.v = 0; this.draw(x); }
  stop() { moving.delete(this); this.v = 0; }
  step(dt) {
    const k = (2 * Math.PI / this.resp) ** 2, c = 4 * Math.PI * this.damp / this.resp, n = Math.ceil(dt * 480);
    for (let i = 0; i < n; i++) { this.v += (-k * (this.x - this.to) - c * this.v) * dt / n; this.x += this.v * dt / n; }
    if (Math.abs(this.x - this.to) < this.rest && Math.abs(this.v) < this.rest * 10) { moving.delete(this); this.x = this.to; this.v = 0; this.draw(this.x); this.done?.(); } else this.draw(this.x);
  }
  rest = .001;
}

/* Things that Esc or a press outside closes, the newest first. */
const open = [];
export const topLayer = () => open.at(-1);
export function pushLayer(l) { open.push(l); return () => { const i = open.indexOf(l); if (i >= 0) open.splice(i, 1); }; }
document.addEventListener('keydown', (e) => { if (e.key === 'Escape' && open.length) { e.preventDefault(); e.stopPropagation(); open.at(-1).close(); } }, true);
document.addEventListener('pointerdown', (e) => {
  for (let i = open.length - 1; i >= 0; i--) {
    const l = open[i];
    if (!l.pop || l.pop.contains(e.target) || l.trigger.contains(e.target)) return;
    l.close();
  }
}, true);
export const closeLayers = () => { while (open.length) { const l = open.pop(); l.pop?.remove(); l.off?.(); } };

/** A panel that grows out of `trigger`; a second press on the trigger closes it. */
export function popover(trigger, body, { up = false, align = 'center', label = '', onClose } = {}) {
  const held = open.find((l) => l.trigger === trigger);
  if (held) { held.close(); return null; }
  const pop = h(`<div class="zpop" role="dialog" aria-label="${esc(label)}"></div>`); pop.append(body); document.body.append(pop);
  const place = () => {
    const r = trigger.getBoundingClientRect(), w = pop.offsetWidth, ht = pop.offsetHeight;
    const above = (up && r.top - 8 - ht > 8) || (!up && r.bottom + 8 + ht > innerHeight - 8);
    const x = clamp(align === 'start' ? r.left : align === 'end' ? r.right - w : r.left + r.width / 2 - w / 2, 10, innerWidth - w - 10);
    pop.style.left = `${x}px`; pop.style.top = `${clamp(above ? r.top - 8 - ht : r.bottom + 8, 8, innerHeight - ht - 8)}px`;
    pop.style.transformOrigin = `${r.left + r.width / 2 - x}px ${above ? '100%' : '0'}`;
  };
  place(); pop.offsetWidth; pop.classList.add('in'); trigger.setAttribute('aria-expanded', 'true');
  const layer = { pop, trigger, off: () => trigger.removeAttribute('aria-expanded'), close() {
    drop(); while (open.some((l) => pop.contains(l.trigger))) open.find((l) => pop.contains(l.trigger)).close();
    layer.off(); pop.classList.remove('in'); pop.inert = true; setTimeout(() => pop.remove(), 160);
    if (pop.contains(document.activeElement) || document.activeElement === document.body) trigger.focus({ preventScroll: true });
    onClose?.();
  } };
  const drop = pushLayer(layer);
  return layer;
}

export function menu(trigger, items, o = {}) {
  const body = h(`<div class="menu-list" role="menu">${items.map((i, n) => `<button role="menuitemradio" aria-checked="${!!i.on}" class="mi ${i.warn ? 'warn' : ''}" data-n="${n}">${i.icon ? `<span class="mico">${ic(i.icon, 15)}</span>` : ''}<span class="mt"><span>${esc(i.t)}</span>${i.s ? `<small>${esc(i.s)}</small>` : ''}</span><span class="tick">${i.on ? ic('check', 14) : ''}</span></button>`).join('')}</div>`);
  const layer = popover(trigger, body, { align: 'start', ...o });
  if (!layer) return null;
  const rows = $$('.mi', body);
  body.addEventListener('click', (e) => { const b = e.target.closest('.mi'); if (b) { items[b.dataset.n].pick(); layer.close(); } });
  body.addEventListener('pointermove', (e) => e.target.closest('.mi')?.focus({ preventScroll: true }));
  body.addEventListener('keydown', (e) => {
    const at = rows.indexOf(document.activeElement), d = { ArrowDown: 1, ArrowUp: -1 }[e.key];
    if (d) { e.preventDefault(); e.stopPropagation(); rows[(at + d + rows.length) % rows.length].focus(); }
  });
  (rows.find((_, n) => items[n].on) || rows[0]).focus({ preventScroll: true });
  return layer;
}
