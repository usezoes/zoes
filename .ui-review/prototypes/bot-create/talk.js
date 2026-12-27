// Talk: no dialog. The new bot is already in the list, awake and asking; its first chat is how it is made.
import { $, h, ic, esc, calm, popover } from './kit.js';
import { COATS, WEARS, mascot } from './mascot.js';
import { DEFAULTS, optionRows, summary, wardrobe } from './choices.js';
import { read } from './read.js';

const JOBS = ['Take bug reports and fix them', 'Review my pull requests', 'Watch CI and fix what breaks', 'Write our release notes'];
const NEXT = ['Look through my open pull requests', 'Find the flakiest test and fix it', 'Tell me what changed since Friday'];
const wearing = (l) => `${COATS[l.body]}${l.wear === 'none' ? '' : `, with ${{ glasses: 'glasses', headphones: 'headphones' }[l.wear] || `a ${WEARS[l.wear].toLowerCase()}`}`}`;

export function talk(win, scope) {
  let draft = null, before = 'scout';
  const open = () => { if (draft) { win.select(draft.id); win.input.focus(); return; } before = win.at; draft = begin(win, scope, () => { draft = null; }); };
  win.onDrop = () => {
    const b = draft; if (!b) return; draft = null; b.gone = true;
    const row = $(`[data-id="${b.id}"]`, win.list).parentElement; row.classList.add('new'); row.inert = true;
    win.bots = win.bots.filter((x) => x !== b); if (win.at === b.id) win.select(before); scope.after(340, () => row.remove());
  };
  scope.on(win.plus, 'click', open); open();
}

