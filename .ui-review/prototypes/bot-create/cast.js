// Cast: pick who, then what. A row of ready-made characters under one spring you can throw, catch and stop.
import { $, h, ic, clamp, project, rubber, Spring, pushLayer, popover, calm } from './kit.js';
import { mascot } from './mascot.js';
import { DEFAULTS, optionRows, summary, wardrobe } from './choices.js';

const CAST = [
  { name: '', job: '', look: { body: 'mint', light: 'mint', wear: 'none' } },
  { name: 'Patch', job: 'Take bug reports, find the cause and fix them', look: { body: 'orange', light: 'amber', wear: 'hardhat' } },
  { name: 'Vera', job: 'Review my pull requests before anyone else does', look: { body: 'violet', light: 'mint', wear: 'glasses' } },
  { name: 'Quill', job: 'Write release notes from what was merged', look: { body: 'cream', light: 'coral', wear: 'beret' } },
  { name: 'Juno', job: 'Watch CI and fix what breaks', look: { body: 'sky', light: 'sky', wear: 'headphones' } },
  { name: 'Sprig', job: 'Keep our packages up to date', look: { body: 'moss', light: 'leaf', wear: 'sprout' } },
  { name: 'Remy', job: 'Tidy old code, one small pull request at a time', look: { body: 'pink', light: 'amber', wear: 'scarf' } },
  { name: 'Luna', job: 'Answer questions about how our code works', look: { body: 'ink', light: 'lilac', wear: 'beanie' } },
];
const SIZE = 224, NEAR = 206, FAR = 128;

export function cast(win, scope) {
  let sheet = null, kept = null;
  const fresh = () => ({ people: CAST.map((c) => ({ ...c, look: { ...c.look } })), bot: { ...DEFAULTS }, typed: { name: null, job: null }, at: 1 });
  const open = () => { if (sheet) sheet.open(); else sheet = build(win, scope, kept ||= fresh(), (made) => { sheet = null; if (made) kept = null; }); };
  scope.on(win.plus, 'click', open); open();
}

