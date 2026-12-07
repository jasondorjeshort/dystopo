#!/usr/bin/env node
// SPDX-License-Identifier: GPL-3.0-or-later
// PostToolUse hook for the Write and Edit tools in a base's workshop (workshop skill, set-up; ADR
// 0031; contract: docs/hatchery/decisions/0031-template-edits.md section 3). Reads the payload on
// stdin and exits 0 always; never denies.
//   tool_input.file_path under <cwd>/hatchery/: the same payload with cwd set to <cwd>/hatchery,
//     piped to node <cwd>/hatchery/.claude/hooks/post-edit.js, whose stdout is relayed as it is, so
//     the base's own hook checks the file under the base's own policy.
//   under <cwd>, classed base-owned or mixed by .claude/hooks/ownership.json, present at the base
//     line and in no departure row: the additionalContext line
//     `workshop: installed copy; the base's file is hatchery/<path>`.
//   anything else, a payload it cannot parse, or no clone at hatchery/: nothing.
// Try it: write a payload file and run
//   node .claude/skills/workshop/post-edit-nested.js < payload.json
'use strict';
const fs = require('fs');
const path = require('path');
const { spawnSync } = require('child_process');
const { baseLine, departures, rowed, loadMap } = require('./check');

const inside = (rel) => rel !== '' && !rel.startsWith('..') && !path.isAbsolute(rel);

function main(raw) {
  let input;
  try { input = JSON.parse(raw); } catch (_) { return; }
  const fp = input && input.tool_input && input.tool_input.file_path;
  if (typeof fp !== 'string' || fp === '') return;
  const cwd = typeof input.cwd === 'string' && input.cwd ? input.cwd : process.cwd();
  const base = path.join(cwd, 'hatchery');
  if (!fs.existsSync(path.join(base, '.git'))) return;
  const abs = path.resolve(cwd, fp);

  if (inside(path.relative(base, abs))) {
    const hook = path.join(base, '.claude', 'hooks', 'post-edit.js');
    if (!fs.existsSync(hook)) return;
    const r = spawnSync(process.execPath, [hook], {
      cwd: base, input: JSON.stringify(Object.assign({}, input, { cwd: base })), encoding: 'utf8', timeout: 60000,
    });
    if (r.stdout) process.stdout.write(r.stdout);
    return;
  }

  const rel = path.relative(cwd, abs);
  if (!inside(rel)) return;
  const p = rel.split(path.sep).join('/');
  const map = loadMap(cwd);
  if (typeof map === 'string' || !['baseOwned', 'mixed'].includes(map.classOf(p))) return;
  const bl = baseLine(cwd);
  if (!bl) return;
  const r = spawnSync('git', ['-C', cwd, 'cat-file', '-e', `${bl.hex}:${p}`], { encoding: 'utf8' });
  if (r.error || r.status !== 0) return;
  if (rowed(departures(bl.file), p)) return;
  process.stdout.write(JSON.stringify({
    hookSpecificOutput: { hookEventName: 'PostToolUse', additionalContext: `workshop: installed copy; the base's file is hatchery/${p}` },
  }));
}

let raw = '';
process.stdin.setEncoding('utf8');
process.stdin.on('data', (c) => (raw += c));
process.stdin.on('end', () => {
  try { main(raw); } catch (_) { /* non-blocking by design */ }
  process.exit(0);
});
