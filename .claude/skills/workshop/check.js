#!/usr/bin/env node
// SPDX-License-Identifier: GPL-3.0-or-later
// The test command of a base's workshop (workshop skill; ADR 0031; contract:
// docs/hatchery/decisions/0031-template-edits.md section 3). Run from the workshop's root:
//   node .claude/skills/workshop/check.js
// Lines in the fitness contract's form (ADR 0012), then `workshop-check: <n> lines, <m> FAIL`;
// exit 1 on any FAIL, else 0.
//   drift   every tracked path the map (.claude/hooks/ownership.json) classes base-owned that exists
//           at the base line and is not excluded by update.exclude has the base line's blob, unless
//           a departure row names it (a mixed path is never compared)
//   prefix  no idea in docs/ideas/ is titled `For the base: ` (an idea for the base is an ordinary
//           idea here)
//   gate    the gate of SKILL.md holds: a clone at hatchery/ that is Hatchery by the adr skill's test
// The helpers are exported for post-edit-nested.js. Node built-ins only (ADR 0013).
'use strict';
const fs = require('fs');
const path = require('path');
const { spawnSync } = require('child_process');

const BASE_LINE = /^Hatchery base: ([0-9a-f]{7,40})/m;

function git(cwd, args, input) {
  const r = spawnSync('git', ['-C', cwd, '-c', 'core.quotePath=false', ...args],
    { encoding: 'utf8', maxBuffer: 256 * 1024 * 1024, input });
  return { code: r.error ? -1 : r.status, out: r.stdout || '', err: (r.stderr || '').trim() };
}

function filesUnder(dir) {
  const out = [];
  let es = [];
  try { es = fs.readdirSync(dir, { withFileTypes: true }); } catch (_) { return out; }
  for (const e of es.sort((a, b) => (a.name < b.name ? -1 : a.name > b.name ? 1 : 0))) {
    const p = path.join(dir, e.name);
    if (e.isDirectory()) out.push(...filesUnder(p)); else if (e.isFile()) out.push(p);
  }
  return out;
}

// The first base line under <root>/docs/design/decisions/: { hex, file }, or null.
function baseLine(root) {
  for (const f of filesUnder(path.join(root, 'docs', 'design', 'decisions'))) {
    let text = '';
    try { text = fs.readFileSync(f, 'utf8'); } catch (_) { continue; }
    const m = BASE_LINE.exec(text);
    if (m) return { hex: m[1], file: f };
  }
  return null;
}

