// <zoe-mascot>: the wool Zoe of ../zoes-bot/zoe-bot.js, plus eyes that follow a point and things to wear that read at 28px.
import { ZoeBot, LIGHTS } from '../zoes-bot/zoe-bot.js';

export const COATS = { ink: 'Ink', slate: 'Slate', cream: 'Cream', amber: 'Amber', orange: 'Orange', red: 'Red', pink: 'Pink', violet: 'Violet', blue: 'Blue', sky: 'Navy', teal: 'Teal', mint: 'Mint', moss: 'Moss', clay: 'Clay' };
export const LAMPS = { mint: 'Mint', leaf: 'Leaf', sky: 'Sky', lilac: 'Lilac', rose: 'Rose', coral: 'Coral', amber: 'Amber' };
export const WEARS = { none: 'Nothing', beanie: 'Beanie', beret: 'Beret', hardhat: 'Hard hat', headphones: 'Headphones', glasses: 'Glasses', scarf: 'Scarf', sprout: 'Sprout' };
export const lamp = (k) => LIGHTS[k];

const FUR = new URL('../zoes-bot/wool.webp', import.meta.url).href;
const mix = (a, b, t) => [0, 1, 2].map((i) => Math.round(parseInt(a.slice(1 + i * 2, 3 + i * 2), 16) * (1 - t) + parseInt(b.slice(1 + i * 2, 3 + i * 2), 16) * t).toString(16).padStart(2, '0')).join('');
const ramp = (c) => [mix(c, '#0c0a14', .82), mix(c, '#0c0a14', .5), mix(c, '#0c0a14', .1), mix(c, '#ffffff', .3), mix(c, '#ffffff', .74)];
const tint = (id, r) => `<filter id="${id}" color-interpolation-filters="sRGB"><feComponentTransfer>${[...'RGB'].map((ch, i) => `<feFunc${ch} type="table" tableValues="${r.map((h) => (parseInt(h.slice(i * 2, i * 2 + 2), 16) / 255).toFixed(3)).join(' ')}"/>`).join('')}</feComponentTransfer></filter>`;
const knit = (id, clip, box, f) => `<clipPath id="${id}"><path d="${clip}"/></clipPath><g clip-path="url(#${id})"><image x="${box[0]}" y="${box[1]}" width="${box[2]}" height="${box[3]}" href="${FUR}" filter="url(#${f})" preserveAspectRatio="none"/></g>`;

const DOME = '<clipPath id="dome"><path d="M31 130C31 72 62 48 104 48C148 48 176 80 176 128Q172 146 160 150H54Q38 146 31 130Z"/></clipPath>';
const shade = (d, w) => `${DOME}<path clip-path="url(#dome)" d="${d}" transform="translate(0 7)" fill="none" stroke="#000" stroke-opacity=".28" stroke-width="${w}"/>`;