function build(win, scope, kept, gone) {
  const { people, bot, typed } = kept;
  const root = h(`<div class="flow cast"><div class="fscrim"></div><section class="sheet" role="dialog" aria-modal="true" aria-label="New bot">
    <div class="cglow"></div><header><h2>New bot</h2><button class="shut" aria-label="Close">${ic('x', 15)}</button></header>
    <div class="stage" tabindex="0" role="listbox" aria-label="Characters">${people.map((p, i) => `<div class="actor" role="option" data-i="${i}" aria-label="${p.name || 'Your own'}">${mascot(p.look, SIZE, 'still')}</div>`).join('')}</div>
    <div class="dress"><button class="btn sm glass" aria-haspopup="dialog">${ic('palette', 13)}Dress up</button></div>
    <div class="words"><input class="name" maxlength="40" placeholder="Name it" aria-label="Name" autocomplete="off" spellcheck="false"><textarea class="job" rows="2" placeholder="What is it for?" aria-label="What is it for?" spellcheck="false"></textarea><p class="hint" role="alert"></p></div>
    <footer><button class="btn ghost where" aria-haspopup="dialog">${ic('sliders', 14)}<span></span></button><button class="btn primary make"></button></footer></section></div>`);
  document.body.append(root); win.el.inert = true;
  const at = (s) => $(s, root), sheet = at('.sheet'), stage = at('.stage'), name = at('.name'), job = at('.job'), actors = [...root.querySelectorAll('.actor')];
  let made = false, now = -1, end = () => {};

  const show = () => { at('.where span').textContent = summary(bot); at('.make').textContent = name.value.trim() ? `Create ${name.value.trim()}` : 'Create'; };
  const face = () => $('zoe-mascot', actors[now]);
  const enter = (i) => {
    if (i === now) return;
    if (now >= 0) face().live = false;
    now = kept.at = i; const p = people[i];
    actors.forEach((a, n) => a.setAttribute('aria-selected', n === i));
    name.value = typed.name ?? p.name; job.value = typed.job ?? p.job; at('.hint').textContent = '';
    root.style.setProperty('--coat', `var(--coat-${p.look.body})`); show();
  };
  const pos = new Spring(0, (p) => {
    const i = clamp(Math.round(p), 0, people.length - 1), off = Math.abs(p - i); enter(i);
    actors.forEach((a, n) => {
      const d = n - p, m = Math.abs(d), x = Math.sign(d) * (m < 1 ? m * NEAR : NEAR + (m - 1) * FAR), s = 1 - .5 * Math.min(1, m) - .1 * clamp(m - 1, 0, 1);
      a.style.transform = `translateX(${x}px) scale(${s})`; a.style.opacity = clamp(1 - (m - .6) * .42, 0, 1); a.style.zIndex = 20 - Math.round(m * 2); a.style.visibility = m > 3.1 ? 'hidden' : '';
    });
    const clear = clamp(1 - off * 2.6, 0, 1);
    name.style.opacity = typed.name == null ? clear : 1; job.style.opacity = typed.job == null ? clear : 1; at('.cglow').style.opacity = clear;
  }, { response: .42 });
  const settle = () => { const f = face(); f.live = true; f.setAttribute('gaze', ''); f.play('hello'); };
  const goto = (i, o = {}) => { i = clamp(i, 0, people.length - 1); pos.go(i, { ...o, done: settle }); };

  /* drag: 1:1, thrown on, caught mid-flight, soft at both ends */
  let drag = null;
  const pull = (p) => { const over = p < 0 ? p : p > people.length - 1 ? p - people.length + 1 : 0; return over ? p - over + rubber(over * NEAR, 520) / NEAR : p; };
  stage.addEventListener('pointerdown', (e) => {
    if (e.button) return;
    const caught = Math.abs(pos.v) > .15; pos.stop(); stage.setPointerCapture(e.pointerId);
    drag = { x: e.clientX, from: pos.x, moved: caught, hist: [[e.timeStamp, e.clientX]], hit: e.target.closest('.actor') };
  });
  stage.addEventListener('pointermove', (e) => {
    if (!drag) return;
    const dx = e.clientX - drag.x;
    if (!drag.moved && Math.abs(dx) < 6) return;
    if (!drag.moved) { drag.moved = true; drag.x = e.clientX; stage.classList.add('held'); return; }
    drag.hist.push([e.timeStamp, e.clientX]); drag.hist = drag.hist.filter((q) => e.timeStamp - q[0] < 90);
    pos.set(pull(drag.from - (e.clientX - drag.x) / NEAR));
  });
  const drop = (e) => {
    if (!drag) return;
    const d = drag; drag = null; stage.classList.remove('held');
    if (!d.moved) { const i = d.hit ? +d.hit.dataset.i : now; if (i === now && Math.abs(pos.x - now) < .01) { face().play('hello'); return; } goto(i); return; }
    const a = d.hist[0], b = d.hist.at(-1), v = e.timeStamp - b[0] > 80 || b[0] === a[0] ? 0 : (b[1] - a[1]) / (b[0] - a[0]) * 1000;
    const speed = -v / NEAR, aim = Math.round(pos.x + project(speed, .994));
    goto(clamp(aim, now - 4, now + 4), { v: speed, damping: Math.abs(speed) > 1.5 ? .82 : 1, response: Math.abs(speed) > 1.5 ? .5 : .4 });
  };
  stage.addEventListener('pointerup', drop); stage.addEventListener('pointercancel', drop);
  let rest = 0;
  stage.addEventListener('wheel', (e) => {
    e.preventDefault(); const d = Math.abs(e.deltaX) > Math.abs(e.deltaY) ? e.deltaX : e.deltaY;
    pos.set(clamp(pos.x + d / NEAR * .7, -.3, people.length - .7)); clearTimeout(rest); rest = setTimeout(() => goto(Math.round(pos.x)), 110);
  }, { passive: false });
  stage.addEventListener('keydown', (e) => {
    const d = { ArrowLeft: -1, ArrowRight: 1 }[e.key];
    if (d) { e.preventDefault(); e.stopPropagation(); goto(Math.round(pos.to) + d); }
    if (e.key === 'Enter') { e.preventDefault(); make(); }
  });

  name.addEventListener('input', () => { typed.name = name.value || null; at('.hint').textContent = ''; show(); if (name.value.length === 1) face().play('hello'); });
  job.addEventListener('input', () => { typed.job = job.value || null; });
  const watch = (e) => { const r = e.target.getBoundingClientRect(); face().lookAt(r.x + r.width / 2, r.y + 20); };
  name.addEventListener('focus', watch); job.addEventListener('focus', watch);
  const enterMakes = (e) => { if (e.key === 'Enter' && !e.shiftKey && !e.isComposing) { e.preventDefault(); if (e.target === name && !job.value.trim()) job.focus(); else make(); } };
  name.addEventListener('keydown', enterMakes); job.addEventListener('keydown', enterMakes);
  $('.dress button', root).addEventListener('click', (e) => popover(e.currentTarget, wardrobe(people[now].look, () => { face().dress(people[now].look); root.style.setProperty('--coat', `var(--coat-${people[now].look.body})`); }), { label: 'Dress up' }));
  at('.where').addEventListener('click', (e) => popover(e.currentTarget, optionRows(bot, show), { up: true, align: 'start', label: 'Where and how it runs' }));

  /* the sheet grows out of + and goes back into it */
  const r = win.plus.getBoundingClientRect(), s = sheet.getBoundingClientRect(), dx = r.x + r.width / 2 - s.x - s.width / 2, dy = r.y + r.height / 2 - s.y - s.height / 2;
  let drawer = null;
  const gate = new Spring(0, (t) => {
    at('.fscrim').style.opacity = clamp(t, 0, 1); sheet.style.opacity = clamp(t * 2.2, 0, 1);
    sheet.style.transform = calm.matches ? '' : `translate(${dx * (1 - t)}px,${dy * (1 - t)}px) scale(${.08 + .92 * t})`;
  }, { response: .4 });
  const close = () => { drawer?.(); drawer = null; win.el.inert = false; root.inert = true; gate.go(0, { response: .3, done: end }); win.plus.focus({ preventScroll: true }); };
  const openUp = () => { root.inert = false; win.el.inert = true; drawer ||= pushLayer({ close }); gate.go(1, { response: .4 }); stage.focus({ preventScroll: true }); };
  end = () => { clearTimeout(rest); gate.stop(); pos.stop(); root.remove(); gone(made); };
  at('.shut').addEventListener('click', close); at('.fscrim').addEventListener('click', close); at('.make').addEventListener('click', () => make());

  function make() {
    const called = name.value.trim();
    if (!called) { at('.hint').textContent = 'Give it a name first'; face().play('oops'); scope.after(900, () => face()?.play('idle')); name.focus(); return; }
    made = true; drawer?.(); drawer = null; win.el.inert = false; root.inert = true;
    win.land({ ...bot, id: `new-${Date.now()}`, name: called, job: job.value.trim(), look: { ...people[now].look } }, face());
    root.classList.add('leaving'); scope.after(calm.matches ? 0 : 260, end);
  }
  pos.set(kept.at); settle(); gate.set(0); openUp();
  scope.add(() => { win.el.inert = false; drawer?.(); end(); });
  return { open: openUp };
}
