// Reads a sentence for who the bot is and where it works. A word list stands in for what the agent would do.
const ROLES = [
  { re: /\b(bugs?|crash\w*|broken|errors?|issues?)\b/gi, name: 'Patch', more: ['Mender', 'Rook'], look: { body: 'orange', light: 'amber', wear: 'hardhat' } },
  { re: /\b(review\w*|pull requests?|prs?)\b/gi, name: 'Vera', more: ['Judge', 'Otis'], look: { body: 'violet', light: 'mint', wear: 'glasses' } },
  { re: /\b(release notes|changelog|write|docs?|announce\w*|translate)\b/gi, name: 'Quill', more: ['Inky', 'Margo'], look: { body: 'cream', light: 'coral', wear: 'beret' } },
  { re: /\b(ci|builds?|flak\w+|tests?|deploys?|logs?)\b/gi, name: 'Juno', more: ['Echo', 'Tower'], look: { body: 'sky', light: 'sky', wear: 'headphones' } },
  { re: /\b(packages?|dependenc\w+|upgrad\w+|versions?)\b/gi, name: 'Sprig', more: ['Fern', 'Basil'], look: { body: 'moss', light: 'leaf', wear: 'sprout' } },
  { re: /\b(tidy|refactor\w*|clean\w*|old code|dead code)\b/gi, name: 'Remy', more: ['Dusty', 'Moss'], look: { body: 'pink', light: 'amber', wear: 'scarf' } },
  { re: /\b(questions?|answers?|explain\w*|how|teach|find out)\b/gi, name: 'Luna', more: ['Sage', 'Owl'], look: { body: 'ink', light: 'lilac', wear: 'beanie' } },
  { re: /\b(design\w*|icons?|screens?|colou?rs?|ui)\b/gi, name: 'Iris', more: ['Pixel', 'Dot'], look: { body: 'red', light: 'rose', wear: 'beret' } },
];
const OTHER = { name: 'Milo', more: ['Wren', 'Fig'], look: { body: 'amber', light: 'sky', wear: 'none' } };
export const PLAIN = { body: 'mint', light: 'mint', wear: 'none' };

const lead = '(?:,?\\s*\\b(?:in|on|for|with|using|from|and)\\s+)?(?:the\\s+|my\\s+)?';
const SETS = [
  ['project', 'field-notes', 'field[- ]notes'], ['project', 'notes-api', 'notes[- ]api'], ['project', 'website', 'website'], ['project', 'design-kit', 'design[- ]kit'],
  ['computer', 'Mac mini', 'mac mini'], ['computer', 'build-01', 'build-01|build (?:server|machine)'], ['computer', 'This Mac', 'this mac'],
  ['agent', 'Codex', 'codex'], ['agent', 'Claude Code', 'claude(?: code)?'],
  ['access', 'Ask', 'ask me (?:first|before[^,.]*)|ask first'],
].map(([key, id, re]) => ({ key, id, re: new RegExp(`${lead}\\b(${re})\\b`, 'i') }));

export function read(text) {
  const sets = {}, marks = []; let job = text;
  for (const s of SETS) {
    const m = !sets[s.key] && s.re.exec(text); if (!m) continue;
    sets[s.key] = s.id; const at = m.index + m[0].length - m[1].length; marks.push([at, at + m[1].length]); if (s.key !== 'project') job = job.replace(m[0], '');
  }
  const best = ROLES.map((r) => ({ r, n: [...text.matchAll(r.re)].filter((m) => !marks.some(([a, b]) => m.index >= a && m.index < b)).length })).sort((a, b) => b.n - a.n)[0];
  job = job.trim().replace(/^[,.\s]+|[,\s]+$/g, '');
  return { sets, marks: marks.sort((a, b) => a[0] - b[0]), role: best.n ? best.r : OTHER, job: job.charAt(0).toUpperCase() + job.slice(1) };
}