const WEAR = {
  beanie: () => shade('M30 92Q104 44 178 90', 15)
    + knit('cap', 'M0 -10H210V96Q104 44 0 98Z', [14, 22, 178, 156], 'w1')
    + knit('brim', 'M23 90C21 82 27 76 35 73Q104 40 173 71C181 74 187 80 185 88L182 97C180 101 175 101 171 98Q104 62 37 100C33 103 28 102 26 98Z', [-20, 2, 248, 230], 'w2'),
  beret: () => `<ellipse cx="92" cy="66" rx="60" ry="12" transform="rotate(-9 92 66)" opacity=".3"/>`
    + knit('cap', 'M24 66C14 34 62 14 104 16C150 18 172 40 158 58C146 74 40 88 24 66Z', [2, 2, 178, 122], 'w1'),
  hardhat: () => `<defs><linearGradient id="hat" x1=".2" x2=".5" y2="1"><stop stop-color="#ffe08a"/><stop offset=".45" stop-color="#ffc02e"/><stop offset="1" stop-color="#d98a00"/></linearGradient></defs>
    ${shade('M22 86Q104 42 186 84', 13)}
    <path d="M36 80C38 36 72 15 104 15C138 15 170 36 172 78Q104 48 36 80Z" fill="url(#hat)"/>
    <path d="M90 17Q104 12 119 17L121 60Q104 57 87 60Z" fill="#fff" opacity=".28"/><path d="M52 58C58 40 70 30 82 26" fill="none" stroke="#fff" stroke-opacity=".7" stroke-width="5" stroke-linecap="round"/>
    <path d="M22 84Q104 42 186 82" fill="none" stroke="#e39a05" stroke-width="15" stroke-linecap="round"/><path d="M22 81Q104 39 186 79" fill="none" stroke="#ffd45c" stroke-width="7" stroke-linecap="round"/>`,
  headphones: (c) => `<path d="M30 104C28 20 176 18 176 102" fill="none" stroke="${c.metal}" stroke-width="11" stroke-linecap="round"/>
    <g stroke="rgba(0,0,0,.22)" stroke-width="2.5" fill="${c.light}"><rect x="12" y="84" width="29" height="54" rx="14"/><rect x="165" y="82" width="29" height="54" rx="14"/></g>
    <g fill="#fff" opacity=".45"><rect x="18" y="92" width="6" height="28" rx="3"/><rect x="171" y="90" width="6" height="28" rx="3"/></g>`,
  glasses: (c) => `<g transform="rotate(4 104 99)" stroke="${c.metal}" stroke-width="7" stroke-linecap="round" fill="none"><rect x="62" y="71" width="41" height="54" rx="19" fill="rgba(255,255,255,.12)"/><rect x="109" y="71" width="41" height="54" rx="19" fill="rgba(255,255,255,.12)"/><path d="M103 92q3-3 6 0M62 90l-19-6M150 90l17-6"/></g>`,
  scarf: () => shade('M28 132Q104 158 180 128', 16)
    + knit('tail', 'M126 134L156 130L163 166C163 174 138 179 134 172Z', [60, 40, 150, 160], 'w1')
    + knit('wrap', 'M23 122C20 116 26 112 32 115Q104 138 176 111C183 108 188 112 186 118L184 130C183 135 180 137 175 139Q104 164 33 143C28 141 26 139 25 134Z', [-20, -10, 248, 230], 'w2'),
  sprout: () => `<g transform="translate(74 50) scale(1.75) translate(-116 -39)"><path d="M116 42C104 36 96 24 98 12C110 13 119 26 116 42Z" fill="#7bd88f"/><path d="M116 42C117 28 130 18 144 22C140 36 129 42 116 42Z" fill="#4fae62"/><path d="M103 19Q111 28 116 41M137 27Q126 31 116 41" stroke="#fff" stroke-opacity=".45" stroke-width="1.4" fill="none"/></g>`,
};
const HATS = new Set(['beanie', 'beret', 'hardhat']);

export class ZoeMascot extends ZoeBot {
  g = [0, 0]; to = [0, 0];
  build() {
    super.build();
    const wear = this.getAttribute('wear') || 'none', r = ramp(this.c.light);
    this.$.acc.innerHTML = WEAR[wear] ? `<defs>${tint('w1', r)}${tint('w2', r.slice(1).concat('ffffff'))}</defs>${WEAR[wear](this.c)}` : '';
    this.eyewear = wear === 'glasses'; this.hat = HATS.has(wear);
    this.draw(performance.now() / 1000);
  }
  draw(now) {
    super.draw(now);
    if (!this.$) return;
    if (this.hat) this.$.antenna.setAttribute('transform', `${this.$.antenna.getAttribute('transform')} translate(2 -15)`);
    if (this.hasAttribute('still')) return;
    this.g = this.g.map((v, i) => v + (this.to[i] - v) * .2);
    if (Math.abs(this.g[0]) + Math.abs(this.g[1]) < .05) return;
    const at = `${this.$.eyes.getAttribute('transform')} translate(${this.g[0].toFixed(2)} ${this.g[1].toFixed(2)})`;
    this.$.eyes.setAttribute('transform', at);
    if (this.eyewear) this.$.acc.setAttribute('transform', at);
  }
  lookAt(x, y) {
    if (x == null) { this.to = [0, 0]; return; }
    const b = this.getBoundingClientRect(), dx = x - b.x - b.width / 2, dy = y - b.y - b.height / 2, d = Math.hypot(dx, dy) || 1, k = Math.min(1, d / 160);
    this.to = [dx / d * 10 * k - 2 * k, dy / d * 8 * k];
  }
  set live(on) {
    if (on === !this.hasAttribute('still')) return;
    this.disconnectedCallback(); this.toggleAttribute('still', !on); if (!on) this.s.name = 'idle';
    if (this.isConnected) this.connectedCallback();
  }
  /** Change clothes behind a squash, so the swap reads as one hop. */
  dress(look) {
    let changed = false;
    for (const k of ['body', 'light', 'wear']) if (look[k] && this.getAttribute(k) !== look[k]) { this.setAttribute(k, look[k]); changed = true; }
    if (changed) { this.build(); this.pokeAt = performance.now() / 1000; }
  }
}
customElements.define('zoe-mascot', ZoeMascot);
export const mascot = (look, size, attrs = '') => `<zoe-mascot body="${look.body}" light="${look.light}" wear="${look.wear || 'none'}" ${attrs} style="width:${size}px"></zoe-mascot>`;
