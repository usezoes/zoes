import { $, $$, h, ic, esc, Spring, calm } from './kit.js';
import { mascot } from './mascot.js';
import { DEFAULTS } from './choices.js';

const STARTERS = ['Look through my open pull requests', 'Find the flakiest test and fix it', 'Tell me what changed since Friday'];
const seed = () => [
  { id: 'scout', name: 'Scout', time: '1m', needs: '3 threads need you', look: { body: 'blue', light: 'amber', wear: 'glasses' }, msgs: [
    ['bot', 'The dark mode flicker is fixed, and its pull request is open for you to look at.'], ['me', 'Nice. The crash happens on shared notes too'], ['note', 'Passed to <b>Crash opening a note offline</b> 13:36'],
    ['bot', 'Passed that on.'], ['bot', 'Uploads stall at 99% on slow networks. I can turn the fix on for everyone, or behind a flag first. Which one?']] },
  { id: 'tally', name: 'Tally', time: '3h', sub: 'Eleven pull requests: six fixes, three features, two chores', look: { body: 'teal', light: 'coral', wear: 'beret' }, msgs: [['me', 'What did we merge this week?'], ['bot', 'Eleven pull requests: six fixes, three features, two chores. The biggest is offline notes.']] },
  { id: 'pico', name: 'Pico', time: '2d', sub: 'Paused', look: { body: 'clay', light: 'leaf', wear: 'none' }, state: 'sleep', msgs: [['bot', 'All 214 packages are up to date. I will wait here until you wake me.']] },
].map((b) => ({ ...DEFAULTS, project: 'field-notes', ...b }));

