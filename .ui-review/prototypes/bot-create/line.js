// One line: say what it should do. The bot dresses, takes a name and finds its place while you type.
import { $, $$, h, ic, esc, clamp, Spring, pushLayer, popover, calm } from './kit.js';
import { COATS, WEARS, mascot } from './mascot.js';
import { DEFAULTS, FIELDS, optionMenu, shown, wardrobe } from './choices.js';
import { PLAIN, read } from './read.js';

const TRY = ['Fix crashes in field-notes as they are reported', 'Review my pull requests, and ask me first', 'Watch CI on the Mac mini and fix what breaks', 'Write release notes for the website', 'Keep the packages in notes-api up to date, with Codex'];

export function line(win, scope) {
  let bar = null, kept = '';
  const open = () => { if (bar) bar.open(); else bar = build(win, scope, kept, (text) => { bar = null; kept = text; }); };
  scope.on(win.plus, 'click', open); open();
}

function build(win, scope, start, gone) {
  const bot = { ...DEFAULTS, name: '', look: { ...PLAIN } }, mine = new Set();
  const root = h(`<div class="flow line"><div class="fscrim"></div><div class="lwrap"><div class="perch">${mascot(PLAIN, 148)}</div>
    <section class="bar" role="dialog" aria-modal="true" aria-label="New bot">
      <div class="lrow"><div class="lin"><div class="marks" aria-hidden="true"></div><input placeholder="What should your new bot do?" aria-label="What should your new bot do?" maxlength="160" autocomplete="off" spellcheck="false"></div><button class="send" aria-label="Create">${ic('arrow-up', 17)}</button></div>
      <div class="fold about"><div><div class="chips"></div><p class="keys"><kbd>↵</kbd> create <kbd>⇥</kbd> change details <kbd>esc</kbd> close</p></div></div>
      <div class="fold tries"><div><h4>Or start from one of these</h4>${TRY.map((t, i) => `<button class="try" tabindex="-1" data-i="${i}">${mascot(read(t).role.look, 30, 'still tight poke="off"')}<span>${t}</span></button>`).join('')}</div></div>
    </section></div></div>`);
  document.body.append(root); win.el.inert = true;
  const at = (s) => $(s, root), input = at('.lin input'), marks = at('.marks'), zoe = at('.perch zoe-mascot'), chips = at('.chips'), tries = $$('.try', root);
  let sel = -1, drawer = null, end = () => {};

  chips.innerHTML = `<label class="chip who"><span>Name</span><input maxlength="40" aria-label="Name" spellcheck="false"></label><button class="chip" data-k="look" aria-haspopup="dialog"></button>${FIELDS.map(([k]) => `<button class="chip" data-k="${k}" aria-haspopup="menu"></button>`).join('')}`;
  const who = $('.who input', chips);
  const wide = () => { who.style.width = `${Math.max(3, who.value.length + 1)}ch`; };
  const chip = (k, html, heard) => { const c = $(`[data-k=${k}]`, chips); if (c.dataset.now === html) return; c.innerHTML = html; if (c.dataset.now !== undefined && heard && !calm.matches) c.animate([{ background: 'var(--heard)', transform: 'scale(1.05)' }, {}], { duration: 700, easing: 'cubic-bezier(.23,1,.32,1)' }); c.dataset.now = html; };
  const draw = (heard) => {
    chip('look', `${ic('palette', 13)}${COATS[bot.look.body]}${bot.look.wear === 'none' ? '' : `, ${WEARS[bot.look.wear].toLowerCase()}`}`, heard);
    for (const [k] of FIELDS) { const s = shown(k, bot[k]); chip(k, `${ic(s.icon, 13)}${esc(s.text)}`, heard); $(`[data-k=${k}]`, chips).classList.toggle('warn', !!s.warn); }
    if (document.activeElement !== who) who.value = bot.name; wide();
  };
  const caret = () => {
    const probe = h(`<span style="visibility:hidden;position:absolute;white-space:pre">${esc(input.value.slice(0, input.selectionStart))}</span>`); marks.append(probe);
    const r = input.getBoundingClientRect(); zoe.lookAt(r.x + clamp(probe.offsetWidth - input.scrollLeft, 0, r.width), r.y + 30); probe.remove(); marks.style.transform = `translateX(${-input.scrollLeft}px)`;
  };
  const hear = () => {
    const text = input.value, has = !!text.trim(), r = read(text);
    root.classList.toggle('has', has); choose(-1);
    let out = '', i = 0; for (const [a, b] of r.marks) { out += esc(text.slice(i, a)) + `<mark>${esc(text.slice(a, b))}</mark>`; i = b; } marks.innerHTML = out + esc(text.slice(i));
    if (!mine.has('name')) bot.name = has ? r.role.name : '';
    if (!mine.has('look')) bot.look = { ...(has ? r.role.look : PLAIN) };
    for (const [k] of FIELDS) if (!mine.has(k)) bot[k] = r.sets[k] ?? DEFAULTS[k];
    bot.job = r.job; zoe.dress(bot.look); draw(true); caret();
  };
  const choose = (i) => {
    if (i === sel) return;
    sel = i; tries.forEach((t, n) => t.classList.toggle('sel', n === i));
    if (!input.value.trim() && !mine.has('look')) zoe.dress(i < 0 ? PLAIN : read(TRY[i]).role.look);
    if (i >= 0) { const r = tries[i].getBoundingClientRect(); zoe.lookAt(r.x + 180, r.y + 200); }
  };
  const take = (i) => { input.value = TRY[i]; input.focus(); input.setSelectionRange(1e3, 1e3); hear(); };

  input.addEventListener('input', hear); for (const t of ['keyup', 'click', 'focus', 'scroll']) input.addEventListener(t, caret);
  input.addEventListener('keydown', (e) => {
    const d = { ArrowDown: 1, ArrowUp: -1 }[e.key];
    if (d && !input.value.trim()) { e.preventDefault(); choose((sel + d + (sel < 0 && d < 0 ? 1 : 0) + TRY.length) % TRY.length); }
    if (e.key === 'Enter' && !e.isComposing) { e.preventDefault(); if (sel >= 0) take(sel); else make(); }
  });
  at('.tries').addEventListener('pointermove', (e) => { const t = e.target.closest('.try'); if (t) choose(+t.dataset.i); });
  at('.tries').addEventListener('pointerleave', () => choose(-1));
  at('.tries').addEventListener('click', (e) => { const t = e.target.closest('.try'); if (t) take(+t.dataset.i); });
  who.addEventListener('input', () => { bot.name = who.value.trim(); mine.add('name'); wide(); });
  who.addEventListener('focus', () => who.select()); who.addEventListener('keydown', (e) => { if (e.key === 'Enter') { e.preventDefault(); make(); } });
  who.addEventListener('blur', () => { if (!who.value.trim()) { mine.delete('name'); hear(); } });
  chips.addEventListener('click', (e) => {
    const c = e.target.closest('button.chip'); if (!c) return; const k = c.dataset.k;
    if (k === 'look') popover(c, wardrobe(bot.look, () => { mine.add('look'); zoe.dress(bot.look); draw(); }), { align: 'start', label: 'Dress up' });
    else optionMenu(c, k, bot, () => { mine.add(k); draw(); });
  });
  at('.send').addEventListener('click', () => make()); at('.fscrim').addEventListener('click', () => close());

  const r = win.plus.getBoundingClientRect(), wrap = at('.lwrap'), w = wrap.getBoundingClientRect(), dx = (r.x - w.x - w.width / 2) * .14, dy = (r.y - w.y) * .2;
  const gate = new Spring(0, (t) => { at('.fscrim').style.opacity = clamp(t, 0, 1); wrap.style.opacity = clamp(t * 1.6, 0, 1); if (!calm.matches) wrap.style.transform = `translate(${dx * (1 - t)}px,${dy * (1 - t)}px) scale(${.9 + .1 * t})`; }, { response: .3 });
  const up = new Spring(1, (t) => { at('.perch').style.transform = `translateY(${t * 96}px)`; }, { damping: .8, response: .42 });
  const close = () => { drawer?.(); drawer = null; win.el.inert = false; root.inert = true; up.go(1, { damping: 1, response: .24 }); gate.go(0, { response: .26, done: end }); win.plus.focus({ preventScroll: true }); };
  const openUp = () => { root.inert = false; win.el.inert = true; drawer ||= pushLayer({ close }); gate.go(1); up.go(0); input.focus({ preventScroll: true }); };
  let made = false;
  end = () => { gate.stop(); up.stop(); root.remove(); gone(made ? '' : input.value); };

  function make() {
    if (!input.value.trim()) { zoe.play('oops'); scope.after(700, () => zoe.play('idle')); input.focus(); if (!calm.matches) at('.bar').animate([{ transform: 'none' }, { transform: 'translateX(-7px)' }, { transform: 'translateX(5px)' }, { transform: 'translateX(-3px)' }, { transform: 'none' }], { duration: 320, easing: 'ease-out' }); return; }
    made = true; drawer?.(); drawer = null; win.el.inert = false; root.inert = true;
    win.land({ ...bot, id: `new-${Date.now()}`, look: { ...bot.look } }, zoe);
    root.classList.add('leaving'); scope.after(calm.matches ? 0 : 260, end);
  }
  input.value = start; gate.set(0); up.set(1); draw(); openUp(); hear();
  scope.add(() => { win.el.inert = false; drawer?.(); end(); });
  return { open: openUp };
}