function begin(win, scope, born) {
  const b = { ...DEFAULTS, id: `new-${Date.now()}`, name: '', draft: true, sub: 'Waiting for its first words', look: { body: 'slate', light: 'mint', wear: 'none' }, ask: 'Tell it what to do' };
  const view = b.view = h(`<div class="talk"><div class="thead"><div class="cglow"></div>${mascot(b.look, 150, 'state="sleep"')}<button class="btn sm glass skip" hidden>Skip the rest</button></div><div class="tmsgs"><div class="wmsgs"></div></div></div>`);
  const zoe = $('zoe-mascot', view), box = $('.wmsgs', view), skip = $('.skip', view), said = {};
  let step = 'job', role = null, dressed = false, extra = null;

  const put = (el) => { box.append(el); if (!calm.matches) el.animate([{ opacity: 0, transform: 'translateY(8px) scale(.98)' }, {}], { duration: 260, easing: 'cubic-bezier(.23,1,.32,1)' }); if (win.at === b.id) win.down(); return el; };
  const wear = () => { zoe.dress(b.look); view.style.setProperty('--coat', `var(--coat-${b.look.body})`); win.refresh(b); };
  const tell = (text, then) => {
    const dots = put(h('<p class="bub bot typing"><i></i><i></i><i></i></p>'));
    scope.after(520, () => { if (b.gone) return; dots.replaceWith(h(`<p class="bub bot">${esc(text)}</p>`)); then?.(); if (win.at === b.id) win.down(); });
  };
  const offer = (list, pick) => { extra = put(h(`<div class="offers">${list.map((t) => `<button class="starter-q">${esc(t)}</button>`).join('')}</div>`)); extra.addEventListener('click', (e) => { const q = e.target.closest('button'); if (q) pick(q.textContent); }); };
  const card = (body, label, go) => { extra = put(h(`<div class="tcard"></div>`)); extra.append(body, h(`<div class="tend"><button class="btn primary">${label}</button></div>`)); $('.tend button', extra).addEventListener('click', go); };
  const mine = (key, text) => {
    extra?.remove(); extra = null;
    said[key] = put(h(`<button class="bub me told" title="Change this"><span>${esc(text)}</span>${ic('pencil', 13)}</button>`)); said[key].addEventListener('click', () => change(key));
  };
  const heard = (text) => { const r = read(text); Object.assign(b, r.sets); return r; };

  const STEPS = {
    job: { ask: 'Tell it what to do', say: 'Hi, I am new here. What should I do for you?', show: () => offer(JOBS, answer), take(t) { const r = heard(t); role = r.role; b.job = b.sub = r.job; if (!dressed) Object.assign(b.look, role.look); mine('job', t); wear(); skip.hidden = false; return 'name'; } },
    name: { ask: 'Give it a name', say: 'I can do that. What will you call me?', show: () => offer([role.name, ...role.more], answer), take(t) { b.name = t.slice(0, 40); mine('name', b.name); win.refresh(b); zoe.play('hello'); return 'look'; } },
    look: { ask: 'Say a colour, or pick one', say: 'I like it. I dressed for the job, but you can change it.', show: () => card(wardrobe(b.look, () => { dressed = true; wear(); }), 'Keep this look', () => answer(wearing(b.look))),
      take(t) {
        const says = ([, n]) => new RegExp(`\\b${n}\\b`, 'i').test(t), coat = Object.entries(COATS).find(says), on = Object.entries(WEARS).find(says);
        if (!coat && !on) { extra?.remove(); extra = null; put(h(`<p class="bub me">${esc(t)}</p>`)); tell('I have no coat like that. Pick one here.', STEPS.look.show); return null; }
        if (coat) b.look.body = coat[0]; if (on) b.look.wear = on[0]; dressed = true; wear(); mine('look', wearing(b.look)); return 'place';
      } },
    place: { ask: 'Say where, or press Start', say: 'Last thing. This is where and how I will run.', show: () => card(optionRows(b, () => win.refresh(b)), 'Start', () => answer(summary(b))), take(t) { heard(t); mine('place', summary(b)); return 'done'; } },
  };
  const next = (to) => {
    if (!to) return; step = to; if (to === 'done') { finish(); return; }
    b.ask = STEPS[to].ask; if (win.at === b.id) win.head(b); const s = STEPS[to]; tell(s.say, () => { if (step === to) s.show(); });
  };
  const answer = (t) => { if (step !== 'done') next(STEPS[step].take(t)); };
  const finish = () => {
    step = 'done'; b.name ||= role.name; b.draft = false; b.ask = ''; b.onSay = null; skip.hidden = true; extra?.remove(); extra = null; win.refresh(b); zoe.play('celebrate'); born();
    tell(`${b.name} is ready. What is first?`, () => { extra = put(h(`<div class="offers">${NEXT.map((t) => `<button class="starter">${t}</button>`).join('')}</div>`)); const row = extra; const off = () => { row.remove(); win.form.removeEventListener('submit', off); }; row.addEventListener('click', (e) => { if (e.target.closest('button')) row.remove(); }); win.form.addEventListener('submit', off); });
  };
  /** Any answer can be changed where it was given, without starting over. */
  const change = (key) => {
    const el = said[key], text = $('span', el);
    if (key === 'look') { popover(el, wardrobe(b.look, () => { dressed = true; wear(); text.textContent = wearing(b.look); }), { align: 'end', label: 'Dress up' }); return; }
    if (key === 'place') { popover(el, optionRows(b, () => { text.textContent = summary(b); win.refresh(b); }), { align: 'end', label: 'Where and how it runs' }); return; }
    const edit = h('<input class="bub me edit" spellcheck="false">'); edit.value = text.textContent; edit.style.width = `${Math.max(el.offsetWidth + 24, 160)}px`; el.replaceWith(edit); edit.focus(); edit.select();
    let shut = false;
    const done = (keep) => {
      if (shut) return; shut = true; const v = edit.value.trim(); edit.replaceWith(el); if (!keep || !v) return;
      text.textContent = v;
      if (key === 'name') b.name = v.slice(0, 40);
      else { const r = heard(v); role = r.role; b.job = b.sub = r.job; if (!dressed) Object.assign(b.look, role.look); }
      wear();
    };
    edit.addEventListener('blur', () => done(true));
    edit.addEventListener('keydown', (e) => { if (e.key === 'Enter') done(true); if (e.key === 'Escape') { e.stopPropagation(); done(false); } });
  };

  b.onSay = answer; skip.addEventListener('click', finish);
  const down = () => { if (win.at !== b.id) return; const r = win.input.getBoundingClientRect(); zoe.lookAt(r.x + 40 + Math.min(r.width, win.input.value.length * 8), r.y); };
  scope.on(win.input, 'input', down); scope.on(document, 'pointermove', (e) => { if (win.at === b.id) zoe.lookAt(e.clientX, e.clientY); });
  win.add(b); win.select(b.id); win.input.focus({ preventScroll: true });
  scope.after(420, () => { if (!b.gone) { zoe.play('hello'); next('job'); } });
  return b;
}