export class Win {
  constructor(root, scope) {
    this.scope = scope; this.bots = seed(); this.at = 'scout';
    root.innerHTML = `<div class="win"><div class="lights" aria-hidden="true"><i></i><i></i><i></i></div>
      <nav class="wrail" aria-hidden="true">${['home', 'radar', 'blocks', 'bolt', 'bot'].map((n) => `<span class="${n === 'bot' ? 'on' : ''}">${ic(n, 17)}</span>`).join('')}<span class="last">${ic('settings', 17)}</span></nav>
      <aside class="wside"><header><span class="dim">${ic('sidebar-collapse', 16)}</span><b>Bots</b><span class="dim end">${ic('layout-grid', 16)}</span><span class="dim">${ic('folder-plus', 16)}</span><button class="plus" aria-label="New bot" title="New bot">${ic('plus', 17)}</button></header><div class="wlist" role="listbox" aria-label="Bots"></div></aside>
      <main class="wpanel"><div class="wtabs"><span class="wtab"></span><span class="dim">${ic('plus', 15)}</span><span class="dim end">${ic('sidebar-right', 16)}</span></div><div class="wchat"></div>
        <form class="wcomposer"><span class="round">${ic('plus', 15)}</span><input aria-label="Message" autocomplete="off" spellcheck="false"><span class="model"></span><button class="send" aria-label="Send">${ic('arrow-up', 16)}</button></form></main></div>`;
    this.el = $('.win', root); this.plus = $('.plus', root); this.list = $('.wlist', root); this.chat = $('.wchat', root); this.form = $('.wcomposer', root); this.input = $('input', this.form);
    this.list.addEventListener('click', (e) => { const r = e.target.closest('.wrow'); if (e.target.closest('.wdrop')) this.onDrop?.(r.dataset.id); else if (r) this.select(r.dataset.id); });
    this.form.addEventListener('submit', (e) => { e.preventDefault(); const t = this.input.value.trim(); if (!t) return; this.input.value = ''; this.say(t); });
    this.input.addEventListener('input', () => this.form.classList.toggle('has', !!this.input.value.trim()));
    this.chat.addEventListener('click', (e) => { const c = e.target.closest('.starter'); if (c) this.say(c.textContent); });
    scope.on(document, 'pointermove', (e) => { for (const m of $$('zoe-mascot[gaze]')) m.lookAt(e.clientX, e.clientY); });
    this.rows(); this.select('scout');
  }
  bot(id = this.at) { return this.bots.find((b) => b.id === id); }
  row(b) {
    return `<div class="wrow" role="option" data-id="${b.id}" aria-selected="${b.id === this.at}"><span class="wface">${mascot(b.look, 32, `still tight poke="off" state="${b.state || 'idle'}"`)}</span><span class="wmain"><span class="wtop"><b>${esc(b.name || 'New bot')}</b><time>${b.time || ''}</time></span><span class="wsub ${b.needs ? 'needs' : ''}">${b.needs ? `<i></i>${b.needs}` : esc(b.sub || '')}</span></span>${b.draft ? `<button class="wdrop" aria-label="Discard this bot" title="Discard">${ic('x', 13)}</button>` : ''}</div>`;
  }
  rows() { this.list.innerHTML = this.bots.map((b) => `<div class="wslot">${this.row(b)}</div>`).join(''); }
  refresh(b) { const r = $(`[data-id="${b.id}"]`, this.list); if (r) r.outerHTML = this.row(b); if (b.id === this.at) this.head(b); }
  head(b) {
    $('.wtab', this.el).innerHTML = `${mascot(b.look, 18, 'still tight poke="off"')}<span>${esc(b.name || 'New bot')}</span>`;
    this.input.placeholder = b.ask || `Message ${b.name}`;
    $('.model', this.form).innerHTML = `${ic(b.agent === 'Codex' ? 'openai' : 'claude', 15)}<span>${b.agent === 'Codex' ? 'GPT-5.4' : 'Opus'}</span>`;
  }
  select(id) {
    this.at = id; const b = this.bot(id);
    for (const r of $$('.wrow', this.list)) r.setAttribute('aria-selected', r.dataset.id === id);
    this.head(b);
    this.chat.replaceChildren(b.view || (b.msgs?.length ? h(`<div class="wmsgs">${b.msgs.map((m) => this.msg(m)).join('')}</div>`) : this.hello(b)));
    for (const n of [this.chat, $('.tmsgs', this.chat)]) if (n) n.scrollTop = n.scrollHeight;
  }
  msg([who, text]) { return who === 'note' ? `<p class="wnote">${ic('corner-down-right', 14)}<span>${text}</span></p>` : `<p class="bub ${who}">${esc(text)}</p>`; }
  hello(b) {
    return h(`<div class="whello">${mascot(b.look, 132, 'gaze class="big"')}<h2>${esc(b.name)}</h2><p>${esc(b.job || '')}</p><small>Runs ${b.agent} on ${b.computer}${b.project ? ` in ${b.project}` : ''}</small><div class="starters">${STARTERS.map((s) => `<button class="starter">${s}</button>`).join('')}</div></div>`);
  }
  say(text) {
    const b = this.bot(); this.form.classList.remove('has');
    if (b.onSay) { b.onSay(text); return; }
    (b.msgs ||= []).push(['me', text]); b.needs = ''; b.sub = 'Working'; b.time = 'now'; this.refresh(b);
    if (b.view) $('.wmsgs', b.view).append(h(this.msg(['me', text]))); else this.select(b.id);
    const dots = h('<p class="bub bot typing"><i></i><i></i><i></i></p>'); $('.wmsgs', this.chat).append(dots); this.down();
    this.scope.after(1100, () => {
      const said = 'On it. I started a thread for this, and I will write here when there is something to look at.';
      b.msgs.push(['bot', said]); b.sub = said; this.refresh(b);
      if (b.view) { dots.replaceWith(h(this.msg(['bot', said]))); this.down(); } else if (this.at === b.id) this.select(b.id);
    });
  }
  down() { for (const n of [this.chat, $('.tmsgs', this.chat)]) if (n) n.scrollTo({ top: 1e6, behavior: calm.matches ? 'auto' : 'smooth' }); }
  /** Puts `b` on top of the list; its row opens the space it needs. */
  add(b) {
    b.time = 'now'; b.sub ||= b.job || 'Say hello'; this.bots.unshift(b);
    const slot = h(`<div class="wslot new">${this.row(b)}</div>`); this.list.prepend(slot); slot.offsetWidth; slot.classList.remove('new');
    const face = $('zoe-mascot', slot);
    if (!calm.matches) { face.live = true; face.play('appear'); this.scope.after(1500, () => { face.live = false; }); }
  }
  /** The bot stands where `from` stood and walks to its place in its own chat. */
  land(b, from) {
    const a = from.getBoundingClientRect(); this.add(b); this.select(b.id);
    const big = $('.big', this.chat), z = big.getBoundingClientRect();
    const fly = h(`<div class="fly">${mascot(b.look, z.width)}</div>`); document.body.append(fly); this.scope.add(() => fly.remove());
    big.style.visibility = 'hidden'; from.style.visibility = 'hidden';
    const at = { x: a.x, y: a.y, s: a.width / z.width };
    const draw = () => { fly.style.transform = `translate(${at.x}px,${at.y}px) scale(${at.s})`; };
    let left = 3;
    const done = () => { if (--left) return; fly.remove(); if (big.isConnected) { big.style.visibility = ''; big.play('hello'); } };
    for (const [k, to] of [['x', z.x], ['y', z.y], ['s', 1]]) {
      const s = new Spring(at[k], (v) => { at[k] = v; draw(); }, { response: k === 'y' ? .5 : .42 }); s.rest = k === 's' ? .001 : .2;
      this.scope.add(() => s.stop()); s.go(to, { done });
    }
    this.input.focus({ preventScroll: true });
  }
}