// The paths the departure table of the provenance ADR names: every backticked token of the first
// cell of each row under its `## Departures` heading.
function departures(file) {
  let text = '';
  try { text = fs.readFileSync(file, 'utf8'); } catch (_) { return []; }
  const out = [];
  let inTable = false;
  for (const line of text.split(/\r?\n/)) {
    if (/^## /.test(line)) { inTable = /^## Departures\b/.test(line); continue; }
    if (!inTable || !line.startsWith('|')) continue;
    const cell = line.split('|')[1] || '';
    for (const m of cell.matchAll(/`([^`]+)`/g)) out.push(m[1].replace(/\/+$/, ''));
  }
  return out;
}
const rowed = (rows, p) => rows.some((r) => p === r || p.startsWith(`${r}/`));

// The working tree's map, through its own ownership.js: { lists, classOf } or a reason string.
function loadMap(root) {
  try {
    const o = require(path.join(root, '.claude', 'hooks', 'ownership.js'));
    const lists = o.parseMap(fs.readFileSync(path.join(root, '.claude', 'hooks', 'ownership.json'), 'utf8'));
    return { lists, classOf: (p) => o.classOf(lists, p) };
  } catch (e) { return String(e && e.message ? e.message : e); }
}

// The gate of SKILL.md, in the same terms: true when it holds.
function gate(root) {
  const base = path.join(root, 'hatchery');
  if (!fs.existsSync(path.join(base, '.git'))) return false;
  const r = git(base, ['remote']);
  if (r.code !== 0 || r.out.split(/\r?\n/).includes('hatchery')) return false;
  return baseLine(base) === null;
}

function drift(root) {
  const lines = [];
  const fail = (d) => lines.push(`FAIL drift: ${d}`);
  const bl = baseLine(root);
  if (!bl) { fail('no "Hatchery base:" line under docs/design/decisions/; lift: the provenance ADR\'s base line'); return lines; }
  const sha = git(root, ['rev-parse', '--verify', '--quiet', `${bl.hex}^{commit}`]);
  if (sha.code !== 0) { fail(`the base line ${bl.hex} names no commit here; lift: git fetch hatchery`); return lines; }
  const map = loadMap(root);
  if (typeof map === 'string') { fail(`.claude/hooks/ownership.json does not load (${map}); lift: fix the map`); return lines; }
  let exclude = [];
  let matches = () => false;
  try {
    const pol = require(path.join(root, '.claude', 'hooks', 'policy.js'));
    const r = pol.load(path.join(root, '.claude', 'hooks', 'policy.json'));
    if (!r.error) exclude = (r.policy.update && r.policy.update.exclude) || [];
    matches = pol.matches;
  } catch (_) { /* no policy.js: no excludes */ }
  const rows = departures(bl.file);
  const at = new Map();
  for (const row of git(root, ['ls-tree', '-r', '-z', sha.out.trim()]).out.split('\0')) {
    const tab = row.indexOf('\t');
    if (tab > 0) at.set(row.slice(tab + 1), row.slice(0, tab).split(' ')[2]);
  }
  const tracked = git(root, ['ls-files', '-z']).out.split('\0').filter((p) => p !== '');
  // A pattern covers its directory too, as git's :(exclude) pathspec does in the update's patch.
  const excluded = (p) => matches(exclude, p) || exclude.some((x) => p === x || p.startsWith(`${x.replace(/\/+$/, '')}/`));
  const paths = tracked.filter((p) => map.classOf(p) === 'baseOwned' && at.has(p) && !excluded(p) && !rowed(rows, p));
  const present = paths.filter((p) => fs.existsSync(path.join(root, ...p.split('/'))));
  const hashes = present.length ? git(root, ['hash-object', '--stdin-paths'], present.join('\n') + '\n').out.split(/\r?\n/) : [];
  const blob = new Map(present.map((p, i) => [p, hashes[i]]));
  const b = bl.hex.slice(0, 7);
  for (const p of paths) {
    if (blob.get(p) !== at.get(p)) fail(`${p} differs from the base line; lift: git checkout ${b} -- ${p}, or a departure row`);
  }
  if (lines.length === 0) lines.push('PASS drift');
  return lines;
}

function prefix(root) {
  const ql = path.join(root, '.claude', 'hooks', 'queue-list.js');
  const r = spawnSync(process.execPath, [ql, 'ideas', '--json'], { cwd: root, encoding: 'utf8', maxBuffer: 64 * 1024 * 1024 });
  let rows;
  try { rows = JSON.parse(r.stdout); } catch (_) { rows = null; }
  if (r.status !== 0 || !Array.isArray(rows)) {
    return [`FAIL prefix: node .claude/hooks/queue-list.js ideas --json failed (${(r.stderr || '').trim().split(/\r?\n/)[0] || `exit ${r.status}`}); lift: fix the listing`];
  }
  const bad = rows.filter((x) => String(x.title).startsWith('For the base: '));
  return bad.length ? bad.map((x) => `FAIL prefix: ${x.file}; lift: retitle it, an idea for the base is an ordinary idea here`) : ['PASS prefix'];
}

function main() {
  const root = process.cwd();
  const lines = [...drift(root), ...prefix(root), gate(root) ? 'PASS gate' : 'FAIL gate: no base checkout at hatchery/'];
  const m = lines.filter((l) => l.startsWith('FAIL')).length;
  process.stdout.write(`${lines.join('\n')}\nworkshop-check: ${lines.length} lines, ${m} FAIL\n`);
  process.exitCode = m > 0 ? 1 : 0;
}

module.exports = { baseLine, departures, rowed, loadMap, gate };

if (require.main === module) main();
